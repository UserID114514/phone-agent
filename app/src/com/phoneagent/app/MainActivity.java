package com.phoneagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * PhoneAgent — native-terminal-first UI with two design languages:
 *  iOS  : grouped white cards, hairline dividers, flush tab bar, #007AFF
 *  Miuix: big squircle cards, floating pill dock, #3482FF
 */
public class MainActivity extends Activity implements SessionManager.Listener, SettingsPanel.Host {
    private Theme t;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout headerBar;
    private TextView tvTitle, tvConnBadge;
    private View darkBtn, floatBtn, plusBtn;

    private FrameLayout pageContainer;
    private FrameLayout termPage, historyPage, settingsSummaryPage;
    private TermView termView;
    private EditText inputField;
    private LinearLayout stripRow;

    private LinearLayout historyListBox;
    private TextView historyStateLabel;

    private FrameLayout bottomNavWrap;
    private LinearLayout navBar;
    private final TabIcon[] tabIcons = new TabIcon[3];
    private final TextView[] tabLabels = new TextView[3];
    private int currentTab = 0;

    private boolean rootOk = false, envOk = false, initializing = false;
    private LinearLayout promptOverlay;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUI();
    }

    @Override public Activity activity() { return this; }

    // ==================== UI Construction ====================
    private void buildUI() {
        t = Theme.get(this);
        getWindow().setStatusBarColor(t.bg);
        getWindow().setNavigationBarColor(t.bg);
        getWindow().getDecorView().setSystemUiVisibility(t.dark ? 0 : 0x00002000);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        rootFrame = new FrameLayout(this);
        mainColumn = Ui.vbox(this);
        mainColumn.setBackgroundColor(t.bg);
        rootFrame.addView(mainColumn);

        buildHeader();
        buildConnBadge();
        buildPages();
        buildBottomNav();
        setContentView(rootFrame);

        selectTab(currentTab, true);
        SessionManager.get(this).addListener(this);
        checkEnvAndConnect();
    }

    private void buildHeader() {
        headerBar = Ui.hbox(this);
        headerBar.setPadding(t.dp(this, 20), t.dp(this, 16), t.dp(this, 16), t.dp(this, 6));

        tvTitle = t.label(this, tabTitle(currentTab), 30, t.text1, true);
        headerBar.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        darkBtn = circleAction(new ActionIcon(this, t.dark ? ActionIcon.SUN : ActionIcon.MOON), t.card, t.text1);
        darkBtn.setOnClickListener(v -> toggleDarkNow());
        headerBar.addView(darkBtn, marginLp(t.dp(this, 36), t.dp(this, 36), t.dp(this, 8)));

        floatBtn = circleAction(new ActionIcon(this, ActionIcon.FLOAT), t.accentSoft, t.accent);
        floatBtn.setOnClickListener(v -> toggleFloating());
        headerBar.addView(floatBtn, marginLp(t.dp(this, 36), t.dp(this, 36), t.dp(this, 8)));

        plusBtn = circleAction(new ActionIcon(this, ActionIcon.PLUS), t.accentSoft, t.accent);
        plusBtn.setOnClickListener(v -> confirmNewSession());
        headerBar.addView(plusBtn, marginLp(t.dp(this, 36), t.dp(this, 36), t.dp(this, 8)));

        mainColumn.addView(headerBar);
    }

    private LinearLayout.LayoutParams marginLp(int w, int h, int left) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.setMargins(left, 0, 0, 0);
        return lp;
    }

    private View circleAction(ActionIcon icon, int bgColor, int iconColor) {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackground(t.pillBg(this, bgColor));
        icon.setIconColor(iconColor);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(t.dp(this, 20), t.dp(this, 20));
        lp.gravity = Gravity.CENTER;
        wrap.addView(icon, lp);
        return wrap;
    }

    private void buildConnBadge() {
        tvConnBadge = t.label(this, "正在检测环境…", 12.5f, t.text3, false);
        tvConnBadge.setPadding(t.dp(this, 22), 0, t.dp(this, 22), t.dp(this, 8));
        tvConnBadge.setSingleLine(true);
        tvConnBadge.setEllipsize(TextUtils.TruncateAt.END);
        mainColumn.addView(tvConnBadge);
    }

    private void buildPages() {
        pageContainer = new FrameLayout(this);
        mainColumn.addView(pageContainer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        buildTermPage();
        buildHistoryPage();
        buildSettingsSummaryPage();
        pageContainer.addView(termPage);
        pageContainer.addView(historyPage);
        pageContainer.addView(settingsSummaryPage);
    }

    // ---------- Terminal page ----------
    private void buildTermPage() {
        termPage = new FrameLayout(this);
        LinearLayout col = Ui.vbox(this);
        col.setPadding(t.dp(this, 16), 0, t.dp(this, 16), 0);
        termPage.addView(col);

        LinearLayout termCard = Ui.vbox(this);
        termCard.setBackground(t.round(this, 0xFF0C0E14, t.style.equals(Theme.MIUIX) ? 22 : 16));
        termCard.setPadding(t.dp(this, 6), t.dp(this, 6), t.dp(this, 6), t.dp(this, 6));

        termView = new TermView(this, SessionManager.get(this).term);
        termView.setColors(0xFF0C0E14, 0xFFE8EAF0);
        termView.setOnInteractionListener(new TermView.OnInteractionListener() {
            @Override public void onTouchBackToTerminal() { if (termView != null) termView.snapToBottom(); }
            @Override public void onUserScroll() {}
            @Override public void onResized(int rows, int cols) {
                SessionManager.get(MainActivity.this).setLayoutSize(rows, cols);
            }
        });
        termView.setFontSizeSp(11.5f);
        termCard.addView(termView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        col.addView(termCard, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        stripRow = Ui.hbox(this);
        stripRow.setPadding(0, t.dp(this, 10), 0, t.dp(this, 2));
        hsv.addView(stripRow);

        addChip("Esc", () -> sendKeySafe("ESC"));
        addChip("Tab", () -> sendKeySafe("TAB"));
        addChip("切模式", () -> sendKeySafe("SHIFT_TAB"));
        addChip("/", () -> { inputField.setText("/"); inputField.setSelection(1); inputField.requestFocus(); });
        addChip("Ctrl+C", () -> sendKeySafe("CTRLC"));
        addChip("中断", () -> { if (SessionManager.get(this).client != null) SessionManager.get(this).client.interrupt(); });
        addChip("A−", () -> termView.setFontSizeSp(Math.max(8f, termView.getFontSizeSp() - 1)));
        addChip("A＋", () -> termView.setFontSizeSp(Math.min(18f, termView.getFontSizeSp() + 1)));
        addChip("↑", () -> sendKeySafe("UP"));
        addChip("↓", () -> sendKeySafe("DOWN"));
        addChip("斜杠命令", this::showQuickSlashMenu);
        col.addView(hsv);

        LinearLayout inBar = Ui.hbox(this);
        inBar.setBackground(t.cardBg(this));
        inBar.setPadding(t.dp(this, 14), t.dp(this, 5), t.dp(this, 5), t.dp(this, 5));

        inputField = new EditText(this);
        inputField.setHint("输入指令，或随时插话…");
        inputField.setHintTextColor(t.text3);
        inputField.setTextColor(t.text1);
        inputField.setTextSize(15);
        inputField.setSingleLine(true);
        inputField.setBackgroundColor(Color.TRANSPARENT);
        inputField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        inputField.setOnEditorActionListener((v, id, ev) -> {
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { submitInput(); return true; }
            return false;
        });
        inBar.addView(inputField, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView sendBtn = t.label(this, "发送", 14, Color.WHITE, true);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(t.pillBg(this, t.accent));
        sendBtn.setPadding(t.dp(this, 18), t.dp(this, 10), t.dp(this, 18), t.dp(this, 10));
        sendBtn.setOnClickListener(v -> submitInput());
        inBar.addView(sendBtn);

        LinearLayout.LayoutParams ibLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ibLp.setMargins(0, t.dp(this, 8), 0, t.dp(this, 6));
        col.addView(inBar, ibLp);

        termPage.setPadding(0, 0, 0, t.style.equals(Theme.MIUIX) ? t.dp(this, 86) : t.dp(this, 58));
    }

    private void addChip(String label, Runnable action) {
        TextView tv = t.label(this, label, 12.5f, t.text1, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(t.round(this, t.card, 10));
        tv.setPadding(t.dp(this, 13), t.dp(this, 8), t.dp(this, 13), t.dp(this, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, t.dp(this, 7), 0);
        stripRow.addView(tv, lp);
        tv.setOnClickListener(v -> action.run());
    }

    private void sendKeySafe(String key) {
        PtySessionClient c = SessionManager.get(this).client;
        if (c != null) c.sendKey(key);
    }

    private void submitInput() {
        String s = inputField.getText() != null ? inputField.getText().toString() : "";
        if (s.isEmpty()) return;
        inputField.setText("");
        if (!ensureReady()) return;
        SessionManager sm = SessionManager.get(this);
        if (sm.client == null || !sm.client.isRunning()) {
            sm.connect("default");
            new Thread(() -> {
                for (int i = 0; i < 40; i++) {
                    try { Thread.sleep(250); } catch (Exception ignored) {}
                    if (sm.client != null && sm.client.isRunning()) {
                        try { Thread.sleep(1500); } catch (Exception ignored) {}
                        sm.client.sendText(s + "\r");
                        return;
                    }
                }
            }).start();
        } else {
            sm.client.sendText(s);
            if (termView != null) termView.snapToBottom();
        }
    }

    @Override public void requestFocusInputAndSend(String text) {
        selectTab(0);
        SessionManager sm = SessionManager.get(this);
        if (sm.client == null || !sm.client.isRunning()) sm.connect("default");
        sm.client.sendText(text);
        if (termView != null) termView.snapToBottom();
    }

    // ---------- History page ----------
    private void buildHistoryPage() {
        historyPage = new FrameLayout(this);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = Ui.vbox(this);
        col.setPadding(t.dp(this, 16), 0, t.dp(this, 16), t.dp(this, 96));
        sv.addView(col);
        historyPage.addView(sv);

        LinearLayout top = Ui.hbox(this);
        top.setPadding(t.dp(this, 4), t.dp(this, 4), t.dp(this, 2), t.dp(this, 10));
        historyStateLabel = t.label(this, "正在读取历史会话…", 13, t.text3, false);
        top.addView(historyStateLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = t.label(this, "刷新", 13, t.accent, true);
        refresh.setPadding(t.dp(this, 10), t.dp(this, 6), t.dp(this, 6), t.dp(this, 6));
        refresh.setOnClickListener(v -> loadHistoryNow());
        top.addView(refresh);
        col.addView(top);

        historyListBox = Ui.vbox(this);
        col.addView(historyListBox);
        historyPage.setVisibility(View.GONE);
    }

    private void loadHistoryNow() {
        historyStateLabel.setText("正在读取历史记录…");
        if (!ensureReady()) return;
        SessionManager.get(this).requestHistory();
    }

    private void renderHistory(String json) {
        historyListBox.removeAllViews();
        try {
            JSONArray arr = new JSONArray(json);
            historyStateLabel.setText("共 " + arr.length() + " 个历史对话 · 点击恢复上下文");
            if (arr.length() == 0) {
                TextView empty = t.label(this, "还没有历史对话。回到终端发一句指令，它就会出现在这里。", 14, t.text3, false);
                empty.setPadding(t.dp(this, 16), t.dp(this, 28), t.dp(this, 16), t.dp(this, 28));
                empty.setGravity(Gravity.CENTER);
                empty.setBackground(t.cardBg(this));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, t.dp(this, 12), 0, 0);
                historyListBox.addView(empty, lp);
                return;
            }
            LinearLayout card = Ui.vbox(this);
            card.setBackground(t.cardBg(this));
            for (int i = 0; i < arr.length(); i++) {
                final JSONObject o = arr.getJSONObject(i);
                final String sid = o.optString("session_id");
                String title = o.optString("title", "会话");
                long ts = o.optLong("ts", 0);
                String when = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(ts));
                String sub = when + (o.optBoolean("running", false) ? "  ·  进行中" : "") + "  ·  " + sid.substring(0, Math.min(8, sid.length()));

                LinearLayout row = Ui.hbox(this);
                row.setPadding(t.dp(this, 16), t.dp(this, 13), t.dp(this, 14), t.dp(this, 13));
                LinearLayout texts = Ui.vbox(this);
                TextView tt = t.label(this, title, 15, t.text1, false);
                tt.setMaxLines(2);
                tt.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(tt);
                TextView st = t.label(this, sub, 12, t.text3, false);
                st.setPadding(0, t.dp(this, 3), 0, 0);
                texts.addView(st);
                row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(t.label(this, "›", 20, t.text3, false));

                row.setOnClickListener(v -> resumeFromHistory(sid));
                card.addView(row);
                if (i < arr.length() - 1) {
                    View div = new View(this);
                    div.setBackgroundColor(t.divider);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(this, 1));
                    dlp.setMargins(t.dp(this, 16), 0, 0, 0);
                    card.addView(div, dlp);
                }
            }
            historyListBox.addView(card);
        } catch (Exception e) {
            historyStateLabel.setText("解析历史失败：" + e.getMessage());
        }
    }

    private void resumeFromHistory(String sid) {
        if (!ensureReady()) return;
        SessionManager sm = SessionManager.get(this);
        if (sm.client == null || !sm.client.isRunning()) sm.connect("default");
        new Thread(() -> {
            for (int k = 0; k < 30; k++) {
                try { Thread.sleep(150); } catch (Exception ignored) {}
                if (sm.client != null && sm.client.isRunning()) {
                    try { Thread.sleep(600); } catch (Exception ignored) {}
                    sm.resumeSession(sid);
                    handler.post(() -> {
                        selectTab(0);
                        Toast.makeText(this, "已恢复历史对话", Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
            }
        }).start();
    }

    // ---------- Settings summary page ----------
    private void buildSettingsSummaryPage() {
        settingsSummaryPage = new FrameLayout(this);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = Ui.vbox(this);
        col.setPadding(t.dp(this, 16), t.dp(this, 2), t.dp(this, 16), t.dp(this, 96));
        sv.addView(col);
        settingsSummaryPage.addView(sv);

        LinearLayout skinCard = Ui.vbox(this);
        skinCard.setBackground(t.cardBg(this));
        LinearLayout skIn = Ui.vbox(this);
        skIn.setPadding(t.dp(this, 18), t.dp(this, 16), t.dp(this, 18), t.dp(this, 16));
        skIn.addView(t.label(this, "界面风格", 13, t.text3, false));
        LinearLayout skinRow = Ui.hbox(this);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srLp.setMargins(0, t.dp(this, 10), 0, 0);

        LinearLayout bIos = styleOption("iOS 原生风", "分组白卡 · 底栏 Tab · 系统蓝", t.style.equals(Theme.IOS), () -> {
            Theme.setStyle(this, Theme.IOS, t.dark); onSkinChanged();
        });
        LinearLayout bMi = styleOption("Miuix 澎湃风", "大圆角卡片 · 悬浮胶囊 Dock · 澎湃蓝", t.style.equals(Theme.MIUIX), () -> {
            Theme.setStyle(this, Theme.MIUIX, t.dark); onSkinChanged();
        });
        LinearLayout.LayoutParams b1lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams b2lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        b2lp.setMargins(t.dp(this, 10), 0, 0, 0);
        skinRow.addView(bIos, b1lp);
        skinRow.addView(bMi, b2lp);
        skIn.addView(skinRow, srLp);
        skinCard.addView(skIn);
        col.addView(skinCard);

        LinearLayout darkCard = Ui.vbox(this);
        darkCard.setBackground(t.cardBg(this));
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dcLp.setMargins(0, t.dp(this, 12), 0, 0);
        darkCard.addView(t.switchRow(this, "深色模式", "立即切换浅色 / 深色", t.dark, this::toggleDarkNow));
        col.addView(darkCard, dcLp);

        LinearLayout actionsCard = Ui.vbox(this);
        actionsCard.setBackground(t.cardBg(this));
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        acLp.setMargins(0, t.dp(this, 12), 0, 0);
        col.addView(actionsCard, acLp);
        addEntry(actionsCard, "命令与功能控制台", "所有斜杠命令中文按钮、版本更新、记忆编辑", () -> new SettingsPanel(this).show());
        addEntry(actionsCard, "模型接口与密钥", "填写 BASE_URL / Key，自动拉取模型列表", () -> new SettingsPanel(this).showApiDialog());
        addEntry(actionsCard, "开启全新对话", "保留历史，开始新会话", this::confirmNewSession);
        settingsSummaryPage.setVisibility(View.GONE);
    }

    private LinearLayout styleOption(String title, String sub, boolean selected, Runnable onClick) {
        LinearLayout box = Ui.vbox(this);
        TextView a = t.label(this, title, 15, selected ? t.accent : t.text1, true);
        TextView b = t.label(this, sub, 11.5f, t.text3, false);
        b.setPadding(0, t.dp(this, 3), 0, 0);
        box.addView(a);
        box.addView(b);
        box.setPadding(t.dp(this, 12), t.dp(this, 12), t.dp(this, 12), t.dp(this, 12));
        if (selected) {
            android.graphics.drawable.GradientDrawable g = t.round(this, t.accentSoft, t.style.equals(Theme.MIUIX) ? 18 : 12);
            g.setStroke(t.dp(this, 1.5f), t.accent);
            box.setBackground(g);
        } else {
            box.setBackground(t.round(this, t.cardSoft, t.style.equals(Theme.MIUIX) ? 18 : 12));
        }
        box.setOnClickListener(v -> onClick.run());
        return box;
    }

    private void addEntry(LinearLayout parent, String title, String sub, Runnable click) {
        LinearLayout row = Ui.hbox(this);
        row.setPadding(t.dp(this, 16), t.dp(this, 13), t.dp(this, 16), t.dp(this, 13));
        LinearLayout col = Ui.vbox(this);
        col.addView(t.label(this, title, 15, t.text1, false));
        TextView s = t.label(this, sub, 12, t.text3, false);
        s.setPadding(0, t.dp(this, 2), 0, 0);
        col.addView(s);
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t.label(this, "›", 20, t.text3, false));
        parent.addView(row);
        row.setOnClickListener(v -> click.run());
        View div = new View(this);
        div.setBackgroundColor(t.divider);
        parent.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(this, 1)));
    }

    // ==================== Bottom Navigation ====================
    private void buildBottomNav() {
        bottomNavWrap = new FrameLayout(this);
        navBar = Ui.hbox(this);
        boolean miuix = t.style.equals(Theme.MIUIX);
        if (miuix) {
            navBar.setBackground(t.round(this, t.navBg, 30));
            navBar.setElevation(t.dp(this, 8));
            navBar.setPadding(t.dp(this, 10), t.dp(this, 6), t.dp(this, 10), t.dp(this, 6));
            FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.setMargins(t.dp(this, 24), t.dp(this, 6), t.dp(this, 24), t.dp(this, 12));
            bottomNavWrap.addView(navBar, nlp);
        } else {
            navBar.setBackgroundColor(t.navBg);
            navBar.setPadding(0, t.dp(this, 6), 0, t.dp(this, 4));
            View hair = new View(this);
            hair.setBackgroundColor(t.divider);
            FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, t.dp(this, 1));
            hlp.gravity = Gravity.TOP;
            bottomNavWrap.addView(hair, hlp);
            bottomNavWrap.addView(navBar);
        }

        String[] titles = {"终端", "历史", "设置"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = Ui.vbox(this);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(t.dp(this, 50));
            tabIcons[i] = new TabIcon(this, i);
            tabLabels[i] = t.label(this, titles[i], 11.5f, t.text3, false);
            tabLabels[i].setGravity(Gravity.CENTER);
            item.addView(tabIcons[i], new LinearLayout.LayoutParams(t.dp(this, 24), t.dp(this, 24)));
            LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tlLp.setMargins(0, t.dp(this, 2), 0, 0);
            item.addView(tabLabels[i], tlLp);
            item.setOnClickListener(v -> selectTab(idx));
            navBar.addView(item, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }

        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.gravity = Gravity.BOTTOM;
        bottomNavWrap.setLayoutParams(nlp);
        rootFrame.addView(bottomNavWrap);
    }

    private String tabTitle(int idx) {
        return idx == 1 ? "历史对话" : (idx == 2 ? "设置与功能" : "终端");
    }

    private void selectTab(int idx) { selectTab(idx, false); }

    private void selectTab(int idx, boolean first) {
        currentTab = idx;
        termPage.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        historyPage.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        settingsSummaryPage.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        plusBtn.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        tvTitle.setText(tabTitle(idx));
        if (idx == 1) loadHistoryNow();
        for (int i = 0; i < 3; i++) {
            int col = i == idx ? t.accent : t.text3;
            tabIcons[i].setIconColor(col);
            tabLabels[i].setTextColor(col);
            tabLabels[i].setTypeface(Typeface.create("sans-serif", i == idx ? Typeface.BOLD : Typeface.NORMAL));
        }
        if (idx == 0) handler.postDelayed(() -> { if (termView != null) termView.invalidate(); }, 60);
    }

    private void toggleDarkNow() {
        Theme.setStyle(this, t.style, !t.dark);
        onSkinChanged();
    }

    @Override public void onSkinChanged() {
        SessionManager.get(this).removeListener(this);
        buildUI();
    }

    private void confirmNewSession() {
        new AlertDialog.Builder(this).setTitle("开启新对话")
                .setMessage("当前对话会保留在「历史」里，可随时恢复。确认开启新对话？")
                .setPositiveButton("新对话", (d, w) -> {
                    selectTab(0);
                    if (ensureReady()) SessionManager.get(this).newSession();
                }).setNegativeButton("取消", null).show();
    }

    private void showQuickSlashMenu() {
        String[] items = {"压缩上下文 (/compact)", "上下文用量 (/context)", "用量统计 (/usage)", "模型管理 (/model)", "计划模式 (/plan)", "代码审查 (/code-review)", "MCP 状态 (/mcp)"};
        String[] raw = {"/compact", "/context", "/usage", "/model", "/plan", "/code-review", "/mcp"};
        new AlertDialog.Builder(this).setTitle("常用斜杠命令").setItems(items, (d, which) -> {
            PtySessionClient c = SessionManager.get(this).client;
            if (c != null) { c.sendText(raw[which]); if (termView != null) termView.snapToBottom(); }
        }).show();
    }

    private void toggleFloating() {
        if (!Settings.canDrawOverlays(this) && rootOk) {
            new Thread(() -> RootBridge.su("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow", 10)).start();
        }
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                Toast.makeText(this, "请授予悬浮窗权限后再点按钮", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "请手动允许悬浮窗权限", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        try {
            startService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "悬浮窗已开启，可切到任意 App 查看进度/插话", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "启动悬浮窗失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== Root / Environment ====================
    private void checkEnvAndConnect() {
        tvConnBadge.setText("正在检测 Root 与环境…");
        new Thread(() -> {
            boolean rOk = RootBridge.hasRoot();
            boolean eOk = rOk && RootBridge.isInitialized();
            handler.post(() -> {
                rootOk = rOk; envOk = eOk;
                if (!rOk) {
                    tvConnBadge.setText("● 未授予 Root · 点击前往 KernelSU 开启授权");
                    tvConnBadge.setTextColor(0xFFEB4335);
                    tvConnBadge.setOnClickListener(v -> openKsu());
                    showPrompt("需要 KernelSU Root 权限",
                            "KernelSU 无弹窗：请在超级用户列表找到「手机 Claude Agent」打开开关。\n打开后请从后台彻底划掉本 App 再重新打开。",
                            "前往 KernelSU", this::openKsu);
                } else if (!eOk) {
                    tvConnBadge.setText("● Root 已就绪 · 点击初始化离线运行环境");
                    tvConnBadge.setTextColor(t.accent);
                    tvConnBadge.setOnClickListener(v -> doInit());
                    showPrompt("初始化运行环境",
                            "首次使用需离线解压内置 Linux 与 Claude 引擎（约 15–30 秒，无需联网）。",
                            "立即初始化", this::doInit);
                } else {
                    tvConnBadge.setText("● Root 已授权 · 终端就绪");
                    tvConnBadge.setTextColor(t.accent);
                    tvConnBadge.setOnClickListener(null);
                    hidePrompt();
                    SessionManager.get(this).connect("default");
                }
            });
        }).start();
    }

    private boolean ensureReady() {
        if (!rootOk || !envOk) {
            checkEnvAndConnect();
            Toast.makeText(this, rootOk ? "正在准备环境…" : "请先授予 Root 权限", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void doInit() {
        if (initializing) return;
        initializing = true;
        showPrompt("正在初始化环境…", "准备中…", null, null);
        new Thread(() -> {
            try {
                RootBridge.ensureOfflineEnvironment(this, msg -> handler.post(() -> showPrompt("正在初始化环境…", msg, null, null)));
                handler.post(() -> { initializing = false; checkEnvAndConnect(); });
            } catch (Exception e) {
                handler.post(() -> { initializing = false; showPrompt("初始化失败", e.getMessage(), "重试", this::doInit); });
            }
        }).start();
    }

    private void showPrompt(String title, String desc, String btnText, Runnable onBtn) {
        if (termPage == null) return;
        hidePrompt();
        LinearLayout box = Ui.vbox(this);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xE60A0C12);
        box.setPadding(t.dp(this, 32), t.dp(this, 30), t.dp(this, 32), t.dp(this, 30));
        TextView tt = t.label(this, title, 21, Color.WHITE, true);
        tt.setGravity(Gravity.CENTER);
        box.addView(tt);
        TextView dd = t.label(this, desc, 14, 0xFFB8BECE, false);
        dd.setGravity(Gravity.CENTER);
        dd.setPadding(0, t.dp(this, 12), 0, t.dp(this, 22));
        box.addView(dd);
        if (btnText != null) {
            TextView b = t.label(this, btnText, 15, Color.WHITE, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(t.pillBg(this, t.accent));
            b.setPadding(t.dp(this, 28), t.dp(this, 12), t.dp(this, 28), t.dp(this, 12));
            b.setOnClickListener(v -> onBtn.run());
            box.addView(b);
        }
        ((FrameLayout) termPage).addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        promptOverlay = box;
    }

    private void hidePrompt() {
        if (promptOverlay != null && promptOverlay.getParent() != null)
            ((ViewGroup) promptOverlay.getParent()).removeView(promptOverlay);
        promptOverlay = null;
    }

    private void openKsu() {
        Intent i = getPackageManager().getLaunchIntentForPackage("me.weishu.kernelsu");
        if (i == null) i = getPackageManager().getLaunchIntentForPackage("com.rifsxd.ksunext");
        if (i == null) i = getPackageManager().getLaunchIntentForPackage("com.topjohnwu.magisk");
        if (i != null) startActivity(i);
        else Toast.makeText(this, "请手动打开 Root 管理器", Toast.LENGTH_SHORT).show();
    }

    // ==================== Session callbacks ====================
    @Override public void onTermUpdated(TerminalEmulator term) {
        if (termView != null && currentTab == 0) termView.invalidate();
    }
    @Override public void onConnectionChanged(boolean connected) {
        handler.post(() -> {
            if (tvConnBadge == null) return;
            if (connected) {
                tvConnBadge.setText("● 运行中 · 官方 Claude Code 终端");
                tvConnBadge.setTextColor(t.accent);
                tvConnBadge.setOnClickListener(null);
            } else if (envOk) {
                tvConnBadge.setText("○ 连接已断开 · 点此重新连接");
                tvConnBadge.setTextColor(t.text3);
                tvConnBadge.setOnClickListener(v -> checkEnvAndConnect());
            }
        });
    }
    @Override public void onHistoryReady(String json) { handler.post(() -> renderHistory(json)); }
    @Override public void onSessionMeta(String key, String resumeId) {}
    @Override public void onStatusHint(String text) {}

    @Override protected void onResume() {
        super.onResume();
        new Thread(() -> {
            boolean r = RootBridge.hasRoot();
            if (r != rootOk) handler.post(this::checkEnvAndConnect);
        }).start();
    }

    @Override protected void onDestroy() {
        SessionManager.get(this).removeListener(this);
        super.onDestroy();
    }
}
