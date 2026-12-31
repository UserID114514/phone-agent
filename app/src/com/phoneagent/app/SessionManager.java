package com.phoneagent.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Process-wide session state shared between MainActivity and OverlayService. */
public final class SessionManager implements PtySessionClient.Callback {
    public interface Listener {
        void onTermUpdated(TerminalEmulator term);
        void onConnectionChanged(boolean connected);
        void onHistoryReady(String json);
        void onSessionMeta(String key, String resumeId);
        void onStatusHint(String text);
    }

    private static SessionManager instance;
    public static synchronized SessionManager get(Context ctx) {
        if (instance == null) instance = new SessionManager(ctx.getApplicationContext());
        return instance;
    }

    public final TerminalEmulator term = new TerminalEmulator(40, 100);
    public PtySessionClient client;
    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private boolean connected = false;
    private String resumeId = null;
    private String statusHint = "未连接";
    private String lastHistoryJson = "[]";
    private int layoutRows = 0, layoutCols = 0;
    private final Runnable flushRunnable = new Runnable() {
        @Override public void run() { flushNow(); }
    };
    private long lastFlushAt = 0;

    private SessionManager(Context ctx) {
        this.ctx = ctx;
    }

    public boolean isConnected() { return connected; }
    public String getResumeId() { return resumeId; }
    public String getStatusHint() { return statusHint; }
    public String getLastHistoryJson() { return lastHistoryJson; }

    public void addListener(Listener l) {
        synchronized (listeners) {
            if (!listeners.contains(l)) listeners.add(l);
        }
        l.onTermUpdated(term);
    }

    public void removeListener(Listener l) {
        synchronized (listeners) { listeners.remove(l); }
    }

    public synchronized void connect(String key) {
        if (client != null && client.isRunning()) {
            if (key != null && !key.equals(client.getKey())) client.attachKey(key);
            return;
        }
        client = new PtySessionClient(ctx, this);
        client.open(key == null ? "default" : key);
    }

    public void newSession() {
        term.resetScreen();
        if (client != null) client.newSession();
    }

    public void resumeSession(String sessionId) {
        term.resetScreen();
        if (client != null) client.resumeSession(sessionId);
    }

    public void requestHistory() {
        if (client == null || !client.isRunning()) connect("default");
        new Thread(() -> {
            for (int i = 0; i < 30; i++) {
                try { Thread.sleep(200); } catch (Exception ignored) {}
                if (client != null && client.isRunning()) {
                    try { Thread.sleep(400); } catch (Exception ignored) {}
                    client.requestHistory();
                    return;
                }
            }
        }).start();
    }

    // ==================== PtySessionClient.Callback ====================

    public void setLayoutSize(int rows, int cols) {
        layoutRows = rows;
        layoutCols = cols;
        if (client != null && client.isRunning() && rows > 0 && cols > 0) {
            client.resize(rows, cols);
        }
    }

    @Override public void onConnected(boolean ok) {
        connected = ok;
        statusHint = ok ? "运行中" : "未连接";
        if (ok && layoutRows > 0 && layoutCols > 0 && client != null) {
            client.resize(layoutRows, layoutCols);
        }
        synchronized (listeners) {
            for (Listener l : new ArrayList<>(listeners)) l.onConnectionChanged(ok);
        }
    }

    @Override public void onTermBytes(byte[] data) {
        synchronized (term) {
            term.feed(data);
        }
        // Also extract lightweight status hint (busy vs idle)
        try {
            String tail = term.plainTail(6);
            if (tail.contains("esc to interrupt")) statusHint = "Claude 正在执行…";
            else if (tail.contains("❯") || tail.contains(">")) {
                if (!statusHint.startsWith("未")) statusHint = "待命 · 可随时输入指令";
            }
        } catch (Exception ignored) {}

        main.removeCallbacks(flushRunnable);
        long now = System.currentTimeMillis();
        long since = now - lastFlushAt;
        if (since > 60) {
            flushNow();
        } else {
            main.postDelayed(flushRunnable, 60 - since);
        }
    }

    private void flushNow() {
        lastFlushAt = System.currentTimeMillis();
        synchronized (listeners) {
            for (Listener l : new ArrayList<>(listeners)) {
                l.onTermUpdated(term);
                l.onStatusHint(statusHint);
            }
        }
    }

    @Override public void onSessionInfo(String key, String rid, boolean isNew) {
        resumeId = rid;
        synchronized (listeners) {
            for (Listener l : new ArrayList<>(listeners)) l.onSessionMeta(key, rid);
        }
    }

    @Override public void onHistory(String jsonItems) {
        lastHistoryJson = jsonItems;
        synchronized (listeners) {
            for (Listener l : new ArrayList<>(listeners)) l.onHistoryReady(jsonItems);
        }
    }

    @Override public void onNotice(String message) {
        statusHint = message;
        synchronized (listeners) {
            for (Listener l : new ArrayList<>(listeners)) l.onStatusHint(message);
        }
    }
}
