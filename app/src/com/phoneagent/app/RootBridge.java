package com.phoneagent.app;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Root execution + asset HTTP streaming helper. */
public final class RootBridge {
    private static final String TAG = "PA-Root";
    public static final String WORK_DIR = "/data/adb/phone-agent";
    public static final String CHROOT_DIR = "/data/local/pa_root";
    public static final String HTTP_TOKEN = "/data/data/com.termux/files/home/.pa_token";
    public static final int HTTP_TOKEN_LOCAL = 8791;

    public static class Result {
        public final int code;
        public final String out;
        public final String err;
        public Result(int code, String out, String err) {
            this.code = code;
            this.out = out;
            this.err = err;
        }
        public boolean ok() { return code == 0; }
        public String all() { return (out + "\n" + err).trim(); }
    }

    /** Execute a shell command as root via su (KSU/Magisk/APatch compatible). */
    public static Result su(String script, int timeoutSec) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", script);
            pb.redirectErrorStream(false);
            p = pb.start();
            final StringBuilder out = new StringBuilder();
            final StringBuilder err = new StringBuilder();
            final Process proc = p;
            Thread t1 = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    char[] buf = new char[4096];
                    int n;
                    while ((n = r.read(buf)) > 0) synchronized (out) { out.append(buf, 0, n); }
                } catch (Exception ignored) {}
            });
            Thread t2 = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
                    char[] buf = new char[4096];
                    int n;
                    while ((n = r.read(buf)) > 0) synchronized (err) { err.append(buf, 0, n); }
                } catch (Exception ignored) {}
            });
            t1.start(); t2.start();
            boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return new Result(-124, out.toString(), err.toString() + "\n(timeout)");
            }
            t1.join(2000);
            t2.join(2000);
            return new Result(p.exitValue(), out.toString(), err.toString());
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            return new Result(-1, "", String.valueOf(e.getMessage()));
        }
    }

    public static String readChrootToken() {
        File f = new File("/data/local/pa_root/opt/pa_token");
        try {
            Result r = su("cat " + CHROOT_DIR + "/opt/pa_token 2>/dev/null || cat " + WORK_DIR + "/token", 8);
            String t = r.out.trim();
            return t.isEmpty() ? null : t;
        } catch (Exception e) { return null; }
    }

    public static boolean hasRoot() {
        Result r = su("id -u", 10);
        return r.ok() && r.out.trim().equals("0");
    }

    /** Check if rootd TCP daemon on 8765 is responsive. */
    public static boolean isRootdAlive() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", 8765), 800);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Start rootd binary as root (idempotent). Copies bundled native lib into WORK_DIR. */
    public static Result ensureRootd(Context ctx) {
        String nativeDir = ctx.getApplicationInfo().nativeLibraryDir;
        String script =
            "mkdir -p " + WORK_DIR + " && " +
            "cp " + nativeDir + "/librootd.so " + WORK_DIR + "/rootd.new && " +
            "chmod 755 " + WORK_DIR + "/rootd.new && " +
            "chcon u:object_r:system_file:s0 " + WORK_DIR + "/rootd.new 2>/dev/null || true; " +
            "mv -f " + WORK_DIR + "/rootd.new " + WORK_DIR + "/rootd && " +
            "if [ ! -s " + WORK_DIR + "/token ]; then head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \\n' > " + WORK_DIR + "/token; chmod 600 " + WORK_DIR + "/token; fi; " +
            "if [ -f " + WORK_DIR + "/rootd.pid ]; then kill -9 $(cat " + WORK_DIR + "/rootd.pid) 2>/dev/null || true; fi; " +
            "killall -9 rootd 2>/dev/null || true; " +
            "sleep 0.4; " +
            WORK_DIR + "/rootd; " +
            "chmod 755 " + WORK_DIR + "; chmod 755 " + CHROOT_DIR + " 2>/dev/null || true";
        Result r = su(script, 15);
        // Also write /data/adb/service.d boot persistence script so rootd starts after reboot even before app opens
        String bootScript =
            "mkdir -p /data/adb/service.d; " +
            "printf '#!/system/bin/sh\\nsleep 5\\n%s/rootd\\n' > /data/adb/service.d/pa_rootd.sh; " +
            "chmod 755 /data/adb/service.d/pa_rootd.sh";
        su(bootScript, 10);
        // Write token file in chroot-accessible location via rootd once alive
        try { Thread.sleep(600); } catch (InterruptedException ignored) {}
        su("mkdir -p /sdcard/Android/data/com.phoneagent.app; if [ -s " + WORK_DIR + "/token ]; then cp " + WORK_DIR + "/token /sdcard/Android/data/com.phoneagent.app/pa_token && chmod 644 /sdcard/Android/data/com.phoneagent.app/pa_token; fi", 8);
        return r;
    }

    /** Simple HTTP server bound to 127.0.0.1:HTTP_TOKEN_LOCAL serving APK assets by filename. */
    public static class AssetHttpServer implements AutoCloseable {
        private ServerSocket server;
        private final Context ctx;
        private volatile boolean running;

        public AssetHttpServer(Context ctx) { this.ctx = ctx; }

        public void start() throws IOException {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress("127.0.0.1", HTTP_TOKEN_LOCAL));
            running = true;
            Thread acceptThread = new Thread(() -> {
                while (running) {
                    try {
                        Socket s = server.accept();
                        Thread t = new Thread(() -> serve(s));
                        t.start();
                    } catch (IOException e) {
                        if (!running) break;
                    }
                }
            });
            acceptThread.setDaemon(true);
            acceptThread.start();
        }

        private void serve(Socket s) {
            try (Socket sock = s) {
                sock.setSoTimeout(15000);
                InputStream in = sock.getInputStream();
                ByteArrayOutputStream hdr = new ByteArrayOutputStream();
                int state = 0;
                while (hdr.size() < 8192) {
                    int b = in.read();
                    if (b < 0) break;
                    hdr.write(b);
                    if ((state == 0 && b == '\r') || (state == 2 && b == '\r')) state++;
                    else if (state == 1 && b == '\n') state = 2;
                    else if (state == 3 && b == '\n') { state = 4; break; }
                    else state = 0;
                }
                String req = hdr.toString("UTF-8");
                String first = req.split("\r\n")[0];
                String[] parts = first.split(" ");
                String path = parts.length > 1 ? parts[1] : "/";
                if (path.startsWith("/")) path = path.substring(1);
                int q = path.indexOf('?');
                if (q >= 0) path = path.substring(0, q);
                String asset = path.isEmpty() ? "rootfs.tar.gz" : path;
                OutputStream out = sock.getOutputStream();
                try (InputStream assetIn = ctx.getAssets().open(asset)) {
                    String h = "HTTP/1.0 200 OK\r\nConnection: close\r\nContent-Type: application/octet-stream\r\n\r\n";
                    out.write(h.getBytes(StandardCharsets.UTF_8));
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = assetIn.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                } catch (Exception e) {
                    out.write(("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            } catch (Exception ignored) {}
        }

        @Override
        public void close() {
            running = false;
            try { if (server != null) server.close(); } catch (Exception ignored) {}
        }
    }

    /** Run a chroot command via root (also mounts pseudo-fs cleanly once). */
    public static Result chroot(String innerCmd, int timeoutSec) {
        String script = setupMountsScript() + "chroot " + CHROOT_DIR + " /bin/bash -lc " + shellQuote(innerCmd);
        return su(script, timeoutSec);
    }

    public static String setupMountsScript() {
        return
            "T=" + CHROOT_DIR + "; " +
            "mkdir -p $T/dev $T/dev/pts $T/proc $T/sys $T/sdcard; " +
            "mountpoint -q $T/dev 2>/dev/null || mount --bind /dev $T/dev 2>/dev/null; " +
            "mountpoint -q $T/dev/pts 2>/dev/null || mount -t devpts devpts $T/dev/pts 2>/dev/null; " +
            "mountpoint -q $T/proc 2>/dev/null || mount -t proc proc $T/proc 2>/dev/null; " +
            "mountpoint -q $T/sys 2>/dev/null || mount --bind /sys $T/sys 2>/dev/null; " +
            "mountpoint -q $T/sdcard 2>/dev/null || mount --bind /sdcard $T/sdcard 2>/dev/null; " +
            "chmod 1777 $T/tmp; ";
    }

    public static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
