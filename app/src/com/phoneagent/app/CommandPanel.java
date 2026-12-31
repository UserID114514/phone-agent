package com.phoneagent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Chinese visual replacement for all Claude Code "/" slash commands. */
public class CommandPanel {
    public interface Host {
        Activity activity();
        void onConfigChanged(String baseUrl, String apiKey, String model, String proxy);
    }

    private final Host host;
    private final Theme t;

    private static final String[] PERM_LABELS = {"标准确认", "自动改文件", "计划模式", "全自动"};
    private static final String[] PERM_MODES = {"default", "acceptEdits", "plan", "bypassPermissions"};

    public CommandPanel(Host host) {
        this.host = host;
        this.t = Theme.get(host.activity());
    }

    public void show() {
        Activity a = host.activity();
        ScrollView sv = new ScrollView(a);
        LinearLayout box = Ui.vbox(a);
        box.setBackgroundColor(t.bg);
        box.setPadding(t.dp(a, 16), t.dp(a, 14), t.dp(a, 16), t.dp(a, 24));
        sv.addView(box);

        // Header title
        TextView title = t.label(a, "控制台 · 功能配置", 20, t.text1, true);
        box.addView(title);
        TextView subtitle = t.label(a, "Claude Code 所有 / 斜杠命令的中文图形化版本，点一下即可执行", 12, t.text3, false);
        subtitle.setPadding(0, t.dp(a, 4), 0, t.dp(a, 12));
        box.addView(subtitle);

        // ================= 1. 模型设置（自动拉取模型列表 + 热切换） =================
        LinearLayout modelCard = card(a, box, "模型选择", "对应 /model · 切换立即生效，不用重开会话");
        SharedData sd = loadData(a);
        final EditText etModel = t.input(a, "当前模型名称");
        etModel.setText(sd.model.isEmpty() ? "global:kimi-k3.2-flash" : sd.model);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        etLp.setMargins(0, t.dp(a, 8), 0, 0);
        modelCard.addView(etModel, etLp);

        LinearLayout mBtns = Ui.hbox(a);
        TextView btnFetch = t.pillButton(a, "从接口拉取可用模型", t.accent, Color.WHITE);
        TextView btnApplyModel = t.pillButton(a, "应用", t.cardSoft, t.text1);
        mBtns.addView(btnFetch, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.8f));
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        apLp.setMargins(t.dp(a, 8), 0, 0, 0);
        mBtns.addView(btnApplyModel, apLp);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mbLp.setMargins(0, t.dp(a, 10), 0, 0);
        modelCard.addView(mBtns, mbLp);

        TextView modelHint = t.label(a, "点击「从接口拉取可用模型」会自动读取 BASE_URL 下所有可用模型", 11.5f, t.text3, false);
        modelHint.setPadding(0, t.dp(a, 8), 0, 0);
        modelCard.addView(modelHint);

        btnFetch.setOnClickListener(v -> fetchModelsDialog(a, etModel.getText().toString().trim(), modelHint, etModel));
        btnApplyModel.setOnClickListener(v -> {
            String m = etModel.getText().toString().trim();
            if (m.isEmpty()) return;
            saveModelToPrefs(a, m);
            if (SessionHub.getStatusColor() == 1 || SessionHub.getStatusColor() == 2) {
                SessionHub.controlModel(m);
                Toast.makeText(a, "已发送切换模型：" + m, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(a, "已保存模型，发送下一条指令时自动使用", Toast.LENGTH_SHORT).show();
            }
        });

        // ================= 2. 权限与思考模式 =================
        LinearLayout permCard = card(a, box, "权限模式", "对应 /permissions、/plan · 控制 Claude 动手前是否询问你");
        LinearLayout permGrid = Ui.vbox(a);
        final List<TextView> permBtns = new ArrayList<>();
        final String savedPerm = SessionHub.prefs(a).getString("perm_mode", "bypassPermissions");
        LinearLayout row1 = Ui.hbox(a), row2 = Ui.hbox(a);
        permGrid.addView(row1);
        LinearLayout row2Wrap = new LinearLayout(a);
        row2Wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2lp.setMargins(0, t.dp(a, 8), 0, 0);
        permCard.addView(permGrid);
        // Simple 4 vertical full-width option rows for clarity & touch comfort
        permGrid.removeView(row1);
        for (int i = 0; i < PERM_LABELS.length; i++) {
            final int idx = i;
            TextView opt = t.label(a, PERM_LABELS[i], 14, t.text1, true);
            opt.setPadding(t.dp(a, 14), t.dp(a, 12), t.dp(a, 14), t.dp(a, 12));
            final boolean selected = PERM_MODES[i].equals(savedPerm);
            opt.setBackground(t.round(a, selected ? 0x2233AA77 : t.cardSoft, 12));
            if (selected) opt.setTextColor(t.accent);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            olp.setMargins(0, t.dp(a, 4), 0, t.dp(a, 4));
            permCard.addView(opt, olp);
            opt.setOnClickListener(v -> {
                savePermToPrefs(a, PERM_MODES[idx]);
                SessionHub.controlPermissionMode(PERM_MODES[idx]);
                // Refresh highlight by rebuilding panel cleanly
                Toast.makeText(a, "权限模式：" + PERM_LABELS[idx], Toast.LENGTH_SHORT).show();
            });
        }

        // ================= 3. 会话维护 =================
        LinearLayout sCard = card(a, box, "对话与上下文", "管理当前聊天历史，节省 Token、保持手机操控节奏");
        addSlashAction(a, sCard, "压缩上下文", "把前面的对话总结压缩，释放上下文空间", "/compact", "compact", true, "");
        addSlashAction(a, sCard, "查看上下文用量", "显示当前 Token 占用比例和明细", "/context", "context", true, "");
        addSlashAction(a, sCard, "查看用量与消耗", "查看 Token 使用量与费用统计", "/usage", "usage", true, "");
        addNewSessionAction(a, sCard);

        // ================= 4. 编程与效率指令 =================
        LinearLayout toolCard = card(a, box, "代码与任务工具", "原英文斜杠命令一键点按执行");
        addSlashAction(a, toolCard, "代码审查", "检查当前改动的代码质量与潜在 Bug", "/code-review", "code-review", true, "");
        addSlashAction(a, toolCard, "安全漏洞扫描", "扫描安全风险与敏感信息泄漏", "/security-review", "security-review", true, "");
        addSlashAction(a, toolCard, "代码精简重构", "在保持行为不变的前提下简化代码", "/simplify", "simplify", true, "");
        addSlashAction(a, toolCard, "生成项目说明文档", "分析项目结构并生成 CLAUDE.md 说明", "/init", "init", true, "");
        addSlashAction(a, toolCard, "自动验证改动", "运行测试和检查来验证刚刚的修改", "/verify", "verify", true, "");
        addSlashAction(a, toolCard, "环境自检诊断", "检查 Claude Code 运行环境是否正常", "/doctor", "doctor", true, "");

        // ================= 5. 智能体、技能与 MCP =================
        LinearLayout extCard = card(a, box, "扩展能力", "子智能体、MCP 服务、记忆与技能");
        addSlashAction(a, extCard, "子智能体列表", "查看当前可调用的子智能体 (Agents)", "/agents", "agents", true, "");
        addSlashAction(a, extCard, "MCP 服务状态", "查看已接入的外部工具服务状态", "/mcp", "mcp", true, "");
        addSlashAction(a, extCard, "重新加载技能", "刷新已安装的 Skills 技能列表", "/reload-skills", "reload-skills", true, "");
        addMemoryEditor(a, extCard);
        addSkillsHint(a, extCard);

        // ================= 6. 界面外观切换（iOS / Miuix + 深浅色） =================
        LinearLayout uiCard = card(a, box, "外观皮肤", "切换主界面和悬浮窗的整体视觉风格");
        LinearLayout skinRow = Ui.hbox(a);
        TextView sIos = t.pillButton(a, "iOS 风", t.style.equals(Theme.IOS) ? t.accent : t.cardSoft, t.style.equals(Theme.IOS) ? Color.WHITE : t.text1);
        TextView sMiuix = t.pillButton(a, "Miuix 风", t.style.equals(Theme.MIUIX) ? t.accent : t.cardSoft, t.style.equals(Theme.MIUIX) ? Color.WHITE : t.text1);
        TextView sDark = t.pillButton(a, t.dark ? "切浅色" : "切深色", t.cardSoft, t.text1);
        skinRow.addView(sIos);
        LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        m1.setMargins(t.dp(a, 8), 0, 0, 0);
        skinRow.addView(sMiuix, m1);
        skinRow.addView(sDark, m1);
        uiCard.addView(skinRow);

        sIos.setOnClickListener(v -> { Theme.setStyle(a, Theme.IOS, t.dark); reloadAndDismiss(a); });
        sMiuix.setOnClickListener(v -> { Theme.setStyle(a, Theme.MIUIX, t.dark); reloadAndDismiss(a); });
        sDark.setOnClickListener(v -> { Theme.setStyle(a, t.style, !t.dark); reloadAndDismiss(a); });

        AlertDialog dlg = new AlertDialog.Builder(a).setView(sv).setNegativeButton("关闭", null).create();
        dialogHolder = dlg;
        dlg.show();
    }

    private AlertDialog dialogHolder;

    private void reloadAndDismiss(Activity a) {
        if (dialogHolder != null) dialogHolder.dismiss();
        if (a instanceof MainActivity) {
            // recreate MainActivity cleanly to apply new skin everywhere
            a.recreate();
        }
    }

    private LinearLayout card(Activity a, LinearLayout parent, String title, String subtitle) {
        LinearLayout c = Ui.vbox(a);
        c.setBackground(t.cardBg(a));
        c.setPadding(t.dp(a, 16), t.dp(a, 14), t.dp(a, 16), t.dp(a, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, t.dp(a, 12), 0, 0);
        parent.addView(c, lp);
        c.addView(t.label(a, title, 15, t.text1, true));
        TextView st = t.label(a, subtitle, 11.5f, t.text3, false);
        st.setPadding(0, t.dp(a, 3), 0, t.dp(a, 4));
        c.addView(st);
        return c;
    }

    private void addSlashAction(Activity a, LinearLayout card, String cnTitle, String cnDesc, String slashLabel, final String cmd, final boolean supportArgs, final String presetArgs) {
        LinearLayout row = Ui.hbox(a);
        LinearLayout texts = Ui.vbox(a);
        texts.addView(t.label(a, cnTitle, 14, t.text1, true));
        TextView d = t.label(a, cnDesc + "  ·  " + slashLabel, 11, t.text3, false);
        texts.addView(d);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView btn = t.pillButton(a, "执行", t.cardSoft, t.accent);
        btn.setPadding(t.dp(a, 16), t.dp(a, 7), t.dp(a, 16), t.dp(a, 7));
        row.addView(btn);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, t.dp(a, 6), 0, t.dp(a, 6));
        card.addView(row, rlp);

        btn.setOnClickListener(v -> {
            if (btn.getTag() != null) {
                String extra = String.valueOf(btn.getTag());
                btn.setTag(null);
                SessionHub.runSlash(a, cmd, extra);
                Toast.makeText(a, "已发送：" + cnTitle, Toast.LENGTH_SHORT).show();
                if (dialogHolder != null) dialogHolder.dismiss();
                return;
            }
            if ("compact".equals(cmd)) {
                EditText in = t.input(a, "保留重点说明（可留空直接压缩）");
                in.setText("保留当前手机操作目标与已打开的应用进度");
                new AlertDialog.Builder(a)
                        .setTitle("压缩上下文")
                        .setMessage("对应命令 /compact")
                        .setView(in)
                        .setPositiveButton("开始压缩", (dd, w) -> {
                            String extra = in.getText().toString().trim();
                            SessionHub.runSlash(a, cmd, extra);
                            Toast.makeText(a, "已发送：压缩上下文", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton("取消", null)
                        .show();
            } else {
                SessionHub.runSlash(a, cmd, presetArgs);
                Toast.makeText(a, "已发送：" + cnTitle, Toast.LENGTH_SHORT).show();
                if (dialogHolder != null) dialogHolder.dismiss();
            }
        });
    }

    private void addNewSessionAction(Activity a, LinearLayout card) {
        LinearLayout row = Ui.hbox(a);
        LinearLayout texts = Ui.vbox(a);
        texts.addView(t.label(a, "开启全新会话", 14, t.text1, true));
        texts.addView(t.label(a, "清空当前对话历史重新开始 · 对应 /clear", 11, t.text3, false));
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView btn = t.pillButton(a, "新会话", 0x22E53935, 0xFFE53935);
        btn.setPadding(t.dp(a, 14), t.dp(a, 7), t.dp(a, 14), t.dp(a, 7));
        row.addView(btn);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, t.dp(a, 6), 0, t.dp(a, 6));
        card.addView(row, rlp);

        btn.setOnClickListener(v -> {
            new AlertDialog.Builder(a)
                    .setTitle("开启全新会话？")
                    .setMessage("将结束当前对话并启动一个全新的 Claude 会话（相当于 /clear）")
                    .setPositiveButton("确认开启", (d, w) -> {
                        SessionHub.stopSession();
                        new Thread(() -> {
                            try { Thread.sleep(600); } catch (Exception ignored) {}
                            SessionHub.startSession(a);
                        }).start();
                        if (dialogHolder != null) dialogHolder.dismiss();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
    }

    private void addMemoryEditor(Activity a, LinearLayout card) {
        LinearLayout row = Ui.hbox(a);
        LinearLayout texts = Ui.vbox(a);
        texts.addView(t.label(a, "编辑长期记忆文件", 14, t.text1, true));
        texts.addView(t.label(a, "查看与修改 CLAUDE.md（Claude 每次都读到的规则）", 11, t.text3, false));
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView btn = t.pillButton(a, "编辑", t.cardSoft, t.accent);
        btn.setPadding(t.dp(a, 14), t.dp(a, 7), t.dp(a, 14), t.dp(a, 7));
        row.addView(btn);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, t.dp(a, 6), 0, t.dp(a, 6));
        card.addView(row, rlp);

        btn.setOnClickListener(v -> {
            Toast.makeText(a, "正在读取记忆文件…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                RootBridge.Result r = RootBridge.chroot("cat /root/.claude/CLAUDE.md 2>/dev/null || true", 20);
                String content = r.out;
                a.runOnUiThread(() -> {
                    EditText ed = new EditText(a);
                    ed.setText(content);
                    ed.setTextSize(13);
                    ed.setGravity(Gravity.TOP);
                    ed.setMinLines(14);
                    ed.setBackgroundColor(t.cardSoft);
                    ed.setTextColor(t.text1);
                    ed.setPadding(t.dp(a, 12), t.dp(a, 10), t.dp(a, 12), t.dp(a, 10));
                    ScrollView sv = new ScrollView(a);
                    sv.setPadding(t.dp(a, 16), t.dp(a, 10), t.dp(a, 16), t.dp(a, 10));
                    sv.addView(ed);
                    new AlertDialog.Builder(a)
                            .setTitle("编辑记忆 (CLAUDE.md)")
                            .setView(sv)
                            .setPositiveButton("保存", (d, w) -> {
                                String txt = ed.getText().toString();
                                new Thread(() -> {
                                    // Upload via root base64
                                    String b64 = android.util.Base64.encodeToString(txt.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                                    StringBuilder b = new StringBuilder();
                                    for (int i = 0; i < b64.length(); i += 8000) {
                                        String chunk = b64.substring(i, Math.min(b64.length(), i + 8000));
                                        RootBridge.su("printf '%s' '" + chunk + "' >> /data/local/tmp/.pa_mem.b64", 15);
                                    }
                                    RootBridge.su("base64 -d /data/local/tmp/.pa_mem.b64 > /data/local/pa_root/root/.claude/CLAUDE.md && rm -f /data/local/tmp/.pa_mem.b64", 10);
                                }).start();
                                Toast.makeText(a, "记忆已保存", Toast.LENGTH_SHORT).show();
                            })
                            .setNegativeButton("取消", null)
                            .show();
                });
            }).start();
        });
    }

    private void addSkillsHint(Activity a, LinearLayout card) {
        TextView tip = t.label(a, "内置技能：已预装「phone-control（手机操控）」技能。直接在对话框说“用技能操作手机打开××”即可触发。", 11.5f, t.text3, false);
        tip.setPadding(0, t.dp(a, 8), 0, 0);
        card.addView(tip);
    }

    private static class SharedData {
        String base, key, model, proxy;
    }

    private SharedData loadData(Activity a) {
        SharedData d = new SharedData();
        d.base = SessionHub.prefs(a).getString("api_base_url", "");
        d.key = SessionHub.prefs(a).getString("api_key", "");
        d.model = SessionHub.prefs(a).getString("api_model", "");
        d.proxy = SessionHub.prefs(a).getString("proxy_url", "");
        return d;
    }

    private void saveModelToPrefs(Activity a, String model) {
        SessionHub.prefs(a).edit().putString("api_model", model).apply();
        SessionHub.prefsStaticModel = model;
    }

    private void savePermToPrefs(Activity a, String mode) {
        SessionHub.prefs(a).edit().putString("perm_mode", mode).apply();
    }

    private void fetchModelsDialog(Activity a, String currentModel, TextView hintView, EditText modelInput) {
        SharedData d = loadData(a);
        String base = d.base;
        String key = d.key;
        if (base.isEmpty()) {
            Toast.makeText(a, "请先点底部「接口设置」填好 BASE_URL 和 Key", Toast.LENGTH_LONG).show();
            return;
        }
        hintView.setText("正在从 " + base + " 拉取模型列表…");
        hintView.setTextColor(t.accent);

        new Thread(() -> {
            try {
                final List<String> models = ModelsFetcher.fetchModels(base, key);
                a.runOnUiThread(() -> {
                    hintView.setText("已拉取到 " + models.size() + " 个可用模型（点击下拉列表选择）");
                    hintView.setTextColor(t.text3);
                    showModelPicker(a, models, modelInput);
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> {
                    hintView.setText("拉取失败：" + e.getMessage() + "（可手动填写模型名点「应用」）");
                    hintView.setTextColor(0xFFE53935);
                });
            }
        }).start();
    }

    private void showModelPicker(Activity a, List<String> allModels, EditText targetInput) {
        LinearLayout root = Ui.vbox(a);
        root.setPadding(t.dp(a, 16), t.dp(a, 10), t.dp(a, 16), t.dp(a, 10));
        EditText search = t.input(a, "搜索模型名称…");
        root.addView(search);

        ScrollView sv = new ScrollView(a);
        LinearLayout listBox = Ui.vbox(a);
        sv.addView(listBox);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(a, 380));
        svLp.setMargins(0, t.dp(a, 10), 0, 0);
        root.addView(sv, svLp);

        AlertDialog dlg = new AlertDialog.Builder(a).setTitle("选择模型（共 " + allModels.size() + " 个）").setView(root).setNegativeButton("关闭", null).create();

        Runnable render = new Runnable() {
            @Override public void run() {
                String q = search.getText().toString().toLowerCase().trim();
                listBox.removeAllViews();
                int count = 0;
                for (final String m : allModels) {
                    if (!q.isEmpty() && !m.toLowerCase().contains(q)) continue;
                    if (++count > 120) break;
                    TextView item = t.label(a, m, 14, t.text1, false);
                    item.setPadding(t.dp(a, 12), t.dp(a, 12), t.dp(a, 12), t.dp(a, 12));
                    item.setBackground(t.round(a, count % 2 == 0 ? t.card : t.cardSoft, 8));
                    item.setOnClickListener(v -> {
                        targetInput.setText(m);
                        saveModelToPrefs(a, m);
                        SessionHub.controlModel(m);
                        Toast.makeText(a, "已切换模型为 " + m, Toast.LENGTH_SHORT).show();
                        dlg.dismiss();
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(0, t.dp(a, 2), 0, t.dp(a, 2));
                    listBox.addView(item, lp);
                }
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        render.run();
        dlg.show();
    }
}
