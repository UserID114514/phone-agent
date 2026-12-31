package com.phoneagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Native-feeling Chinese command & settings panel (iOS inset grouped style vs Miuix big squircle card style). */
public class SettingsPanel {
    public interface Host {
        Activity activity();
        void onSkinChanged();
        void requestFocusInputAndSend(String text);
    }

    private final Host host;
    private final Theme t;

    public SettingsPanel(Host host) {
        this.host = host;
        this.t = Theme.get(host.activity());
    }

    private static class PageHolder {
        View root;
        void reload() {}
    }

    public void show() {
        Activity a = host.activity();
        final PageHolder page = new PageHolder();

        LinearLayout root = Ui.vbox(a);
        root.setBackgroundColor(t.bg);

        // Header bar
        LinearLayout hdr = Ui.hbox(a);
        hdr.setPadding(t.dp(a, 20), t.dp(a, 18), t.dp(a, 16), t.dp(a, 10));
        TextView title = t.label(a, "设置与控制台", t.style.equals(Theme.MIUIX) ? 26 : 24, t.text1, true);
        hdr.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Always-visible dark/light toggle pill in header (easy to find!)
        TextView darkBtn = buildSmallCapsule(a, t.dark ? "☀ 浅色" : "🌙 深色");
        hdr.addView(darkBtn);
        root.addView(hdr);

        final ScrollView sv = new ScrollView(a);
        sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        final LinearLayout body = Ui.vbox(a);
        body.setPadding(t.dp(a, t.style.equals(Theme.MIUIX) ? 16 : 18), t.dp(a, 6), t.dp(a, t.style.equals(Theme.MIUIX) ? 16 : 18), t.dp(a, 40));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = Ui.hbox(a);
        footer.setPadding(t.dp(a, 20), t.dp(a, 8), t.dp(a, 20), t.dp(a, 16));
        TextView closeBtn = t.button(a, "完成", true);
        closeBtn.setPadding(t.dp(a, 24), t.dp(a, 12), t.dp(a, 24), t.dp(a, 12));
        footer.addView(closeBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(footer);

        final AlertDialog dlg = new AlertDialog.Builder(a).setView(root).create();
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        page.root = root;

        Runnable populate = new Runnable() {
            @Override public void run() {
                body.removeAllViews();

                // 1. 外观风格（iOS 风 / Miuix 风 + 深色模式）
                body.addView(sectionLabel(a, "外观"));
                LinearLayout skinCard = groupCard(a);
                LinearLayout segRow = Ui.vbox(a);
                segRow.setPadding(t.dp(a, 14), t.dp(a, 14), t.dp(a, 14), t.dp(a, 4));
                segRow.addView(t.label(a, "界面设计体系", 14, t.text2, false));
                LinearLayout seg = segmentedControl(a, new String[]{"iOS 原生风", "Miuix 澎湃风"}, t.style.equals(Theme.MIUIX) ? 1 : 0);
                LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                segLp.setMargins(0, t.dp(a, 10), 0, 0);
                segRow.addView(seg, segLp);
                seg.setTag(new int[]{0});
                skinCard.addView(segRow);
                // Tag buttons inside segmented control via helper map
                setupSegmentClicks(seg, new Runnable[]{ () -> {
                    Theme.setStyle(a, Theme.IOS, t.dark); host.onSkinChanged(); dlg.dismiss(); show();
                }, () -> {
                    Theme.setStyle(a, Theme.MIUIX, t.dark); host.onSkinChanged(); dlg.dismiss(); show();
                }});

                addDivider(a, skinCard);
                final boolean curDark = t.dark;
                View darkRow = t.switchRow(a, "深色模式", "立即应用到全部界面与悬浮窗", curDark, () -> {
                    Theme.setStyle(a, t.style, !t.dark);
                    host.onSkinChanged(); dlg.dismiss(); show();
                });
                skinCard.addView(darkRow);

                // 2. 快捷命令（中文斜杠命令）
                body.addView(sectionLabel(a, "Claude 命令（中文一键执行）"));
                LinearLayout cmdCard = groupCard(a);
                addCmdRow(a, cmdCard, "/compact", "压缩上下文", "总结旧对话释放 Token", "compact", true);
                addCmdRow(a, cmdCard, "/context", "上下文用量", "查看当前 Token 占用明细", "context", false);
                addCmdRow(a, cmdCard, "/usage", "消耗与统计", "查看用量与费用统计", "usage", false);
                addCmdRow(a, cmdCard, "/model", "切换模型", "查看模型或临时指定模型", "model", false, true);
                addCmdRow(a, cmdCard, "/code-review", "代码审查", "审查当前代码变更的质量问题", "code-review", false);
                addCmdRow(a, cmdCard, "/security-review", "安全扫描", "扫描代码中的安全漏洞", "security-review", false);
                addCmdRow(a, cmdCard, "/init", "生成项目说明", "分析目录结构生成 CLAUDE.md", "init", false);
                addCmdRow(a, cmdCard, "/agents", "子智能体", "查看可用子智能体配置", "agents", false);
                addCmdRow(a, cmdCard, "/mcp", "MCP 服务", "查看 MCP 工具服务连接状态", "mcp", false);
                addCmdRow(a, cmdCard, "/plan", "计划模式", "切换到先出计划不动手的模式", "plan", false);

                // 3. 键盘与输入辅助
                body.addView(sectionLabel(a, "终端快捷键与操作"));
                LinearLayout keyCard = groupCard(a);
                addKeyCmdRow(a, keyCard, "新开会话", "清空终端开启新的 Claude 对话", "new");
                addKeyCmdRow(a, keyCard, "退出当前提示", "发送 Esc 打断正在生成的回复", "ESC");
                addKeyCmdRow(a, keyCard, "切换权限/模式", "发送 Shift+Tab 循环切换 Claude 权限模式", "SHIFT_TAB");
                addMemoryRow(a, keyCard);

                // 4. 版本管理
                body.addView(sectionLabel(a, "Claude 版本管理"));
                LinearLayout verCard = groupCard(a);
                LinearLayout verInner = Ui.vbox(a);
                verInner.setPadding(t.dp(a, 16), t.dp(a, 14), t.dp(a, 16), t.dp(a, 14));
                final TextView tvVerCur = t.label(a, "正在查询本机 Claude 版本…", 13, t.text2, false);
                verInner.addView(tvVerCur);
                final EditText etVer = t.input(a, "输入 stable / latest / 具体版本号");
                etVer.setText("stable");
                LinearLayout.LayoutParams evLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                evLp.setMargins(0, t.dp(a, 10), 0, 0);
                verInner.addView(etVer, evLp);
                LinearLayout vRow = Ui.hbox(a);
                TextView bUp = t.button(a, "在线更新并校验", true);
                TextView bRb = t.button(a, "回滚上一版本", false);
                vRow.addView(bUp, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
                LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                rbLp.setMargins(t.dp(a, 10), 0, 0, 0);
                vRow.addView(bRb, rbLp);
                LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                vrLp.setMargins(0, t.dp(a, 10), 0, 0);
                verInner.addView(vRow, vrLp);
                verCard.addView(verInner);
                new Thread(() -> {
                    final String v = VersionManager.getLocalVersion();
                    a.runOnUiThread(() -> tvVerCur.setText("当前本机版本：" + v));
                }).start();

                bUp.setOnClickListener(v -> {
                    String target = etVer.getText().toString().trim().isEmpty() ? "stable" : etVer.getText().toString().trim();
                    bUp.setEnabled(false);
                    new Thread(() -> {
                        try {
                            VersionManager.updateClaude(target, m -> a.runOnUiThread(() -> { tvVerCur.setText(m); tvVerCur.setTextColor(t.accent); }));
                        } catch (Exception ex) {
                            a.runOnUiThread(() -> { tvVerCur.setText("更新失败（原版本未受影响）：" + ex.getMessage()); tvVerCur.setTextColor(0xFFEB4335); });
                        } finally {
                            a.runOnUiThread(() -> bUp.setEnabled(true));
                        }
                    }).start();
                });
                bRb.setOnClickListener(v -> {
                    new Thread(() -> {
                        try {
                            VersionManager.rollbackClaude(m -> a.runOnUiThread(() -> tvVerCur.setText("已回滚：" + m)));
                        } catch (Exception ex) {
                            a.runOnUiThread(() -> tvVerCur.setText("回滚失败：" + ex.getMessage()));
                        }
                    }).start();
                });

                // 5. API 接口配置（自动拉取模型）
                body.addView(sectionLabel(a, "模型接口与密钥"));
                LinearLayout apiCard = groupCard(a);
                apiRowEntry(a, apiCard, "配置接口与自动拉取模型", "自动从 BASE_URL 拉取模型列表", () -> {
                    dlg.dismiss(); showApiDialog();
                });
            }
        };

        darkBtn.setOnClickListener(v -> {
            Theme.setStyle(a, t.style, !t.dark);
            host.onSkinChanged();
            dlg.dismiss();
            show();
        });

        populate.run();
        dlg.show();
        // Make dialog width match screen nicely
        if (dlg.getWindow() != null) {
            int w = a.getResources().getDisplayMetrics().widthPixels - t.dp(a, 32);
            dlg.getWindow().setLayout(w, android.view.WindowManager.LayoutParams.MATCH_PARENT);
        }
    }

    private void setupSegmentClicks(LinearLayout seg, final Runnable[] actions) {
        for (int i = 0; i < seg.getChildCount() && i < actions.length; i++) {
            final int idx = i;
            seg.getChildAt(i).setOnClickListener(v -> actions[idx].run());
        }
    }

    private LinearLayout segmentedControl(Activity a, String[] labels, int selectedIdx) {
        LinearLayout seg = Ui.hbox(a);
        seg.setBackground(t.round(a, t.cardSoft, t.style.equals(Theme.MIUIX) ? 16 : 10));
        seg.setPadding(t.dp(a, 3), t.dp(a, 3), t.dp(a, 3), t.dp(a, 3));
        for (int i = 0; i < labels.length; i++) {
            TextView tv = t.label(a, labels[i], 13, i == selectedIdx ? t.text1 : t.text3, i == selectedIdx);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, t.dp(a, 8), 0, t.dp(a, 8));
            if (i == selectedIdx) {
                tv.setBackground(t.round(a, t.style.equals(Theme.MIUIX) ? t.card : t.card, t.style.equals(Theme.MIUIX) ? 13 : 8));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMargins(t.dp(a, 3), 0, 0, 0);
            seg.addView(tv, lp);
        }
        return seg;
    }

    private TextView buildSmallCapsule(Activity a, String text) {
        TextView tv = t.label(a, text, 13, t.accent, true);
        tv.setPadding(t.dp(a, 12), t.dp(a, 7), t.dp(a, 12), t.dp(a, 7));
        tv.setBackground(t.pillBg(a, t.accentSoft));
        return tv;
    }

    private TextView sectionLabel(Activity a, String s) {
        TextView tv = t.label(a, s, 12.5f, t.text3, t.style.equals(Theme.MIUIX));
        tv.setPadding(t.dp(a, 12), t.dp(a, 18), t.dp(a, 12), t.dp(a, 8));
        return tv;
    }

    private LinearLayout groupCard(Activity a) {
        LinearLayout c = Ui.vbox(a);
        c.setBackground(t.cardBg(a));
        return c;
    }

    private void addDivider(Activity a, LinearLayout card) {
        View v = new View(a);
        v.setBackgroundColor(t.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(a, 1));
        lp.setMargins(t.dp(a, t.style.equals(Theme.IOS) ? 52 : 16), 0, 0, 0);
        card.addView(v, lp);
    }

    /** iOS style row with colored rounded-square icon on left + title + subtitle + right chevron/action */
    private void addIconRow(Activity a, LinearLayout card, String iconText, int iconColor, String title, String sub, String rightLabel, Runnable onClick) {
        LinearLayout row = Ui.hbox(a);
        row.setPadding(t.dp(a, 14), t.dp(a, 12), t.dp(a, 14), t.dp(a, 12));

        boolean miuix = t.style.equals(Theme.MIUIX);
        if (!miuix) {
            // iOS rounded-square icon bubble
            TextView ic = t.label(a, iconText, 14, Color.WHITE, true);
            ic.setGravity(Gravity.CENTER);
            ic.setBackground(t.round(a, iconColor, 8));
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(t.dp(a, 30), t.dp(a, 30));
            icLp.setMargins(0, 0, t.dp(a, 12), 0);
            row.addView(ic, icLp);
        }

        LinearLayout col = Ui.vbox(a);
        col.addView(t.label(a, title, 15, t.text1, false));
        if (sub != null && !sub.isEmpty()) {
            TextView s = t.label(a, sub, 12, t.text3, false);
            s.setPadding(0, t.dp(a, 2), 0, 0);
            col.addView(s);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView right = t.label(a, rightLabel != null ? rightLabel : "›", 14, miuix ? t.accent : t.text3, miuix);
        right.setPadding(t.dp(a, 8), t.dp(a, 4), t.dp(a, 2), t.dp(a, 4));
        row.addView(right);

        card.addView(row);
        addDivider(a, card);
        row.setOnClickListener(v -> onClick.run());
    }

    private void addCmdRow(Activity a, LinearLayout card, String slash, String cn, String sub, final String cmd, boolean withArgs) {
        addCmdRow(a, card, slash, cn, sub, cmd, withArgs, false);
    }

    private void addCmdRow(Activity a, LinearLayout card, String slash, String cn, String sub, final String cmd, boolean withArgs, final boolean isModel) {
        int color = slashColor(cmd);
        addIconRow(a, card, shortIcon(cmd), color, cn, slash + " · " + sub, isModel ? "选模型 ›" : "执行 ›", () -> {
            if (isModel) {
                dlgShowingHolder = null;
                showModelSelectorOnly(cmd);
                return;
            }
            if (withArgs) {
                EditText in = t.input(a, "补充说明（可留空）");
                new AlertDialog.Builder(a).setTitle(cn).setView(in)
                        .setPositiveButton("执行", (d, w) -> runInTerminal(cmd + (in.getText().toString().trim().isEmpty() ? "" : " " + in.getText().toString().trim())))
                        .setNegativeButton("取消", null).show();
            } else {
                runInTerminal(slash.startsWith("/") ? slash : "/" + cmd);
            }
        });
    }

    private AlertDialog dlgShowingHolder;

    private int slashColor(String cmd) {
        switch (cmd) {
            case "compact": return 0xFF0A84FF;
            case "context": return 0xFF34C759;
            case "usage": return 0xFFFF9500;
            case "model": return 0xFFAF52DE;
            case "code-review": return 0xFF007AFF;
            case "security-review": return 0xFFFF3B30;
            case "init": return 0xFF30B0C7;
            case "agents": return 0xFF5856D6;
            case "mcp": return 0xFFFF2D55;
            default: return 0xFF007AFF;
        }
    }

    private String shortIcon(String cmd) {
        switch (cmd) {
            case "compact": return "压";
            case "context": return "量";
            case "usage": return "费";
            case "model": return "模";
            case "code-review": return "审";
            case "security-review": return "安";
            case "init": return "文";
            case "agents": return "智";
            case "mcp": return "M";
            case "plan": return "策";
            default: return "✓";
        }
    }

    private void showModelSelectorOnly(String fallbackCmd) {
        Activity a = host.activity();
        SharedPreferences p = SessionHubSafePrefs.get(a);
        String base = p.getString("api_base_url", "");
        String key = p.getString("api_key", "");
        if (base.isEmpty()) {
            Toast.makeText(a, "请先配置 BASE_URL 接口地址", Toast.LENGTH_SHORT).show();
            showApiDialog();
            return;
        }
        Toast.makeText(a, "正在拉取模型列表…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                final List<String> models = ModelsFetcher.fetchModels(base, key);
                a.runOnUiThread(() -> {
                    LinearLayout root = Ui.vbox(a);
                    root.setBackgroundColor(t.bg);
                    root.setPadding(t.dp(a, 16), t.dp(a, 14), t.dp(a, 16), t.dp(a, 14));
                    final EditText search = t.input(a, "搜索模型…");
                    root.addView(search);
                    final ScrollView sv = new ScrollView(a);
                    final LinearLayout list = Ui.vbox(a);
                    sv.addView(list);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(a, 420));
                    slp.setMargins(0, t.dp(a, 10), 0, 0);
                    root.addView(sv, slp);

                    final AlertDialog md = new AlertDialog.Builder(a).setView(root).create();
                    final Runnable render = new Runnable() {
                        @Override public void run() {
                            String q = search.getText().toString().toLowerCase().trim();
                            list.removeAllViews();
                            LinearLayout grp = groupCard(a);
                            int shown = 0;
                            for (final String m : models) {
                                if (!q.isEmpty() && !m.toLowerCase().contains(q)) continue;
                                if (++shown > 100) break;
                                addIconRow(a, grp, "模", t.accent, m, "", "切换", () -> {
                                    SessionHubSafePrefs.saveModel(a, m);
                                    runInTerminal("/model " + m);
                                    Toast.makeText(a, "已切换到模型 " + m, Toast.LENGTH_SHORT).show();
                                    md.dismiss();
                                });
                            }
                            list.addView(grp);
                        }
                    };
                    search.addTextChangedListener(new TextWatcher() {
                        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render.run(); }
                        @Override public void afterTextChanged(Editable s) {}
                    });
                    render.run();
                    md.show();
                    if (md.getWindow() != null) md.getWindow().setLayout(
                            a.getResources().getDisplayMetrics().widthPixels - t.dp(a, 40), LinearLayout.LayoutParams.WRAP_CONTENT);
                });
            } catch (Exception ex) {
                a.runOnUiThread(() -> Toast.makeText(a, "拉取失败：" + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void addKeyCmdRow(Activity a, LinearLayout card, String title, String sub, final String key) {
        addIconRow(a, card, "⌘", t.accent, title, sub, "执行", () -> {
            SessionManager sm = SessionManager.get(a);
            if (sm.client != null) {
                if ("new".equals(key)) sm.newSession();
                else sm.client.sendKey(key);
            }
            Toast.makeText(a, "已执行：" + title, Toast.LENGTH_SHORT).show();
        });
    }

    private void addMemoryRow(Activity a, LinearLayout card) {
        addIconRow(a, card, "忆", 0xFFAF52DE, "长期记忆编辑", "直接编辑 Claude 每次读取的 CLAUDE.md", "打开 ›", () -> {
            new Thread(() -> {
                RootBridge.Result r = RootBridge.chroot("cat /root/.claude/CLAUDE.md 2>/dev/null || true", 20);
                Activity act = host.activity();
                act.runOnUiThread(() -> {
                    EditText ed = new EditText(a);
                    ed.setText(r.out);
                    ed.setTextSize(13);
                    ed.setGravity(Gravity.TOP);
                    ed.setMinLines(12);
                    ed.setBackgroundColor(t.cardSoft);
                    ed.setTextColor(t.text1);
                    ed.setPadding(t.dp(a, 12), t.dp(a, 10), t.dp(a, 12), t.dp(a, 10));
                    ScrollView sv = new ScrollView(a);
                    sv.addView(ed);
                    new AlertDialog.Builder(act).setTitle("CLAUDE.md 记忆文件").setView(sv)
                            .setPositiveButton("保存", (d, w) -> {
                                String txt = ed.getText().toString();
                                new Thread(() -> {
                                    String b64 = android.util.Base64.encodeToString(txt.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                                    RootBridge.su("rm -f /data/local/tmp/.pa_mem.b64", 5);
                                    for (int i = 0; i < b64.length(); i += 12000) {
                                        RootBridge.su("printf '%s' '" + b64.substring(i, Math.min(b64.length(), i + 12000)) + "' >> /data/local/tmp/.pa_mem.b64", 10);
                                    }
                                    RootBridge.su("base64 -d /data/local/tmp/.pa_mem.b64 > /data/local/pa_root/root/.claude/CLAUDE.md && rm -f /data/local/tmp/.pa_mem.b64", 10);
                                }).start();
                                Toast.makeText(a, "记忆文件已保存", Toast.LENGTH_SHORT).show();
                            }).setNegativeButton("取消", null).show();
                });
            }).start();
        });
    }

    private void apiRowEntry(Activity a, LinearLayout card, String title, String sub, Runnable click) {
        addIconRow(a, card, "接", 0xFF30B0C7, title, sub, "配置 ›", click);
    }

    public void showApiDialog() {
        Activity a = host.activity();
        SharedPreferences p = SessionHubSafePrefs.get(a);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(t.dp(a, 20), t.dp(a, 8), t.dp(a, 20), t.dp(a, 12));
        box.setBackgroundColor(t.card);

        final EditText etBase = t.input(a, "BASE_URL（支持带不带 /v1）");
        etBase.setText(p.getString("api_base_url", ""));
        final EditText etKey = t.input(a, "API Key / Token");
        etKey.setText(p.getString("api_key", ""));
        final EditText etModel = t.input(a, "当前模型 ID");
        etModel.setText(p.getString("api_model", ""));
        final EditText etProxy = t.input(a, "代理（可选）");
        etProxy.setText(p.getString("proxy_url", ""));
        for (EditText e : new EditText[]{etBase, etKey, etModel, etProxy}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, t.dp(a, 8), 0, 0);
            box.addView(e, lp);
        }

        final TextView btnFetch = t.button(a, "自动从接口拉取模型列表", false);
        btnFetch.setBackground(t.round(a, t.accentSoft, t.buttonRadius));
        ((android.graphics.drawable.GradientDrawable) btnFetch.getBackground()).setColor(t.accentSoft);
        btnFetch.setTextColor(t.accent);
        final TextView st = t.label(a, "", 12, t.text3, false);
        st.setPadding(0, t.dp(a, 6), 0, 0);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, t.dp(a, 10), 0, 0);
        box.addView(btnFetch, flp);
        box.addView(st);

        final AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle("模型接口")
                .setView(box)
                .setPositiveButton("保存并应用", (d, w) -> {
                    saveApi(a, etBase.getText().toString().trim(), etKey.getText().toString().trim(),
                            etModel.getText().toString().trim(), etProxy.getText().toString().trim(), false);
                })
                .setNegativeButton("取消", null).create();

        btnFetch.setOnClickListener(v -> {
            btnFetch.setEnabled(false);
            st.setText("正在连接 BASE_URL 拉取模型…");
            st.setTextColor(t.accent);
            final String b = etBase.getText().toString().trim();
            final String k = etKey.getText().toString().trim();
            new Thread(() -> {
                try {
                    final List<String> models = ModelsFetcher.fetchModels(b, k);
                    a.runOnUiThread(() -> {
                        btnFetch.setEnabled(true);
                        st.setText("拉取成功，共 " + models.size() + " 个模型，点这里选择");
                        btnFetch.setOnClickListener(v2 -> showPickedList(a, models, etModel));
                        if (!models.isEmpty()) {
                            // Auto show selector right away too
                            showPickedList(a, models, etModel);
                        }
                    });
                } catch (Exception ex) {
                    a.runOnUiThread(() -> {
                        btnFetch.setEnabled(true);
                        st.setText("拉取失败：" + ex.getMessage());
                        st.setTextColor(0xFFEB4335);
                    });
                }
            }).start();
        });

        dlg.show();
    }

    private void showPickedList(Activity a, List<String> models, EditText target) {
        LinearLayout list = Ui.vbox(a);
        for (final String m : models) {
            TextView t1 = t.label(a, m, 14, t.text1, false);
            t1.setPadding(t.dp(a, 12), t.dp(a, 11), t.dp(a, 12), t.dp(a, 11));
            t1.setOnClickListener(v -> { target.setText(m); });
            list.addView(t1);
        }
        ScrollView sv = new ScrollView(a);
        sv.addView(list);
        new AlertDialog.Builder(a).setTitle("选择模型").setView(sv).setNegativeButton("确定", null).show();
    }

    private void saveApi(Activity a, String base, String key, String model, String proxy, boolean silent) {
        a.getSharedPreferences("pa_prefs", Context.MODE_PRIVATE).edit()
                .putString("api_base_url", base).putString("api_key", key)
                .putString("api_model", model).putString("proxy_url", proxy)
                .apply();
        new Thread(() -> {
            // Update chroot env & restart current TUI session so new BASE_URL/model takes effect cleanly
            StringBuilder env = new StringBuilder();
            env.append("ANTHROPIC_BASE_URL=").append(ModelsFetcher.normalizeBase(base)).append("\n");
            env.append("ANTHROPIC_AUTH_TOKEN=").append(key).append("\n");
            env.append("ANTHROPIC_API_KEY=\n");
            env.append("ANTHROPIC_MODEL=").append(model).append("\n");
            RootBridge.su("echo " + RootBridge.shellQuote(env.toString()) + " > /data/local/pa_root/etc/pa_env && chmod 600 /data/local/pa_root/etc/pa_env", 10);
        }).start();
        Toast.makeText(a, "接口配置已保存，新开会话后生效", Toast.LENGTH_SHORT).show();
    }

    private void runInTerminal(String text) {
        SessionManager sm = SessionManager.get(host.activity());
        if (sm.client == null || !sm.client.isRunning()) {
            sm.connect("default");
        }
        host.requestFocusInputAndSend(text);
    }

    /** Helper to avoid referencing removed SessionHub */
    private static class SessionHubSafePrefs {
        static SharedPreferences get(Context c) { return c.getSharedPreferences("pa_prefs", Context.MODE_PRIVATE); }
        static void saveModel(Context c, String m) { get(c).edit().putString("api_model", m).apply(); }
    }
}
