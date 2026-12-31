package com.phoneagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Minimalist PhoneAgent main UI (iOS / Miuix selectable skins, clean chat-first layout). */
public class MainActivity extends Activity implements SessionHub.UiListener {
    private Theme t;
    private TextView tvSubStatus, tvPillEnv, tvPillVer, btnActionMain, btnSend;
    private EditText etPrompt;
    private LinearLayout logBox, actionBox;
    private ScrollView logScroll;
    private boolean rootOk = false, envOk = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUI();
    }

    private void buildUI() {
        t = Theme.get(this);
        getWindow().setStatusBarColor(t.bg);
        getWindow().setNavigationBarColor(t.bg);
        // Light status bar icons for light theme
        int flags = t.dark ? 0 : 0x00002000; // SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        getWindow().getDecorView().setSystemUiVisibility(flags);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(t.bg);

        // ===== Large Title Header (iOS / Miuix style) =====
        LinearLayout topBar = Ui.vbox(this);
        topBar.setPadding(t.dp(this, 20), t.dp(this, 18), t.dp(this, 16), t.dp(this, 10));

        LinearLayout titleRow = Ui.hbox(this);
        TextView title = t.label(this, "PhoneAgent", 30, t.text1, true);
        if (Theme.MIUIX.equals(t.style)) title.setTextSize(26);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleRow.addView(title, tlp);

        // Compact floating-window toggle pill next to gear
        TextView btnFloat = t.pillButton(this, "悬浮窗", t.card, t.accent);
        btnFloat.setPadding(t.dp(this, 14), t.dp(this, 7), t.dp(this, 14), t.dp(this, 7));
        btnFloat.setOnClickListener(v -> openOverlay());
        titleRow.addView(btnFloat);

        TextView gear = t.pillButton(this, "控制台", t.card, t.accent);
        gear.setTextSize(13);
        gear.setPadding(t.dp(this, 14), t.dp(this, 7), t.dp(this, 14), t.dp(this, 7));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.setMargins(t.dp(this, 8), 0, 0, 0);
        gear.setOnClickListener(v -> showCommandPanel());
        titleRow.addView(gear, glp);

        TextView apiBtn = t.pillButton(this, "接口", t.card, t.text2);
        apiBtn.setTextSize(13);
        apiBtn.setPadding(t.dp(this, 12), t.dp(this, 7), t.dp(this, 12), t.dp(this, 7));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(t.dp(this, 6), 0, 0, 0);
        apiBtn.setOnClickListener(v -> showApiDialog());
        titleRow.addView(apiBtn, alp);
        topBar.addView(titleRow);

        // Live status subtitle line (clean one-liner with colored dot)
        tvSubStatus = t.label(this, "检测环境…", 13, t.text3, false);
        tvSubStatus.setPadding(0, t.dp(this, 4), 0, 0);
        topBar.addView(tvSubStatus);
        root.addView(topBar);

        // ===== Context pills (compact, single row) =====
        LinearLayout pillRow = Ui.hbox(this);
        pillRow.setPadding(t.dp(this, 20), 0, t.dp(this, 20), t.dp(this, 10));
        tvPillEnv = t.label(this, "", 11, t.text3, false);
        tvPillEnv.setBackground(t.pillBg(this, t.card));
        tvPillEnv.setPadding(t.dp(this, 10), t.dp(this, 5), t.dp(this, 10), t.dp(this, 5));
        tvPillVer = t.label(this, "", 11, t.text3, false);
        tvPillVer.setBackground(t.pillBg(this, t.card));
        tvPillVer.setPadding(t.dp(this, 10), t.dp(this, 5), t.dp(this, 10), t.dp(this, 5));
        pillRow.addView(tvPillEnv);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(t.dp(this, 8), 0, 0, 0);
        pillRow.addView(tvPillVer, vlp);
        root.addView(pillRow);

        // ===== Action area (only shows primary needed step — stays invisible when all good) =====
        actionBox = Ui.vbox(this);
        actionBox.setPadding(t.dp(this, 20), 0, t.dp(this, 20), t.dp(this, 6));
        root.addView(actionBox);

        // ===== Clean conversation stream (fills space) =====
        logScroll = new ScrollView(this);
        logBox = Ui.vbox(this);
        logBox.setPadding(t.dp(this, 20), t.dp(this, 4), t.dp(this, 20), t.dp(this, 10));
        logScroll.addView(logBox);
        root.addView(logScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // ===== Bottom capsule input bar (iOS Messages style blue circle ↑) =====
        LinearLayout inputBar = Ui.hbox(this);
        GradientDrawable barBg = t.round(this, t.card, 999);
        inputBar.setBackground(barBg);
        inputBar.setPadding(t.dp(this, 6), t.dp(this, 5), t.dp(this, 5), t.dp(this, 5));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        barLp.setMargins(t.dp(this, 16), t.dp(this, 6), t.dp(this, 16), t.dp(this, 10));
        root.addView(inputBar, barLp);

        etPrompt = new EditText(this);
        etPrompt.setHint("发消息，忙时直接插话…");
        etPrompt.setHintTextColor(t.text3);
        etPrompt.setTextColor(t.text1);
        etPrompt.setTextSize(15);
        etPrompt.setSingleLine(true);
        etPrompt.setBackgroundColor(Color.TRANSPARENT);
        etPrompt.setPadding(t.dp(this, 14), t.dp(this, 8), t.dp(this, 8), t.dp(this, 8));
        etPrompt.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        etPrompt.setOnEditorActionListener((v, id, ev) -> {
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { submit(); return true; }
            return false;
        });
        inputBar.addView(etPrompt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnSend = t.label(this, "↑", 20, Color.WHITE, true);
        btnSend.setGravity(Gravity.CENTER);
        btnSend.setBackground(t.pillBg(this, t.accent));
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(t.dp(this, 38), t.dp(this, 38));
        btnSend.setOnClickListener(v -> submit());
        inputBar.addView(btnSend, bsLp);

        setContentView(root);
        rebuildActionArea();
        rebuildLog();
    }

    private void rebuildActionArea() {
        actionBox.removeAllViews();
        btnActionMain = null;
        if (!rootOk) {
            TextView b = t.pillButton(this, isKsu() ? "在 KernelSU 中开启 Root 授权 ›" : "打开 Root 管理器授权 ›", t.accent, Color.WHITE);
            b.setTextSize(14);
            b.setPadding(t.dp(this, 18), t.dp(this, 13), t.dp(this, 18), t.dp(this, 13));
            b.setOnClickListener(v -> openRootManager());
            actionBox.addView(b);
            TextView guide = t.label(this, isKsu()
                    ? "KernelSU 无弹窗：点击上方按钮跳转后在列表打开本应用开关，返回自动识别。"
                    : "授予 Root 权限后返回，将自动继续。", 12, t.text3, false);
            guide.setPadding(t.dp(this, 4), t.dp(this, 8), 0, 0);
            actionBox.addView(guide);
        } else if (!envOk) {
            btnActionMain = t.pillButton(this, "初始化运行环境（离线自动完成）", t.accent, Color.WHITE);
            btnActionMain.setTextSize(14);
            btnActionMain.setPadding(t.dp(this, 18), t.dp(this, 13), t.dp(this, 18), t.dp(this, 13));
            btnActionMain.setOnClickListener(v -> startInit());
            actionBox.addView(btnActionMain);
        }
    }

    private void startInit() {
        if (btnActionMain != null) { btnActionMain.setEnabled(false); btnActionMain.setText("正在初始化环境…"); }
        new Thread(() -> {
            try {
                EnvironmentManager.deployAssets(this, msg -> runOnUiThread(() -> tvSubStatus.setText(msg)));
                refreshEnv();
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvSubStatus.setText("初始化失败：" + e.getMessage());
                    Toast.makeText(this, "初始化失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    rebuildActionArea();
                });
            }
        }).start();
    }

    private void submit() {
        String text = etPrompt.getText() != null ? etPrompt.getText().toString().trim() : "";
        if (text.isEmpty()) return;
        etPrompt.setText("");
        if (!rootOk) {
            Toast.makeText(this, "请先授予 Root 权限", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!envOk) {
            Toast.makeText(this, "请先初始化运行环境", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            RootBridge.ensureRootd(this);
            runOnUiThread(() -> {
                SessionHub.sendOrInterrupt(this, text);
                showOverlayQuietly();
            });
        }).start();
    }

    private void openOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            if (rootOk) RootBridge.su("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow", 8);
        }
        if (Settings.canDrawOverlays(this)) {
            showOverlayQuietly();
            Toast.makeText(this, "悬浮窗已开启（收起态只显示当前一步，点它展开插话）", Toast.LENGTH_SHORT).show();
        } else {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                Toast.makeText(this, "请授予悬浮窗权限", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showOverlayQuietly() {
        try { startService(new Intent(this, OverlayService.class)); } catch (Exception ignored) {}
    }

    // ================= Settings Sheet (skin switcher, API, version) =================
    private void showCommandPanel() {
        new CommandPanel(new CommandPanel.Host() {
            @Override public android.app.Activity activity() { return MainActivity.this; }
            @Override public void onConfigChanged(String b, String k, String m, String p) {}
        }).show();
    }

    private void showApiDialog() {
        LinearLayout box = Ui.vbox(this);
        box.setBackgroundColor(t.card);
        box.setPadding(t.dp(this, 20), t.dp(this, 14), t.dp(this, 20), t.dp(this, 10));

        final EditText etBase = t.input(this, "BASE_URL (例如 https://api.example.com)");
        etBase.setText(SessionHub.prefs(this).getString("api_base_url", ""));
        final EditText etKey = t.input(this, "API Key / Token");
        etKey.setText(SessionHub.prefs(this).getString("api_key", ""));
        final EditText etModel = t.input(this, "模型名称 (或点击下方自动拉取)");
        etModel.setText(SessionHub.prefs(this).getString("api_model", ""));
        final EditText etProxy = t.input(this, "代理 (可选，如 http://127.0.0.1:7890)");
        etProxy.setText(SessionHub.prefs(this).getString("proxy_url", ""));
        for (EditText e : new EditText[]{etBase, etKey, etModel, etProxy}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, t.dp(this, 8), 0, 0);
            box.addView(e, lp);
        }

        final TextView btnPull = t.pillButton(this, "从 BASE_URL 自动拉取可用模型", t.cardSoft, t.accent);
        final TextView statusTxt = t.label(this, "", 11.5f, t.text3, false);
        statusTxt.setPadding(0, t.dp(this, 8), 0, 0);
        LinearLayout.LayoutParams pullLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pullLp.setMargins(0, t.dp(this, 12), 0, 0);
        box.addView(btnPull, pullLp);
        box.addView(statusTxt);

        final AlertDialog[] dlgRef = new AlertDialog[1];
        btnPull.setOnClickListener(v -> {
            String b = etBase.getText().toString().trim();
            String k = etKey.getText().toString().trim();
            if (b.isEmpty()) { statusTxt.setText("请先填写 BASE_URL"); return; }
            btnPull.setEnabled(false);
            statusTxt.setText("正在拉取模型列表…");
            statusTxt.setTextColor(t.accent);
            new Thread(() -> {
                try {
                    List<String> models = ModelsFetcher.fetchModels(b, k);
                    runOnUiThread(() -> {
                        btnPull.setEnabled(true);
                        statusTxt.setText("拉取成功，共 " + models.size() + " 个模型，点击即可选择");
                        // Show picker dialog
                        ScrollView msv = new ScrollView(this);
                        LinearLayout mlist = Ui.vbox(this);
                        msv.addView(mlist);
                        AlertDialog md = new AlertDialog.Builder(this).setTitle("选择模型").setView(msv).setNegativeButton("返回", null).create();
                        for (String m : models) {
                            TextView item = t.label(this, m, 14, t.text1, false);
                            item.setPadding(t.dp(this, 14), t.dp(this, 12), t.dp(this, 14), t.dp(this, 12));
                            item.setOnClickListener(iv -> {
                                etModel.setText(m);
                                md.dismiss();
                            });
                            mlist.addView(item);
                        }
                        md.show();
                    });
                } catch (Exception ex) {
                    runOnUiThread(() -> {
                        btnPull.setEnabled(true);
                        statusTxt.setText("拉取失败：" + ex.getMessage());
                        statusTxt.setTextColor(0xFFE53935);
                    });
                }
            }).start();
        });

        dlgRef[0] = new AlertDialog.Builder(this)
                .setTitle("模型接口设置")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    SessionHub.prefs(this).edit()
                            .putString("active_profile", "自定义 API 中转")
                            .putString("api_base_url", etBase.getText().toString().trim())
                            .putString("api_key", etKey.getText().toString().trim())
                            .putString("api_model", etModel.getText().toString().trim())
                            .putString("proxy_url", etProxy.getText().toString().trim())
                            .apply();
                    Toast.makeText(this, "接口已保存（下次启动会话生效）", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .create();
        dlgRef[0].show();
    }

    private void showSettingsSheet() {
        ScrollView sv = new ScrollView(this);
        Theme st = Theme.get(this);
        LinearLayout box = Ui.vbox(this);
        box.setBackgroundColor(st.bg);
        box.setPadding(st.dp(this, 20), st.dp(this, 16), st.dp(this, 20), st.dp(this, 20));
        sv.addView(box);

        // --- 外观分组 ---
        box.addView(st.label(this, "外观风格", 13, st.text3, false));
        LinearLayout seg = Ui.hbox(this);
        seg.setBackground(st.round(this, st.cardSoft, 12));
        seg.setPadding(st.dp(this, 3), st.dp(this, 3), st.dp(this, 3), st.dp(this, 3));
        TextView segIos = st.label(this, "iOS 风", 13, st.style.equals(Theme.IOS) ? st.text1 : st.text3, true);
        TextView segMiuix = st.label(this, "Miuix 风", 13, st.style.equals(Theme.MIUIX) ? st.text1 : st.text3, true);
        segIos.setGravity(Gravity.CENTER);
        segMiuix.setGravity(Gravity.CENTER);
        segIos.setPadding(0, st.dp(this, 8), 0, st.dp(this, 8));
        segMiuix.setPadding(0, st.dp(this, 8), 0, st.dp(this, 8));
        LinearLayout.LayoutParams slp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp2.setMargins(st.dp(this, 2), 0, 0, 0);
        if (st.style.equals(Theme.IOS)) segIos.setBackground(st.round(this, st.card, 10));
        else segMiuix.setBackground(st.round(this, st.card, 10));
        seg.addView(segIos, slp1);
        seg.addView(segMiuix, slp2);
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.setMargins(0, st.dp(this, 8), 0, 0);
        box.addView(seg, segLp);

        TextView toggleDark = st.pillButton(this, st.dark ? "当前：深色模式（点击切浅色）" : "当前：浅色模式（点击切深色）", st.card, st.text1);
        LinearLayout.LayoutParams dmLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dmLp.setMargins(0, st.dp(this, 10), 0, 0);
        box.addView(toggleDark, dmLp);

        // --- 模型接入分组 (inset grouped list like iOS Settings / Miuix) ---
        LinearLayout apiCard = Ui.vbox(this);
        apiCard.setBackground(st.cardBg(this));
        apiCard.setPadding(st.dp(this, 16), st.dp(this, 14), st.dp(this, 16), st.dp(this, 14));
        LinearLayout.LayoutParams apiLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        apiLp.setMargins(0, st.dp(this, 20), 0, 0);
        box.addView(apiCard, apiLp);

        apiCard.addView(st.label(this, "模型接入 (留空则走官方默认)", 14, st.text1, true));
        EditText etBase = st.input(this, "BASE_URL（中转站地址）");
        etBase.setText(SessionHub.prefs(this).getString("api_base_url", ""));
        EditText etKey = st.input(this, "API Key / Token");
        etKey.setText(SessionHub.prefs(this).getString("api_key", ""));
        EditText etModel = st.input(this, "模型名（如 claude-sonnet-5-6）");
        etModel.setText(SessionHub.prefs(this).getString("api_model", ""));
        EditText etProxy = st.input(this, "代理（选填，如 http://127.0.0.1:7890）");
        etProxy.setText(SessionHub.prefs(this).getString("proxy_url", ""));
        for (EditText e : new EditText[]{etBase, etKey, etModel, etProxy}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, st.dp(this, 8), 0, 0);
            apiCard.addView(e, lp);
        }

        // --- 版本更新分组 ---
        LinearLayout verCard = Ui.vbox(this);
        verCard.setBackground(st.cardBg(this));
        verCard.setPadding(st.dp(this, 16), st.dp(this, 14), st.dp(this, 16), st.dp(this, 14));
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        verLp.setMargins(0, st.dp(this, 14), 0, 0);
        box.addView(verCard, verLp);
        verCard.addView(st.label(this, "Claude 版本更新与回滚", 14, st.text1, true));
        EditText etVer = st.input(this, "stable / latest / 版本号 (如 2.1.352)");
        etVer.setText("stable");
        LinearLayout.LayoutParams evLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        evLp.setMargins(0, st.dp(this, 10), 0, 0);
        verCard.addView(etVer, evLp);

        LinearLayout vRow = Ui.hbox(this);
        TextView bUp = st.pillButton(this, "检查更新", st.accent, Color.WHITE);
        TextView bRb = st.pillButton(this, "回滚上一版", st.cardSoft, st.text1);
        vRow.addView(bUp);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rbLp.setMargins(st.dp(this, 10), 0, 0, 0);
        vRow.addView(bRb, rbLp);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vrLp.setMargins(0, st.dp(this, 10), 0, 0);
        verCard.addView(vRow, vrLp);
        TextView verMsg = st.label(this, "", 12, st.text3, false);
        verCard.addView(verMsg);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setView(sv)
                .setPositiveButton("保存", (d, w) -> {
                    String base = etBase.getText().toString().trim();
                    SessionHub.prefs(this).edit()
                            .putString("active_profile", base.isEmpty() ? "官方订阅/登录" : "自定义 API 中转")
                            .putString("api_base_url", base)
                            .putString("api_key", etKey.getText().toString().trim())
                            .putString("api_model", etModel.getText().toString().trim())
                            .putString("proxy_url", etProxy.getText().toString().trim())
                            .apply();
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .create();

        segIos.setOnClickListener(v -> {
            Theme.setStyle(this, Theme.IOS, st.dark);
            dlg.dismiss();
            buildUI();
        });
        segMiuix.setOnClickListener(v -> {
            Theme.setStyle(this, Theme.MIUIX, st.dark);
            dlg.dismiss();
            buildUI();
        });
        toggleDark.setOnClickListener(v -> {
            Theme.setStyle(this, st.style, !st.dark);
            dlg.dismiss();
            buildUI();
        });

        bUp.setOnClickListener(v -> {
            String target = etVer.getText().toString().trim().isEmpty() ? "stable" : etVer.getText().toString().trim();
            bUp.setEnabled(false);
            new Thread(() -> {
                try {
                    VersionManager.updateClaude(target, m -> runOnUiThread(() -> { verMsg.setText(m); verMsg.setTextColor(st.accent); }));
                    refreshEnv();
                } catch (Exception ex) {
                    runOnUiThread(() -> { verMsg.setText("失败: " + ex.getMessage()); verMsg.setTextColor(0xFFE53935); });
                } finally {
                    runOnUiThread(() -> bUp.setEnabled(true));
                }
            }).start();
        });
        bRb.setOnClickListener(v -> {
            new Thread(() -> {
                try {
                    VersionManager.rollbackClaude(m -> runOnUiThread(() -> verMsg.setText(m)));
                    refreshEnv();
                } catch (Exception ex) {
                    runOnUiThread(() -> verMsg.setText("回滚失败: " + ex.getMessage()));
                }
            }).start();
        });

        dlg.show();
    }

    private boolean isKsu() {
        try { getPackageManager().getPackageInfo("me.weishu.kernelsu", 0); return true; }
        catch (Exception ignored) { return false; }
    }

    private void openRootManager() {
        Intent i = getPackageManager().getLaunchIntentForPackage("me.weishu.kernelsu");
        if (i == null) i = getPackageManager().getLaunchIntentForPackage("com.rifsxd.ksunext");
        if (i == null) i = getPackageManager().getLaunchIntentForPackage("com.topjohnwu.magisk");
        if (i != null) startActivity(i);
        else Toast.makeText(this, "请手动打开 Root 管理器授予权限", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshEnv();
    }

    private void refreshEnv() {
        new Thread(() -> {
            boolean rOk = RootBridge.hasRoot();
            boolean eOk = rOk && EnvironmentManager.isInitialized();
            String ver = rOk ? VersionManager.getLocalVersion() : "—";
            runOnUiThread(() -> {
                boolean changed = rOk != rootOk || eOk != envOk;
                rootOk = rOk;
                envOk = eOk;
                tvPillEnv.setText(envOk ? "环境已就绪" : (rootOk ? "待初始化" : "未授权 Root"));
                tvPillVer.setText(eOk ? "Claude " + ver.replace(" (Claude Code)", "") : "Claude —");
                if (!SessionHub.getStatusLabel().contains("运行")) {
                    tvSubStatus.setText(eOk ? "就绪 · 输入指令即可开始操控手机" : (rootOk ? "Root 已就绪，还差一步初始化" : "需要 Root 权限"));
                }
                if (changed) rebuildActionArea();
            });
        }).start();
    }

    private void rebuildLog() {
        logBox.removeAllViews();
        for (SessionHub.LogItem it : SessionHub.getHistorySnapshot()) {
            if (it.kind.equals("user")) {
                LinearLayout row = Ui.hbox(this);
                row.setGravity(Gravity.END);
                TextView tv = t.label(this, it.text, 15, Color.WHITE, false);
                tv.setBackground(t.round(this, t.accent, 18));
                tv.setPadding(t.dp(this, 14), t.dp(this, 9), t.dp(this, 14), t.dp(this, 9));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(t.dp(this, 50), t.dp(this, 5), 0, t.dp(this, 5));
                row.addView(tv, lp);
                logBox.addView(row);
            } else if (it.kind.equals("assistant")) {
                TextView tv = t.label(this, it.text, 15, t.text1, false);
                tv.setBackground(t.cardBg(this));
                tv.setPadding(t.dp(this, 14), t.dp(this, 11), t.dp(this, 14), t.dp(this, 11));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, t.dp(this, 5), t.dp(this, 30), t.dp(this, 5));
                logBox.addView(tv, lp);
            } else if (it.kind.equals("tool")) {
                TextView tv = t.label(this, "⚙ " + it.text, 12, t.text2, false);
                tv.setPadding(t.dp(this, 4), t.dp(this, 4), t.dp(this, 4), t.dp(this, 4));
                tv.setMaxLines(2);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, t.dp(this, 2), 0, t.dp(this, 2));
                logBox.addView(tv, lp);
            } else {
                TextView tv = t.label(this, it.text, 12, it.kind.equals("warn") ? 0xFFE53935 : t.text3, false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, t.dp(this, 4), 0, t.dp(this, 2));
                logBox.addView(tv, lp);
            }
        }
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        tvSubStatus.setText(SessionHub.getStatusLabel() + (SessionHub.getStatusDetail().isEmpty() ? "" : " · " + SessionHub.getStatusDetail()));
    }

    @Override public void onChanged() { runOnUiThread(this::rebuildLog); }
    @Override protected void onDestroy() { SessionHub.removeListener(this); super.onDestroy(); }
}
