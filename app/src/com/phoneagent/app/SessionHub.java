package com.phoneagent.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Shared singleton holding config profiles and the live ClaudeSession so UI & Overlay stay in sync. */
public final class SessionHub {
    public static final class LogItem {
        public final String kind; // user / assistant / tool / status / warn
        public final String text;
        public final long ts;
        public LogItem(String kind, String text) {
            this.kind = kind;
            this.text = text;
            this.ts = System.currentTimeMillis();
        }
    }

    public interface UiListener {
        void onChanged();
    }

    private static ClaudeSession session;
    private static final List<LogItem> history = new ArrayList<>();
    private static String statusLabel = "未运行";
    private static String statusDetail = "";
    private static int statusColor = 0; // 0 idle, 1 busy, 2 ok, 3 warn
    private static final List<UiListener> listeners = new ArrayList<>();

    public static synchronized void addListener(UiListener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public static synchronized void removeListener(UiListener l) {
        listeners.remove(l);
    }

    private static void notifyAllUi() {
        List<UiListener> copy;
        synchronized (SessionHub.class) {
            copy = new ArrayList<>(listeners);
        }
        for (UiListener l : copy) l.onChanged();
    }

    public static String getStatusLabel() { return statusLabel; }
    public static String getStatusDetail() { return statusDetail; }
    public static int getStatusColor() { return statusColor; }
    public static List<LogItem> getHistorySnapshot() {
        synchronized (history) { return new ArrayList<>(history); }
    }

    private static void addLog(String kind, String text) {
        synchronized (history) {
            history.add(new LogItem(kind, text));
            while (history.size() > 200) history.remove(0);
        }
        notifyAllUi();
    }

    public static synchronized void startSession(final Context ctx) {
        if (session != null && session.isRunning()) {
            statusLabel = "运行中";
            statusColor = 2;
            notifyAllUi();
            return;
        }
        session = new ClaudeSession(ctx.getApplicationContext(), new ClaudeSession.Listener() {
            @Override public void onStatus(String stateLabel, String detail, int colorType) {
                statusLabel = stateLabel;
                statusDetail = detail;
                statusColor = colorType;
                if (detail != null && !detail.isEmpty() && colorType == 3) addLog("status", stateLabel);
                else notifyAllUi();
            }
            @Override public void onUserText(String text) { addLog("user", text); }
            @Override public void onAssistantText(String text) { addLog("assistant", text); }
            @Override public void onToolAction(String toolName, String summary) {
                String icon = toolName;
                if ("Bash".equals(toolName)) icon = "终端";
                else if ("Read".equals(toolName)) icon = "查看";
                else if ("Write".equals(toolName) || "Edit".equals(toolName)) icon = "写文件";
                addLog("tool", icon + " · " + summary);
            }
            @Override public void onExited(String reason) {
                statusLabel = "连接已断开";
                statusColor = 3;
                addLog("warn", reason);
            }
        });
        statusLabel = "正在启动 Claude…";
        statusColor = 1;
        addLog("status", "启动会话…");
        session.startSession(buildEnvFromPrefs(ctx));
        notifyAllUi();
    }

    public static synchronized void sendOrInterrupt(Context ctx, String text) {
        if (text == null || text.trim().isEmpty()) return;
        String t = text.trim();
        if (session == null || !session.isRunning()) {
            startSession(ctx);
            // Give session a moment to establish socket then send
            final String toSend = t;
            new Thread(() -> {
                for (int i = 0; i < 40; i++) {
                    try { Thread.sleep(200); } catch (Exception ignored) {}
                    if (session != null && session.isRunning()) {
                        session.sendPrompt(toSend);
                        return;
                    }
                }
            }).start();
            return;
        }
        boolean busy = statusColor == 1;
        if (busy) {
            addLog("warn", "⚡ 插话打断：" + t);
            session.interruptWithText(t);
        } else {
            session.sendPrompt(t);
        }
    }

    public static synchronized void interruptCurrent() {
        if (session != null && session.isRunning()) {
            session.interruptOnly();
            statusLabel = "已中断当前动作";
            statusColor = 3;
            notifyAllUi();
        }
    }

    public static synchronized void controlModel(String model) {
        addLog("status", "正在切换模型为 " + model + " …");
        if (session != null && session.isRunning()) session.setModel(model);
        else addLog("warn", "会话未启动，请先发送一条消息启动会话");
        prefsStaticModel = model;
    }
    public static String prefsStaticModel = "";

    public static synchronized void controlPermissionMode(String mode) {
        String cn = mode;
        if ("default".equals(mode)) cn = "标准模式";
        else if ("acceptEdits".equals(mode)) cn = "自动编辑文件";
        else if ("plan".equals(mode)) cn = "计划模式（只规划不动手）";
        else if ("bypassPermissions".equals(mode)) cn = "全自动模式";
        addLog("status", "权限模式已切换为：" + cn);
        if (session != null && session.isRunning()) session.setPermissionMode(mode);
        else addLog("warn", "会话未启动，切换将在会话启动后需重新选择");
    }

    public static synchronized void runSlash(Context ctx, String cmd, String args) {
        if (session == null || !session.isRunning()) {
            // Auto-start session and send after connection ready
            startSession(ctx);
            final String c = cmd, a = args;
            new Thread(() -> {
                for (int i = 0; i < 50; i++) {
                    try { Thread.sleep(200); } catch (Exception ignored) {}
                    if (session != null && session.isRunning()) {
                        try { Thread.sleep(800); } catch (Exception ignored) {}
                        session.sendSlash(c, a);
                        return;
                    }
                }
            }).start();
            return;
        }
        addLog("user", "执行指令：" + (cmd.startsWith("/") ? cmd : "/" + cmd) + (args != null && !args.isEmpty() ? " " + args : ""));
        statusLabel = "正在执行指令…";
        statusColor = 1;
        notifyAllUi();
        session.sendSlash(cmd, args);
    }

    public static synchronized void stopSession() {
        if (session != null) session.stop();
        statusLabel = "已停止";
        statusColor = 0;
        addLog("status", "已手动停止会话");
        notifyAllUi();
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences("pa_prefs", Context.MODE_PRIVATE);
    }

    /** Build env lines from saved profile settings for chroot Claude. */
    public static String buildEnvFromPrefs(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String profile = p.getString("active_profile", "官方订阅/登录");
        StringBuilder sb = new StringBuilder();
        if ("自定义 API 中转".equals(profile)) {
            appendEnv(sb, "ANTHROPIC_BASE_URL", p.getString("api_base_url", ""));
            appendEnv(sb, "ANTHROPIC_AUTH_TOKEN", p.getString("api_key", ""));
            appendEnv(sb, "ANTHROPIC_API_KEY", "");
            appendEnv(sb, "ANTHROPIC_MODEL", p.getString("api_model", ""));
            appendEnv(sb, "ANTHROPIC_DEFAULT_OPUS_MODEL", p.getString("api_model", ""));
            appendEnv(sb, "ANTHROPIC_DEFAULT_SONNET_MODEL", p.getString("api_model", ""));
            appendEnv(sb, "ANTHROPIC_DEFAULT_HAIKU_MODEL", p.getString("api_model", ""));
        } else if ("官方 API Key".equals(profile)) {
            appendEnv(sb, "ANTHROPIC_API_KEY", p.getString("official_key", ""));
            appendEnv(sb, "ANTHROPIC_AUTH_TOKEN", "");
        }
        appendEnv(sb, "PA_PERM_MODE", p.getString("perm_mode", "bypassPermissions"));
        String proxy = p.getString("proxy_url", "").trim();
        if (!proxy.isEmpty()) {
            appendEnv(sb, "HTTPS_PROXY", proxy);
            appendEnv(sb, "HTTP_PROXY", proxy);
        }
        return sb.toString();
    }

    private static void appendEnv(StringBuilder sb, String k, String v) {
        if (v != null) sb.append(k).append("=").append(v).append("\n");
    }
}
