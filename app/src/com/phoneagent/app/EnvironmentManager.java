package com.phoneagent.app;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Handles first-time extraction of chroot rootfs + Claude binary + PhoneAgent tooling. */
public class EnvironmentManager {
    private static final String CHROOT = RootBridge.CHROOT_DIR;

    public interface ProgressCb {
        void onProgress(String msg);
    }

    public static boolean isInitialized() {
        RootBridge.Result r = RootBridge.su(
            "test -x " + CHROOT + "/usr/local/bin/claude && test -x " + CHROOT + "/usr/local/bin/phone && test -x " + CHROOT + "/usr/bin/python3 && echo READY",
            15);
        return r.ok() && r.out.contains("READY");
    }

    public static void deployAssets(Context ctx, ProgressCb cb) throws Exception {
        cb.onProgress("启动 Root 守护进程 (rootd)…");
        RootBridge.ensureRootd(ctx);
        Thread.sleep(800);

        cb.onProgress("挂载临时资源服务以流式传输离线包…");
        RootBridge.AssetHttpServer srv = new RootBridge.AssetHttpServer(ctx);
        try {
            srv.start();

            cb.onProgress("解压精简 Debian Linux 环境 (~80MB，约 10-30 秒)…");
            String extractRootfs =
                "mkdir -p " + CHROOT + "; " +
                "cd " + CHROOT + " && curl -s http://127.0.0.1:" + RootBridge.HTTP_TOKEN_LOCAL + "/rootfs.tar.gz | tar -xzf -";
            RootBridge.Result r1 = RootBridge.su(extractRootfs, 180);
            if (!r1.ok() || !new File(CHROOT + "/bin/bash").exists()) {
                // Verify with root test
                RootBridge.Result chk = RootBridge.su("test -f " + CHROOT + "/bin/bash && echo OK", 10);
                if (!chk.out.contains("OK")) throw new RuntimeException("解压 Linux 环境失败: " + r1.all());
            }

            cb.onProgress("部署 Claude Code 引擎…");
            String installClaude =
                "curl -s http://127.0.0.1:" + RootBridge.HTTP_TOKEN_LOCAL + "/claude_bin -o " + CHROOT + "/usr/local/bin/claude.new && " +
                "chmod 755 " + CHROOT + "/usr/local/bin/claude.new && " +
                "mv -f " + CHROOT + "/usr/local/bin/claude.new " + CHROOT + "/usr/local/bin/claude && " +
                "echo bundled > " + CHROOT + "/opt/claude-version";
            RootBridge.Result rc = RootBridge.su(installClaude, 90);
            if (!rc.ok()) throw new RuntimeException("安装 Claude 二进制失败: " + rc.all());
        } finally {
            srv.close();
        }

        cb.onProgress("配置网络、DNS、设备节点挂载…");
        String cfgBase =
            "echo 'nameserver 8.8.8.8' > " + CHROOT + "/etc/resolv.conf; " +
            "echo 'nameserver 223.5.5.5' >> " + CHROOT + "/etc/resolv.conf; " +
            "echo '127.0.0.1 localhost' > " + CHROOT + "/etc/hosts; " +
            "echo 'root:x:0:0:root:/root:/bin/bash' > " + CHROOT + "/etc/passwd; " +
            "echo 'root:x:0:' > " + CHROOT + "/etc/group; " +
            "printf 'root:x:0:0:99999:7:::\\n' > " + CHROOT + "/etc/shadow; " +
            "chmod 600 " + CHROOT + "/etc/shadow; " +
            "mkdir -p " + CHROOT + "/root /root/.claude /tmp/claude; " +
            "mkdir -p " + CHROOT + "/root/.claude /root/work " + CHROOT + "/sdcard; " +
            "chmod 1777 " + CHROOT + "/tmp; " +
            "ln -sf /usr/bin/python3 " + CHROOT + "/usr/local/bin/python3 2>/dev/null || true; " +
            "ln -sf /usr/bin/python3 " + CHROOT + "/usr/bin/python 2>/dev/null || true; " +
            "chcon -R u:object_r:system_data_file:s0 " + CHROOT + " 2>/dev/null || true";
        RootBridge.su(cfgBase, 30);

        cb.onProgress("写入手机操控工具与安全护栏配置…");
        writeAssetToRootFile(ctx, "CLAUDE.md", "/root/.claude/CLAUDE.md", "0644");
        writeAssetToRootFile(ctx, "phone_cli", "/usr/local/bin/phone", "0755");
        writeAssetToRootFile(ctx, "pa_bridge.py", "/opt/pa_bridge.py", "0755");
        writeAssetToRootFile(ctx, "pa_safety_hook.py", "/opt/pa_safety_hook.py", "0755");

        // Write settings.json with PreToolUse hook and dangerously-skip default (safety hook still guards destructive cmds)
        String settingsJson =
            "{\n" +
            "  \"skipDangerousModePermissionPrompt\": true,\n" +
            "  \"autoUpdates\": false,\n" +
            "  \"hooks\": {\n" +
            "    \"PreToolUse\": [\n" +
            "      {\n" +
            "        \"matcher\": \"Bash\",\n" +
            "        \"hooks\": [ { \"type\": \"command\", \"command\": \"python3 /opt/pa_safety_hook.py\" } ]\n" +
            "      }\n" +
            "    ]\n" +
            "  }\n" +
            "}";
        String settingsFile = CHROOT + "/root/.claude/settings.json";
        RootBridge.su("echo " + RootBridge.shellQuote(settingsJson) + " > " + settingsFile, 10);

        // Trust workspace for root
        String cj = CHROOT + "/root/.claude.json";
        String hasOnboard = RootBridge.su("test -f " + cj + " && grep -q hasCompletedOnboarding " + cj + " && echo yes || echo no", 8).out.trim();
        if (!"yes".equals(hasOnboard)) {
            String baseCfg = "{\"numStartups\":3,\"installMethod\":\"native\",\"autoUpdates\":false,\"hasCompletedOnboarding\":true,\"hasTrustDialogAccepted\":true}";
            RootBridge.su("echo '" + baseCfg + "' > " + cj, 8);
        }

        // Share phone skill under skills dir as well for explicit skill invocation
        String skillMd =
            "---\nname: phone-control\ndescription: 查看和控制当前 Android 手机屏幕（截图、读控件树、点击文字、滑动、中文输入、开关应用）。当用户要求操作手机、打开某个 App、点击界面或查看屏幕时使用。\n---\n\n" +
            "使用 `phone` 命令完成操作：先 `phone shot` 后用 Read 查看截图，或 `phone ui` 查看控件坐标；点击用 `phone tap-text \"文字\"` 或 `phone tap x y`；中文输入用 `phone text \"内容\"`；滑动 `phone swipe`；返回 `phone back`。\n";
        RootBridge.su("mkdir -p " + CHROOT + "/root/.claude/skills/phone-control && echo " + RootBridge.shellQuote(skillMd) + " > " + CHROOT + "/root/.claude/skills/phone-control/SKILL.md", 10);

        // Bind /sdcard into chroot and prepare /opt/pa_token readable inside chroot
        cb.onProgress("创建手机共享工作目录 /sdcard/pa_work …");
        RootBridge.su("mkdir -p /sdcard/pa_work " + CHROOT + "/root/work; chmod 777 /sdcard/pa_work", 10);
        RootBridge.su(RootBridge.setupMountsScript() +
            "mountpoint -q " + CHROOT + "/root/work 2>/dev/null || mount --bind /sdcard/pa_work " + CHROOT + "/root/work 2>/dev/null || true; " +
            // Also bind rootd token so `phone` can authenticate from inside chroot
            "if [ -s /data/adb/phone-agent/token ]; then cp /data/adb/phone-agent/token " + CHROOT + "/opt/pa_token; chmod 600 " + CHROOT + "/opt/pa_token; fi", 15);

        cb.onProgress("验证 Claude 版本与运行环境…");
        String ver = VersionManager.getLocalVersion();
        cb.onProgress("初始化完成！Claude: " + ver + "（工作目录 /root/work 即手机 /sdcard/pa_work）");
    }

    private static void writeAssetToRootFile(Context ctx, String assetName, String chrootRelPath, String mode) {
        try {
            InputStream in = ctx.getAssets().open(assetName);
            byte[] all = readAll(in);
            in.close();
            String tmp = "/data/local/tmp/.pa_deploy_asset";
            FileOutputStream fos = null;
            // Write through AssetHttpServer for large safety or base64 chunks via su (small files <20KB fine in chunks)
            RootBridge.su("rm -f " + tmp, 8);
            StringBuilder b64 = new StringBuilder(android.util.Base64.encodeToString(all, android.util.Base64.NO_WRAP));
            int step = 40000;
            for (int i = 0; i < b64.length(); i += step) {
                String chunk = b64.substring(i, Math.min(b64.length(), i + step));
                RootBridge.su("printf '%s' '" + chunk + "' >> " + tmp, 15);
            }
            String dest = CHROOT + chrootRelPath;
            RootBridge.su("mkdir -p $(dirname " + dest + ") && base64 -d " + tmp + " > " + dest + " && chmod " + mode + " " + dest + " && rm -f " + tmp, 15);
        } catch (Exception e) {
            Log.e("PA-Env", "writeAsset failed " + assetName, e);
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }
}
