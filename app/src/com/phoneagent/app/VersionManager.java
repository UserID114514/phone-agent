package com.phoneagent.app;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Independent Claude Code version manager.
 * - Checks stable / latest / specific version from official GCS distribution manifest
 * - Downloads linux-arm64 binary, verifies SHA256 against manifest, keeps previous version as backup
 * - One-tap rollback
 */
public class VersionManager {
    private static final String GCS = "https://storage.googleapis.com/claude-code-dist-86c565f3-f756-42ad-8dfa-d59b1c096819/claude-code-releases";
    private static final String CHROOT = RootBridge.CHROOT_DIR;

    public interface ProgressCb {
        void onProgress(String msg);
    }

    public static String fetchText(String urlStr, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        try (InputStream in = c.getInputStream()) {
            byte[] data = readAll(in);
            return new String(data, StandardCharsets.UTF_8).trim();
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) bos.write(b, 0, n);
        return bos.toByteArray();
    }

    public static String getLocalVersion() {
        RootBridge.Result r = RootBridge.chroot("export PATH=/usr/local/bin:/usr/bin:/bin; /usr/local/bin/claude --version 2>&1 | head -1", 20);
        String line = (r.out + " " + r.err).trim();
        return line.isEmpty() ? "未安装" : line.split("\n")[0];
    }

    /** channel: "stable", "latest", or specific version like "2.1.352" */
    public static String updateClaude(String channel, ProgressCb cb) throws Exception {
        if (channel == null || channel.trim().isEmpty()) channel = "stable";
        channel = channel.trim();

        cb.onProgress("正在查询版本信息 (" + channel + ")…");
        String ver = channel;
        if ("stable".equals(channel) || "latest".equals(channel)) {
            ver = fetchText(GCS + "/" + channel, 15000);
        }
        cb.onProgress("目标版本: " + ver + "，正在获取校验清单…");

        String manifestStr = fetchText(GCS + "/" + ver + "/manifest.json", 15000);
        JSONObject manifest = new JSONObject(manifestStr);
        JSONObject plat = manifest.getJSONObject("platforms").getJSONObject("linux-arm64");
        String expectedSha = plat.getString("checksum").toLowerCase();
        String binaryRel = plat.optString("binary", "claude");

        cb.onProgress("开始下载 claude " + ver + " (约 330MB)…");

        // Download via root curl into .new file (uses Android's native curl with full root CA bundle & speed)
        String url = GCS + "/" + ver + "/" + binaryRel;
        String tmpDl = CHROOT + "/tmp/claude-" + ver + ".new";
        String shell = "mkdir -p " + CHROOT + "/tmp; " +
            "curl -fL --connect-timeout 20 --max-time 600 -o " + tmpDl + " '" + url + "'";
        RootBridge.Result dl = RootBridge.su(shell, 620);
        if (!dl.ok()) {
            RootBridge.su("rm -f " + tmpDl, 10);
            throw new RuntimeException("下载失败: " + dl.all());
        }

        cb.onProgress("正在校验 SHA256…");
        RootBridge.Result shas = RootBridge.su("sha256sum " + tmpDl + " | awk '{print $1}'", 30);
        String actualSha = shas.out.trim().toLowerCase();
        if (!expectedSha.equals(actualSha)) {
            RootBridge.su("rm -f " + tmpDl, 10);
            throw new RuntimeException("SHA256 校验失败！期望 " + expectedSha.substring(0, 16) + "… 实际 " + actualSha.substring(0, 16) + "…（已删除损坏文件，未影响现有版本）");
        }

        cb.onProgress("校验通过！备份当前版本并原子替换…");
        String swap =
            "mkdir -p " + CHROOT + "/opt/claude-backups; " +
            "if [ -f " + CHROOT + "/usr/local/bin/claude ]; then " +
            "  CUR=" + CHROOT + "/opt/claude-backups/claude-$(date +%s); " +
            "  cp -f " + CHROOT + "/usr/local/bin/claude $CUR; chmod 755 $CUR; " +
            "  ls -t " + CHROOT + "/opt/claude-backups/claude-* | tail -n +4 | xargs -r rm -f; " +
            "fi; " +
            "chmod 755 " + tmpDl + "; " +
            "mv -f " + tmpDl + " " + CHROOT + "/usr/local/bin/claude; " +
            "chown 0:0 " + CHROOT + "/usr/local/bin/claude; " +
            "echo " + ver + " > " + CHROOT + "/opt/claude-version";
        RootBridge.Result sw = RootBridge.su(swap, 30);
        if (!sw.ok()) throw new RuntimeException("替换失败: " + sw.all());

        cb.onProgress("升级完成！当前已切换到 " + ver + "（旧版已备份可一键回滚）");
        return ver;
    }

    public static String rollbackClaude(ProgressCb cb) throws Exception {
        String script =
            "DIR=" + CHROOT + "/opt/claude-backups; " +
            "LAST=$(ls -t $DIR/claude-* 2>/dev/null | head -1); " +
            "if [ -z \"$LAST\" ]; then echo NO_BACKUP; exit 2; fi; " +
            "cp -f \"$LAST\" " + CHROOT + "/usr/local/bin/claude.rb && " +
            "chmod 755 " + CHROOT + "/usr/local/bin/claude.rb && " +
            "mv -f " + CHROOT + "/usr/local/bin/claude.rb " + CHROOT + "/usr/local/bin/claude; " +
            "rm -f \"$LAST\"; " +
            chrootVersionQuick();
        RootBridge.Result r = RootBridge.su(script, 30);
        if (r.out.contains("NO_BACKUP") || r.code == 2) throw new RuntimeException("没有找到可回滚的历史版本备份");
        cb.onProgress("回滚成功：" + getLocalVersion());
        return getLocalVersion();
    }

    private static String chrootVersionQuick() {
        return "chroot " + CHROOT + " /usr/local/bin/claude --version 2>&1 | head -1";
    }
}
