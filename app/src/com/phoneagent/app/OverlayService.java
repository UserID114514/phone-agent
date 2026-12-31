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
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Minimal floating window (iOS / Miuix skin-aware). Collapsed = single pill; tap = expand + 插话. */
public class OverlayService extends Service implements SessionHub.UiListener {
    private WindowManager wm;
    private View rootView;
    private WindowManager.LayoutParams lp;
    private LinearLayout bodyBox, logBox;
    private TextView tvDot, tvOneLine, tvChevron;
    private EditText etInput;
    private ScrollView logScroll;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Theme t;
    private boolean expanded = false;

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        t = Theme.get(this);
        startForegroundNotif();
        SessionHub.addListener(this);
        buildOverlay();
        refreshUi();
    }

    private void startForegroundNotif() {
        String chId = "pa_float";
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(chId, "Agent 悬浮窗", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, chId) : new Notification.Builder(this);
        Notification n = b.setContentTitle("PhoneAgent")
                .setContentText("悬浮窗运行中 · 点击打开主界面")
                .setSmallIcon(getApplicationInfo().icon)
                .setContentIntent(pi)
                .build();
        startForeground(1002, n);
    }

    private int dp(float v) { return t.dp(this, v); }

    private void buildOverlay() {
        t = Theme.get(this);
        if (rootView != null) {
            try { wm.removeView(rootView); } catch (Exception ignored) {}
        }

        LinearLayout root = Ui.vbox(this);
        root.setBackground(t.round(this, withAlpha(t.card, 244), 22));
        root.setPadding(0, dp(4), 0, dp(4));

        LinearLayout header = Ui.hbox(this);
        header.setPadding(dp(14), dp(8), dp(12), dp(8));

        tvDot = t.label(this, "●", 12, Ui.GREEN, false);
        header.addView(tvDot);

        tvOneLine = t.label(this, SessionHub.getStatusLabel(), 12.5f, t.text1, true);
        tvOneLine.setSingleLine(true);
        tvOneLine.setEllipsize(TextUtils.TruncateAt.END);
        tvOneLine.setPadding(dp(8), 0, dp(8), 0);
        header.addView(tvOneLine, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvChevron = t.label(this, expanded ? "⌄" : "›", 17, t.text3, true);
        tvChevron.setPadding(dp(4), 0, dp(2), 0);
        header.addView(tvChevron);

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
        bodyBox.setVisibility(expanded ? View.VISIBLE : View.GONE);
        bodyBox.setPadding(dp(10), 0, dp(10), dp(4));

        logScroll = new ScrollView(this);
        logBox = Ui.vbox(this);
        logBox.setPadding(dp(10), dp(6), dp(10), dp(6));
        logScroll.setBackground(t.round(this, t.cardSoft, 14));
        logScroll.addView(logBox);
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(150));
        slLp.setMargins(0, 0, 0, dp(8));
        bodyBox.addView(logScroll, slLp);

        LinearLayout inRow = Ui.hbox(this);
        etInput = new EditText(this);
        etInput.setHint("插话或下指令…");
        etInput.setHintTextColor(t.text3);
        etInput.setTextColor(t.text1);
        etInput.setTextSize(12.5f);
        etInput.setSingleLine(true);
        etInput.setBackground(t.round(this, t.cardSoft, 18));
        etInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        etInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etInput.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEND || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN)) {
                submitText();
                return true;
            }
            return false;
        });
        etInput.setOnFocusChangeListener((v, hasFocus) -> setFocusableWindow(hasFocus));
        inRow.addView(etInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnSend = t.label(this, "↑", 16, Color.WHITE, true);
        btnSend.setGravity(Gravity.CENTER);
        btnSend.setBackground(t.pillBg(this, t.accent));
        btnSend.setOnClickListener(v -> submitText());
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        bsLp.setMargins(dp(6), 0, 0, 0);
        inRow.addView(btnSend, bsLp);
        bodyBox.addView(inRow);

        LinearLayout tinyRow = Ui.hbox(this);
        tinyRow.setGravity(Gravity.END);
        tinyRow.setPadding(dp(4), dp(6), dp(2), 0);
        TextView bStop = t.label(this, "中断当前", 11, t.text3, false);
        bStop.setPadding(dp(8), dp(2), dp(8), dp(2));
        bStop.setOnClickListener(v -> SessionHub.interruptCurrent());
        TextView bHome = t.label(this, "回桌面", 11, t.text3, false);
        bHome.setPadding(dp(8), dp(2), dp(8), dp(2));
        bHome.setOnClickListener(v -> new Thread(() -> RootBridge.su("input keyevent KEYCODE_HOME", 8)).start());
        TextView bMain = t.label(this, "主界面", 11, t.accent, false);
        bMain.setPadding(dp(8), dp(2), dp(4), dp(2));
        bMain.setOnClickListener(v -> {
            try { startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
        });
        tinyRow.addView(bStop);
        tinyRow.addView(bHome);
        tinyRow.addView(bMain);
        bodyBox.addView(tinyRow);

        root.addView(bodyBox);
        rootView = root;

        lp = new WindowManager.LayoutParams(
                dp(expanded ? 300 : 224),
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = dp(14);
        lp.y = dp(112);

        wm.addView(rootView, lp);
        rebuildLogs();
    }

    private int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private void toggleExpand() {
        expanded = !expanded;
        bodyBox.setVisibility(expanded ? View.VISIBLE : View.GONE);
        tvChevron.setText(expanded ? "⌄" : "›");
        lp.width = dp(expanded ? 300 : 224);
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        try { wm.updateViewLayout(rootView, lp); } catch (Exception ignored) {}
        rebuildLogs();
    }

    private void setFocusableWindow(boolean focusable) {
        if (lp == null || rootView == null) return;
        if (focusable) {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        } else {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            etInput.clearFocus();
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(etInput.getWindowToken(), 0);
            } catch (Exception ignored) {}
        }
        try { wm.updateViewLayout(rootView, lp); } catch (Exception ignored) {}
    }

    private void submitText() {
        String s = etInput.getText() != null ? etInput.getText().toString().trim() : "";
        etInput.setText("");
        setFocusableWindow(false);
        if (s.isEmpty()) return;
        new Thread(() -> {
            RootBridge.ensureRootd(this);
            SessionHub.sendOrInterrupt(this, s);
        }).start();
    }

    private void refreshUi() {
        if (tvDot == null) return;
        t = Theme.get(this);
        int c = SessionHub.getStatusColor();
        int dot = c == 1 ? 0xFFF59E0B : (c == 2 ? 0xFF34D399 : (c == 3 ? 0xFFEF4444 : t.text3));
        tvDot.setTextColor(dot);

        String line = SessionHub.getStatusLabel();
        List<SessionHub.LogItem> items = SessionHub.getHistorySnapshot();
        for (int i = items.size() - 1; i >= 0; i--) {
            SessionHub.LogItem it = items.get(i);
            if ("tool".equals(it.kind)) { line = it.text; break; }
            if ("assistant".equals(it.kind)) { line = it.text; break; }
        }
        tvOneLine.setText(line);
        rebuildLogs();
    }

    private void rebuildLogs() {
        if (logBox == null) return;
        logBox.removeAllViews();
        t = Theme.get(this);
        List<SessionHub.LogItem> items = SessionHub.getHistorySnapshot();
        int start = Math.max(0, items.size() - 12);
        for (int i = start; i < items.size(); i++) {
            SessionHub.LogItem it = items.get(i);
            TextView tv = t.label(this, "", 11.5f, t.text2, false);
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            switch (it.kind) {
                case "user": tv.setText("你：" + it.text); tv.setTextColor(t.accent); break;
                case "assistant": tv.setText(it.text); tv.setTextColor(t.text1); break;
                case "tool": tv.setText("⚙ " + it.text); tv.setTextColor(t.text3); break;
                case "warn": tv.setText(it.text); tv.setTextColor(0xFFEF4444); break;
                default: tv.setText("· " + it.text); tv.setTextColor(t.text3); break;
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(2), 0, dp(2));
            logBox.addView(tv, lp);
        }
        if (logScroll != null) logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override public void onChanged() { handler.post(this::refreshUi); }
    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        SessionHub.removeListener(this);
        if (rootView != null) {
            try { wm.removeView(rootView); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
