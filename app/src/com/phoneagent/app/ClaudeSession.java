package com.phoneagent.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs Claude Code inside chroot via persistent native rootd bridge (so process survives
 * even if App UI is swiped away). Communicates over a local HTTP bridge endpoint spawned
 * via `claude -p --input-format stream-json --output-format stream-json`.
 *
 * Simpler & rock-solid transport: persistent python3 bridge script inside chroot that
 * wraps `claude` in subprocess and exposes a tiny line-based TCP interface on 127.0.0.1:8767
 * via rootd-independent chroot daemon.
 */
public class ClaudeSession {
    private static final String TAG = "PA-Session";

    public interface Listener {
        void onStatus(String stateLabel, String detail, int colorType); // 0=idle,1=busy,2=ok,3=warn
        void onUserText(String text);
        void onAssistantText(String text);
        void onToolAction(String toolName, String summary);
        void onExited(String reason);
    }

    private final Context ctx;
    private final Listener listener;
    private Socket bridgeSocket;
    private BufferedWriter bridgeOut;
    private BufferedReader bridgeIn;
    private Thread readerThread;
    private volatile boolean running = false;
    private volatile boolean busy = false;

    public ClaudeSession(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean isRunning() { return running && bridgeSocket != null && bridgeSocket.isConnected(); }

    /** Ensure chroot bridge server (port 8767) is started as root. */
    public void ensureBridgeServer() throws java.io.IOException {
        // Extract bridge script asset into chroot /opt/pa_bridge.py
        RootBridge.AssetHttpServer srv = new RootBridge.AssetHttpServer(ctx);
        try {
            srv.start();
            String script =
                RootBridge.setupMountsScript() +
                "mkdir -p " + RootBridge.CHROOT_DIR + "/opt; " +
                "curl -s http://127.0.0.1:" + RootBridge.HTTP_TOKEN_LOCAL + "/pa_bridge.py -o " + RootBridge.CHROOT_DIR + "/opt/pa_bridge.py && " +
                "chmod 755 " + RootBridge.CHROOT_DIR + "/opt/pa_bridge.py; " +
                // Start bridge daemon inside chroot detached via setsid nohup
                "chroot " + RootBridge.CHROOT_DIR + " /usr/bin/python3 -c \"import subprocess,sys; subprocess.Popen([sys.executable,'/opt/pa_bridge.py'], stdin=subprocess.DEVNULL, stdout=open('/tmp/pa_bridge.log','ab'), stderr=subprocess.STDOUT, start_new_session=True)\" ; " +
                "sleep 1.5";
            RootBridge.su(script, 30);
        } finally {
            srv.close();
        }
    }

    public synchronized void startSession(String extraEnv) {
        stop();
        try {
            ensureBridgeServer();
        } catch (Exception e) {
            listener.onStatus("启动桥接服务失败", String.valueOf(e.getMessage()), 3);
            listener.onExited("桥接启动失败: " + e.getMessage());
            return;
        }

        readerThread = new Thread(() -> {
            try {
                bridgeSocket = new Socket();
                bridgeSocket.setTcpNoDelay(true);
                bridgeSocket.connect(new InetSocketAddress("127.0.0.1", 8767), 5000);
                bridgeSocket.setSoTimeout(0);
                bridgeOut = new BufferedWriter(new OutputStreamWriter(bridgeSocket.getOutputStream(), StandardCharsets.UTF_8));
                bridgeIn = new BufferedReader(new InputStreamReader(bridgeSocket.getInputStream(), StandardCharsets.UTF_8));
                running = true;

                // Configure provider env (if supplied) and start a Claude run
                postRaw("{\"cmd\":\"config\",\"env\":" + jsonStr(extraEnv == null ? "" : extraEnv) + "}");
                postRaw("{\"cmd\":\"new_session\"}");

                String line;
                while (running && (line = bridgeIn.readLine()) != null) {
                    handleBridgeLine(line);
                }
            } catch (Exception e) {
                Log.e(TAG, "session loop ended: " + e.getMessage());
            } finally {
                running = false;
                busy = false;
                listener.onExited("会话连接已断开");
                listener.onStatus("未运行", "点【启动】开始新会话", 3);
            }
        });
        readerThread.setDaemon(true);
        readerThread.start();
    }

    public synchronized void sendPrompt(String text) {
        if (!isRunning()) return;
        busy = true;
        listener.onUserText(text);
        listener.onStatus("Claude 思考/执行中…", "你可以随时在下方输入框插话打断它", 1);
        try {
            postRaw("{\"cmd\":\"prompt\",\"text\":" + jsonStr(text) + "}");
        } catch (Exception e) {
            Log.e(TAG, "sendPrompt failed", e);
        }
    }

    /** Interrupt running operation and immediately steer Claude with new instruction. */
    public synchronized void interruptWithText(String text) {
        if (!isRunning()) {
            sendPrompt(text);
            return;
        }
        listener.onStatus("已插话打断，切换方向…", text, 3);
        try {
            postRaw("{\"cmd\":\"interrupt_text\",\"text\":" + jsonStr(text) + "}");
        } catch (Exception e) {
            Log.e(TAG, "interruptWithText failed", e);
        }
    }

    public synchronized void setModel(String model) {
        if (!isRunning()) return;
        try { postRaw("{\"cmd\":\"set_model\",\"model\":" + jsonStr(model) + "}"); } catch (Exception ignored) {}
    }

    public synchronized void setPermissionMode(String mode) {
        if (!isRunning()) return;
        try { postRaw("{\"cmd\":\"set_permission_mode\",\"mode\":" + jsonStr(mode) + "}"); } catch (Exception ignored) {}
    }

    public synchronized void sendSlash(String command, String args) {
        if (!isRunning()) return;
        try { postRaw("{\"cmd\":\"slash\",\"command\":" + jsonStr(command) + ",\"args\":" + jsonStr(args == null ? "" : args) + "}"); } catch (Exception ignored) {}
    }

    public synchronized void interruptOnly() {
        if (!isRunning()) return;
        try { postRaw("{\"cmd\":\"interrupt\"}"); } catch (Exception ignored) {}
        listener.onStatus("已中断当前动作", "", 3);
    }

    public synchronized void stop() {
        running = false;
        busy = false;
        try { if (bridgeOut != null) { postRaw("{\"cmd\":\"quit\"}"); bridgeOut.flush(); } } catch (Exception ignored) {}
        try { if (bridgeSocket != null) bridgeSocket.close(); } catch (Exception ignored) {}
        bridgeSocket = null;
    }

    private void postRaw(String jsonLine) throws Exception {
        bridgeOut.write(jsonLine);
        bridgeOut.write("\n");
        bridgeOut.flush();
    }

    private void handleBridgeLine(String line) {
        try {
            String type = extractJsonString(line, "t");
            if ("status".equals(type)) {
                int state = extractJsonInt(line, "code", 0);
                String label = extractJsonString(line, "label");
                if (state == 0) busy = false;
                listener.onStatus(label != null ? label : "", "", state);
            } else if ("tool".equals(type)) {
                busy = true;
                String name = extractJsonString(line, "name");
                String desc = extractJsonString(line, "summary");
                listener.onToolAction(name != null ? name : "Tool", desc != null ? desc : "");
            } else if ("text".equals(type)) {
                String txt = extractJsonString(line, "text");
                if (txt != null && !txt.trim().isEmpty()) listener.onAssistantText(txt.trim());
            } else if ("result".equals(type)) {
                busy = false;
                boolean isErr = line.contains("\"is_error\":true");
                listener.onStatus(isErr ? "本轮结束（有中断/异常）" : "就绪 · 等待你的指令", "", isErr ? 3 : 2);
            }
        } catch (Exception e) {
            Log.w(TAG, "parse line error: " + e.getMessage() + " line=" + line);
        }
    }

    // Minimal JSON string/int helpers (no external dependency needed)
    public static String extractJsonString(String json, String key) {
        String pat = "\"" + key + "\"";
        int i = json.indexOf(pat);
        if (i < 0) return null;
        int c = json.indexOf(':', i + pat.length());
        if (c < 0) return null;
        int q = json.indexOf('"', c + 1);
        if (q < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int p = q + 1; p < json.length(); p++) {
            char ch = json.charAt(p);
            if (ch == '\\' && p + 1 < json.length()) {
                char n = json.charAt(p + 1);
                if (n == 'n') sb.append('\n');
                else if (n == 'r') sb.append('\r');
                else if (n == 't') sb.append('\t');
                else if (n == 'u' && p + 5 < json.length()) {
                    try {
                        sb.append((char) Integer.parseInt(json.substring(p + 2, p + 6), 16));
                        p += 4;
                    } catch (Exception e) { sb.append(n); }
                } else sb.append(n);
                p++;
            } else if (ch == '"') {
                return sb.toString();
            } else sb.append(ch);
        }
        return null;
    }

    public static int extractJsonInt(String json, String key, int def) {
        String pat = "\"" + key + "\"";
        int i = json.indexOf(pat);
        if (i < 0) return def;
        int c = json.indexOf(':', i + pat.length());
        if (c < 0) return def;
        StringBuilder num = new StringBuilder();
        for (int p = c + 1; p < json.length(); p++) {
            char ch = json.charAt(p);
            if (ch == '-' || (ch >= '0' && ch <= '9')) num.append(ch);
            else if (num.length() > 0) break;
        }
        try { return Integer.parseInt(num.toString()); } catch (Exception e) { return def; }
    }

    public static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append("\"").toString();
    }
}
