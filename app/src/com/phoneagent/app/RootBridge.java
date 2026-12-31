package com.phoneagent.app;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Pure KernelSU/Magisk su bridge — zero Shizuku, zero network daemon dependency. */
public final class RootBridge {
    private static final String TAG = "PA-Root";
    public static final String CHROOT_DIR = "/data/local/pa_root";

    public static class Result {
        public final int code;
        public final String out;
        public final String err;
        public Result(int code, String out, String err) { this.code = code; this.out = out; this.err = err; }
        public boolean ok() { return code == 0; }
        public String all() { return (out + "\n" + err).trim(); }
    }

    /** Execute shell script as root via /system/bin/su with clean Android PATH. */
    public static Result su(String script, int timeoutSec) {
        Process p = null;
        try {
            String inner = "export PATH=/system/bin:/system/xbin:/vendor/bin:/data/adb/ksu/bin; export EXTERNAL_STORAGE=/sdcard; export ANDROID_STORAGE=/storage; " + script;
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c",
                "exec /system/bin/su -c " + shellQuote(inner));
            pb.environment().remove("LD_PRELOAD");
            pb.environment().put("PATH", "/system/bin:/system/xbin:/vendor/bin");
            p = pb.start();
            try { p.getOutputStream().close(); } catch (Exception ignored) {}

            final StringBuilder out = new StringBuilder();
            final StringBuilder err = new StringBuilder();
            final Process proc = p;
            Thread t1 = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    char[] buf = new char[8192];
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
            t1.setDaemon(true); t2.setDaemon(true);
            t1.start(); t2.start();
            boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return new Result(-124, out.toString(), err.toString() + "\n(timeout)");
            }
            t1.join(2500); t2.join(2500);
            return new Result(p.exitValue(), out.toString(), err.toString());
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            return new Result(-1, "", String.valueOf(e.getMessage()));
        }
    }

    public static boolean hasRoot() {
        Result r = su("id -u", 10);
        return r.ok() && r.out.trim().equals("0");
    }

    public static boolean isInitialized() {
        Result r = su("test -x " + CHROOT_DIR + "/usr/local/bin/claude && test -f " + CHROOT_DIR + "/usr/local/bin/pa_mcp.py && echo READY", 10);
        return r.ok() && r.out.contains("READY");
    }

    /** Deploy offline environment & paterm + MCP. Runs under App's own su. */
    public static void ensureOfflineEnvironment(Context ctx, EnvironmentProgress cb) throws Exception {
        if (cb != null) cb.onStep("启动 Root 内核环境…");

        AssetStreamServer srv = new AssetStreamServer(ctx);
        try {
            srv.start();
            Result chk = su("test -x " + CHROOT_DIR + "/usr/local/bin/claude && echo YES || echo NO", 10);
            if (!chk.out.contains("YES")) {
                if (cb != null) cb.onStep("解压内置 Debian 环境（离线，约 15-30 秒）…");
                Result r = su("mkdir -p " + CHROOT_DIR + " && cd " + CHROOT_DIR + " && curl -s http://127.0.0.1:" + srv.port + "/rootfs.tar.gz | tar -xzf -", 240);
                if (!r.ok()) throw new RuntimeException("解压系统失败：" + r.all());
                if (cb != null) cb.onStep("安装官方原版 Claude Code 引擎…");
                Result rc = su("curl -s http://127.0.0.1:" + srv.port + "/claude_bin -o " + CHROOT_DIR + "/usr/local/bin/claude.new && chmod 755 " + CHROOT_DIR + "/usr/local/bin/claude.new && mv -f " + CHROOT_DIR + "/usr/local/bin/claude.new " + CHROOT_DIR + "/usr/local/bin/claude", 90);
                if (!rc.ok()) throw new RuntimeException("安装 Claude 失败：" + rc.all());
            }
        } finally {
            srv.close();
        }

        if (cb != null) cb.onStep("部署原生 PTY 终端与手机操控 MCP 插件…");
        refreshBridgeScripts(ctx);
        String envText = buildClaudeEnv(ctx);
        su("echo " + shellQuote(envText) + " > " + CHROOT_DIR + "/etc/pa_env && chmod 600 " + CHROOT_DIR + "/etc/pa_env", 10);

        Result boot = su("sh /data/local/tmp/pa_stage/chroot_bootstrap.sh", 60);
        Log.i(TAG, "bootstrap: " + boot.all());
        if (!boot.all().contains("BOOTSTRAP_OK")) {
            throw new RuntimeException("终端宿主启动失败：" + boot.all());
        }
        if (cb != null) cb.onStep("就绪");
    }

    public static void refreshBridgeScripts(Context ctx) {
        writeAssetViaRoot(ctx, "paterm_core.py", "/data/local/tmp/pa_stage/paterm_core.py");
        writeAssetViaRoot(ctx, "pa_stdio_pty.py", "/data/local/tmp/pa_stage/pa_stdio_pty.py");
        writeAssetViaRoot(ctx, "pa_mcp.py", "/data/local/tmp/pa_stage/pa_mcp.py");
        writeAssetViaRoot(ctx, "chroot_bootstrap.sh", "/data/local/tmp/pa_stage/chroot_bootstrap.sh");
        writeAssetViaRoot(ctx, "phone_cli", CHROOT_DIR + "/usr/local/bin/phone");
        writeAssetViaRoot(ctx, "CLAUDE.md", CHROOT_DIR + "/root/.claude/CLAUDE.md");
        writeAssetViaRoot(ctx, "pa_safety_hook.py", CHROOT_DIR + "/opt/pa_safety_hook.py");
    }

    public static String buildClaudeEnv(Context ctx) {
        android.content.SharedPreferences p = ctx.getSharedPreferences("pa_prefs", Context.MODE_PRIVATE);
        StringBuilder sb = new StringBuilder();
        sb.append("ANTHROPIC_BASE_URL=").append(ModelsFetcher.normalizeBase(p.getString("api_base_url", ""))).append("\n");
        sb.append("ANTHROPIC_AUTH_TOKEN=").append(p.getString("api_key", "")).append("\n");
        sb.append("ANTHROPIC_API_KEY=\n");
        sb.append("ANTHROPIC_MODEL=").append(p.getString("api_model", "")).append("\n");
        sb.append("PA_PERM_MODE=bypassPermissions\n");
        String proxy = p.getString("proxy_url", "").trim();
        if (!proxy.isEmpty()) {
            sb.append("HTTPS_PROXY=").append(proxy).append("\nHTTP_PROXY=").append(proxy).append("\n");
        }
        return sb.toString();
    }

    private static volatile long lastBootAt = 0;
    public static void ensurePatermCore(final Context ctx) {
        long now = System.currentTimeMillis();
        if (now - lastBootAt < 10000) return;
        lastBootAt = now;

        refreshBridgeScripts(ctx);
        String envText = buildClaudeEnv(ctx);

        // Check if core socket already exists (alive daemon), else full bootstrap
        Result chk = su("test -S /data/local/pa_root/run/pa_term/core.sock && echo YES || echo NO", 8);
        if (!isInitialized() || !chk.out.contains("YES")) {
            try { ensureOfflineEnvironment(ctx, null); } catch (Exception e) { Log.e(TAG, "core bootstrap err", e); }
        } else {
            // Ensure mounts & env fresh, and core script updated
            su("cp /data/local/tmp/pa_stage/paterm_core.py " + CHROOT_DIR + "/usr/local/lib/paterm_core.py && " +
               "cp /data/local/tmp/pa_stage/pa_stdio_pty.py " + CHROOT_DIR + "/usr/local/lib/pa_stdio_pty.py && " +
               "cp /data/local/tmp/pa_stage/pa_mcp.py " + CHROOT_DIR + "/usr/local/bin/pa_mcp.py && " +
               "chmod 755 " + CHROOT_DIR + "/usr/local/lib/paterm_core.py " + CHROOT_DIR + "/usr/local/lib/pa_stdio_pty.py " + CHROOT_DIR + "/usr/local/bin/pa_mcp.py", 15);
            su("echo " + shellQuote(envText) + " > " + CHROOT_DIR + "/etc/pa_env && chmod 600 " + CHROOT_DIR + "/etc/pa_env", 8);
        }
    }

    public interface EnvironmentProgress { void onStep(String msg); }

    public static void writeAssetViaRoot(Context ctx, String assetName, String dest) {
        try {
            InputStream in = ctx.getAssets().open(assetName);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            in.close();
            String b64 = android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP);
            String tmpB64 = dest + ".b64";
            su("mkdir -p $(dirname " + dest + ") && rm -f " + tmpB64, 8);
            for (int i = 0; i < b64.length(); i += 16000) {
                String chunk = b64.substring(i, Math.min(b64.length(), i + 16000));
                su("printf '%s' '" + chunk + "' >> " + tmpB64, 10);
            }
            su("base64 -d " + tmpB64 + " > " + dest + " && rm -f " + tmpB64, 10);
        } catch (Exception e) {
            Log.e(TAG, "writeAssetViaRoot failed for " + assetName, e);
        }
    }

    public static class AssetStreamServer implements AutoCloseable {
        private java.net.ServerSocket server;
        private final Context ctx;
        public int port;
        private volatile boolean running;

        public AssetStreamServer(Context ctx) { this.ctx = ctx; }

        public void start() throws Exception {
            server = new java.net.ServerSocket();
            server.setReuseAddress(true);
            server.bind(new java.net.InetSocketAddress("127.0.0.1", 0));
            port = server.getLocalPort();
            running = true;
            Thread t = new Thread(() -> {
                while (running) {
                    try {
                        java.net.Socket s = server.accept();
                        Thread st = new Thread(() -> serve(s));
                        st.setDaemon(true);
                        st.start();
                    } catch (Exception e) {
                        if (!running) break;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        private void serve(java.net.Socket s) {
            try (java.net.Socket sock = s) {
                InputStream in = sock.getInputStream();
                byte[] hdr = new byte[2048];
                int total = 0;
                while (total < hdr.length) {
                    int r = in.read(hdr, total, hdr.length - total);
                    if (r < 0) break;
                    total += r;
                    String cur = new String(hdr, 0, total, StandardCharsets.ISO_8859_1);
                    if (cur.contains("\r\n\r\n")) break;
                }
                String line = new String(hdr, 0, total, StandardCharsets.ISO_8859_1).split("\r\n")[0];
                String[] parts = line.split(" ");
                String name = parts.length > 1 ? parts[1] : "";
                if (name.startsWith("/")) name = name.substring(1);
                OutputStream out = sock.getOutputStream();
                try (InputStream a = ctx.getAssets().open(name)) {
                    out.write("HTTP/1.0 200 OK\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = a.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                } catch (Exception e) {
                    out.write("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                }
            } catch (Exception ignored) {}
        }

        @Override public void close() {
            running = false;
            try { if (server != null) server.close(); } catch (Exception ignored) {}
        }
    }

    public static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    public static Result chroot(String cmd, int timeoutSec) {
        return su("chroot " + CHROOT_DIR + " /usr/bin/env HOME=/root PATH=/usr/local/bin:/usr/bin:/bin /bin/sh -c " + shellQuote(cmd), timeoutSec);
    }

    public static String fetchUrlText(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(12000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
        } finally { c.disconnect(); }
    }
}
