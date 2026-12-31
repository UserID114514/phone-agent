package com.phoneagent.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Thin floating assistant overlay attached to the shared persistent Claude PTY session. */
public class OverlayService extends Service implements SessionManager.Listener {
    private WindowManager wm;
    private View rootView;
    private WindowManager.LayoutParams lp;
    private Theme t;

    private LinearLayout bodyBox;
    private TextView tvDot, tvStatus, tvRecentText, tvToggleArrow;
    private EditText etInput;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean expanded = false;

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        startFgNotification();
        SessionManager.get(this).addListener(this);
        buildOverlay();
    }

    private void startFgNotification() {
        String ch = "pa_overlay_ch";
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(ch, "悬浮助手", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, ch) : new Notification.Builder(this);
        startForeground(2001, b.setContentTitle("PhoneAgent 悬浮助手")
                .setContentText("点击返回主终端").setSmallIcon(getApplicationInfo().icon).setContentIntent(pi).build());
    }

    private int dp(float v) { return t.dp(this, v); }

    private void buildOverlay() {
        t = Theme.get(this);
        LinearLayout root = Ui.vbox(this);
        // Subtle frosted card look with elevation
        root.setBackground(t.round(this, t.dark ? 0xF218181C : 0xF8FFFFFF, 22));
        root.setElevation(dp(8));

        // Header row: status dot + current task + expand arrow
        LinearLayout header = Ui.hbox(this);
        header.setPadding(dp(14), dp(10), dp(12), dp(10));

        tvDot = t.label(this, "●", 11, t.accent, false);
        header.addView(tvDot);

        tvStatus = t.label(this, "已连接 · 待命", 12.5f, t.text1, true);
        tvStatus.setSingleLine(true);
        tvStatus.setEllipsize(TextUtils.TruncateAt.END);
        tvStatus.setPadding(dp(8), 0, dp(6), 0);
        header.addView(tvStatus, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvToggleArrow = t.label(this, "⌄", 15, t.text3, true);
        tvToggleArrow.setPadding(dp(4), 0, 0, 0);
        header.addView(tvToggleArrow);

        // Drag & tap handler
        final int[] touch = new int[3];
        header.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    touch[0] = (int) ev.getRawX();
                    touch[1] = (int) ev.getRawY();
                    touch[2] = 0;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) ev.getRawX() - touch[0];
                    int dy = (int) ev.getRawY() - touch[1];
                    if (Math.abs(dx) + Math.abs(dy) > dp(6)) {
                        touch[2] = 1;
                        lp.x -= dx;
                        lp.y += dy;
                        touch[0] = (int) ev.getRawX();
                        touch[1] = (int) ev.getRawY();
                        try { wm.updateViewLayout(rootView, lp); } catch (Exception ignored) {}
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (touch[2] == 0) toggleExpand();
                    return true;
            }
            return false;
        });
        root.addView(header);

        bodyBox = Ui.vbox(this);
        bodyBox.setVisibility(View.GONE);
        bodyBox.setPadding(dp(10), 0, dp(10), dp(10));

        // Latest screen summary block
        tvRecentText = t.label(this, "", 12, t.text2, false);
        tvRecentText.setMaxLines(5);
        tvRecentText.setEllipsize(TextUtils.TruncateAt.END);
        tvRecentText.setBackground(t.round(this, t.cardSoft, 14));
        tvRecentText.setPadding(dp(10), dp(8), dp(10), dp(8));
        bodyBox.addView(tvRecentText);

        // Quick action row: Esc interrupt / Enter / Mode / Main UI
        LinearLayout quick = Ui.hbox(this);
        quick.setPadding(0, dp(8), 0, dp(8));
        addQuickChip(quick, "中断 Esc", () -> { SessionManager.get(this).client.interrupt(); });
        addQuickChip(quick, "回车", () -> { SessionManager.get(this).client.sendKey("ENTER"); });
        addQuickChip(quick, "切模式", () -> { SessionManager.get(this).client.sendKey("SHIFT_TAB"); });
        addQuickChip(quick, "主界面", () -> {
            try { startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
        });
        bodyBox.addView(quick);

        // 插话 input row
        LinearLayout inRow = Ui.hbox(this);
        etInput = new EditText(this);
        etInput.setHint("插话 / 发送指令…");
        etInput.setHintTextColor(t.text3);
        etInput.setTextColor(t.text1);
        etInput.setTextSize(13);
        etInput.setSingleLine(true);
        etInput.setBackground(t.round(this, t.cardSoft, 18));
        etInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        etInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etInput.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEND || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN)) {
                sendInterject();
                return true;
            }
            return false;
        });
        etInput.setOnFocusChangeListener((v, f) -> setOverlayFocusable(f));
        inRow.addView(etInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView sendB = t.label(this, "发送", 13, Color.WHITE, true);
        sendB.setGravity(Gravity.CENTER);
        sendB.setBackground(t.pillBg(this, t.accent));
        sendB.setPadding(dp(14), dp(9), dp(14), dp(9));
        sendB.setOnClickListener(v -> sendInterject());
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbLp.setMargins(dp(6), 0, 0, 0);
        inRow.addView(sendB, sbLp);
        bodyBox.addView(inRow);

        // Close overlay tiny button
        TextView closeT = t.label(this, "收起悬浮窗 ×", 11, t.text3, false);
        closeT.setGravity(Gravity.CENTER);
        closeT.setPadding(dp(8), dp(8), dp(8), dp(2));
        closeT.setOnClickListener(v -> stopSelf());
        bodyBox.addView(closeT);

        root.addView(bodyBox);
        rootView = root;

        lp = new WindowManager.LayoutParams(
                dp(expanded ? 316 : 236),
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = dp(12);
        lp.y = dp(96);

        wm.addView(rootView, lp);
        refreshContent();
        // Ensure underlying session bridge is connected
        SessionManager.get(this).connect("default");
    }

    private void addQuickChip(LinearLayout row, String text, Runnable onClick) {
        TextView tv = t.label(this, text, 11, t.text1, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(t.round(this, t.cardSoft, 10));
        tv.setPadding(dp(8), dp(7), dp(8), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(tv, lp);
        tv.setOnClickListener(v -> onClick.run());
    }

    private void toggleExpand() {
        expanded = !expanded;
        bodyBox.setVisibility(expanded ? View.VISIBLE : View.GONE);
        tvToggleArrow.setText(expanded ? "⌃" : "⌄");
        lp.width = dp(expanded ? 316 : 236);
        try { wm.updateViewLayout(rootView, lp); } catch (Exception ignored) {}
        refreshContent();
    }

    private void setOverlayFocusable(boolean focusable) {
        if (lp == null || rootView == null) return;
        if (focusable) {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        } else {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            if (etInput != null) etInput.clearFocus();
            try {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (etInput != null) imm.hideSoftInputFromWindow(etInput.getWindowToken(), 0);
            } catch (Exception ignored) {}
        }
        try { wm.updateViewLayout(rootView, lp); } catch (Exception ignored) {}
    }

    private void sendInterject() {
        String s = etInput.getText() != null ? etInput.getText().toString().trim() : "";
        etInput.setText("");
        setOverlayFocusable(false);
        if (s.isEmpty()) return;

        SessionManager sm = SessionManager.get(this);
        if (sm.client == null || !sm.client.isRunning()) sm.connect("default");
        // If Claude currently busy (shows esc to interrupt), send Esc first then text+Enter
        String hint = sm.getStatusHint();
        boolean busy = hint != null && hint.contains("正在");
        // Use interject with interrupt flag on busy, pure text+Enter otherwise
        if (busy) {
            sm.client.sendKey("ESC");
            handler.postDelayed(() -> {
                if (sm.client != null) {
                    sm.client.sendText(s);
                    handler.postDelayed(() -> sm.client.sendKey("ENTER"), 160);
                }
            }, 300);
        } else {
            if (sm.client != null) {
                sm.client.sendText(s);
                handler.postDelayed(() -> sm.client.sendKey("ENTER"), 120);
            }
        }
        tvStatus.setText("已发送插话：" + (s.length() > 12 ? s.substring(0, 12) + "…" : s));
    }

    private void refreshContent() {
        if (tvStatus == null) return;
        SessionManager sm = SessionManager.get(this);
        String hint = sm.getStatusHint();
        tvStatus.setText(hint == null || hint.isEmpty() ? "Claude 就绪" : hint);
        tvDot.setTextColor(hint != null && hint.contains("正在") ? 0xFFF59E0B : t.accent);
        String plain = sm.term.plainTail(5);
        tvRecentText.setText(plain.isEmpty() ? "等待屏幕输出…" : plain);
    }

    // ==================== SessionManager.Listener ====================
    @Override public void onTermUpdated(TerminalEmulator term) { handler.post(this::refreshContent); }
    @Override public void onConnectionChanged(boolean connected) { handler.post(this::refreshContent); }
    @Override public void onHistoryReady(String json) {}
    @Override public void onSessionMeta(String key, String resumeId) {}
    @Override public void onStatusHint(String text) { handler.post(this::refreshContent); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Re-read theme on restart
        Theme newT = Theme.get(this);
        if (rootView != null && (newT.dark != t.dark || !newT.style.equals(t.style))) {
            t = newT;
            try { wm.removeView(rootView); } catch (Exception ignored) {}
            rootView = null;
            buildOverlay();
        }
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        SessionManager.get(this).removeListener(this);
        if (rootView != null) { try { wm.removeView(rootView); } catch (Exception ignored) {} }
        super.onDestroy();
    }
}
