package com.phoneagent.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Direct stdio bridge to persistent official Claude PTY sessions.
 * Spawns: su -c "chroot /data/local/pa_root /usr/bin/python3 /usr/local/lib/pa_stdio_pty.py"
 * All bytes flow through stdin/stdout pipes of that su process — zero sockets, zero SELinux socket restrictions.
 */
public class PtySessionClient {
    private static final String TAG = "PA-Session";

    public interface Callback {
        void onConnected(boolean connected);
        void onTermBytes(byte[] data);
        void onSessionInfo(String key, String resumeId, boolean isNew);
        void onHistory(String jsonItems);
        void onNotice(String message);
    }

    private final Context ctx;
    private final Callback cb;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Process proc;
    private OutputStream out;
    private InputStream in;
    private Thread ioThread;
    private volatile boolean running = false;
    private volatile String currentKey = "default";

    public PtySessionClient(Context ctx, Callback cb) {
        this.ctx = ctx.getApplicationContext();
        this.cb = cb;
    }

    public String getKey() { return currentKey; }
    public boolean isRunning() { return running && proc != null; }

    public synchronized void open(String key) {
        closePipeOnly();
        currentKey = key != null ? key : "default";
        running = true;
        try {
            RootBridge.ensurePatermCore(ctx);
            Process p = new ProcessBuilder("/system/bin/sh", "-c",
                "PATH=/system/bin exec /system/bin/su -c " + RootBridge.shellQuote(
                    "chroot " + RootBridge.CHROOT_DIR + " /usr/bin/python3 /usr/local/lib/pa_stdio_pty.py")).start();
            proc = p;
            out = p.getOutputStream();
            in = p.getInputStream();
            p.getErrorStream().close();

            // Send handshake JSON line
            out.write(("{\"key\":" + jsonQuote(currentKey) + "}\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            main.post(() -> cb.onConnected(true));

            ioThread = new Thread(() -> readLoop(p));
            ioThread.setDaemon(true);
            ioThread.start();
        } catch (Exception e) {
            Log.e(TAG, "open failed", e);
            running = false;
            main.post(() -> { cb.onConnected(false); cb.onNotice("启动终端失败：" + e.getMessage()); });
        }
    }

    private void readLoop(Process p) {
        try {
            while (running && proc == p) {
                int kind = in.read();
                if (kind < 0) break;
                byte[] lbuf = readExact(in, 4);
                if (lbuf == null) break;
                int len = ((lbuf[0] & 0xFF) << 24) | ((lbuf[1] & 0xFF) << 16) | ((lbuf[2] & 0xFF) << 8) | (lbuf[3] & 0xFF);
                if (len < 0 || len > 32 * 1024 * 1024) break;
                byte[] payload = len > 0 ? readExact(in, len) : new byte[0];
                if (payload == null) break;

                if (kind == 0) {
                    final byte[] data = payload;
                    main.post(() -> { if (cb != null) cb.onTermBytes(data); });
                } else if (kind == 1) {
                    handleJson(new String(payload, StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "pty read loop ended: " + e.getMessage());
        } finally {
            if (running && proc == p) {
                running = false;
                main.post(() -> { if (cb != null) cb.onConnected(false); });
            }
        }
    }

    private void handleJson(String text) {
        try {
            JSONObject o = new JSONObject(text);
            String type = o.optString("type");
            if ("meta".equals(type)) {
                final String key = o.optString("key", currentKey);
                final String rid = o.has("resume_id") && !o.isNull("resume_id") ? o.optString("resume_id", null) : null;
                currentKey = key;
                final boolean isNew = o.optBoolean("new", false);
                main.post(() -> { if (cb != null) cb.onSessionInfo(key, rid, isNew); });
            } else if ("history".equals(type)) {
                String items = o.optJSONArray("items") != null ? o.optJSONArray("items").toString() : "[]";
                main.post(() -> { if (cb != null) cb.onHistory(items); });
            } else if ("env_saved".equals(type)) {
                main.post(() -> { if (cb != null) cb.onNotice("接口配置已保存"); });
            }
        } catch (Exception ignored) {}
    }

    private static byte[] readExact(InputStream is, int n) throws Exception {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = is.read(buf, off, n - off);
            if (r < 0) return null;
            off += r;
        }
        return buf;
    }

    public synchronized void sendBytes(byte[] payload) {
        if (out == null) return;
        try {
            byte[] hdr = new byte[]{0, (byte) (payload.length >> 24), (byte) (payload.length >> 16),
                    (byte) (payload.length >> 8), (byte) payload.length};
            out.write(hdr);
            out.write(payload);
            out.flush();
        } catch (Exception e) {
            Log.w(TAG, "sendBytes err", e);
        }
    }

    public void sendText(String s) {
        if (s == null || s.isEmpty()) return;
        sendBytes(s.getBytes(StandardCharsets.UTF_8));
    }

    public void sendKey(String name) {
        switch (name) {
            case "ESC": sendBytes(new byte[]{0x1b}); break;
            case "TAB": sendBytes(new byte[]{0x09}); break;
            case "SHIFT_TAB": sendBytes("\u001b[Z".getBytes(StandardCharsets.UTF_8)); break;
            case "ENTER": sendBytes(new byte[]{'\r'}); break;
            case "BACKSPACE": sendBytes(new byte[]{0x7f}); break;
            case "CTRLC": sendBytes(new byte[]{0x03}); break;
            case "CTRLU": sendBytes(new byte[]{0x15}); break;
            case "UP": sendBytes("\u001b[A".getBytes(StandardCharsets.UTF_8)); break;
            case "DOWN": sendBytes("\u001b[B".getBytes(StandardCharsets.UTF_8)); break;
            default: sendText(name);
        }
    }

    public void interrupt() { sendKey("ESC"); }

    public void sendControl(JSONObject obj) {
        if (out == null) return;
        try {
            byte[] payload = obj.toString().getBytes(StandardCharsets.UTF_8);
            synchronized (this) {
                byte[] hdr = new byte[]{1, (byte) (payload.length >> 24), (byte) (payload.length >> 16),
                        (byte) (payload.length >> 8), (byte) payload.length};
                out.write(hdr);
                out.write(payload);
                out.flush();
            }
        } catch (Exception ignored) {}
    }

    public void newSession() {
        try { sendControl(new JSONObject().put("cmd", "new")); } catch (Exception ignored) {}
    }

    public void attachKey(String key) {
        try { sendControl(new JSONObject().put("cmd", "attach").put("key", key)); } catch (Exception ignored) {}
    }

    public void resumeSession(String sessionId) {
        try { sendControl(new JSONObject().put("cmd", "resume").put("session_id", sessionId)); } catch (Exception ignored) {}
    }

    public void requestHistory() {
        try { sendControl(new JSONObject().put("cmd", "history")); } catch (Exception ignored) {}
    }

    public void sendEnv(String envText) {
        try { sendControl(new JSONObject().put("cmd", "env").put("env", envText)); } catch (Exception ignored) {}
    }

    /** Interrupt current action (if requested) then send text + Enter as a single TUI command. */
    public void interject(String text, boolean interruptFirst) {
        try {
            sendControl(new JSONObject().put("cmd", "text_then_enter")
                    .put("text", text).put("interrupt", interruptFirst));
        } catch (Exception ignored) {}
    }

    public void resize(int rows, int cols) {
        try { sendControl(new JSONObject().put("cmd", "resize").put("rows", rows).put("cols", cols)); } catch (Exception ignored) {}
    }

    private void closePipeOnly() {
        running = false;
        try { if (out != null) out.close(); } catch (Exception ignored) {}
        try { if (in != null) in.close(); } catch (Exception ignored) {}
        if (proc != null) {
            try { proc.destroy(); } catch (Exception ignored) {}
            proc = null;
        }
        out = null;
        in = null;
    }

    public void close() { closePipeOnly(); }

    public static String jsonQuote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\n') sb.append("\\n");
            else if (c < 32) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append("\"").toString();
    }
}
