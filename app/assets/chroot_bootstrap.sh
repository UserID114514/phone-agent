#!/system/bin/sh
# Runs as root in Android namespace (via `su -c`) to prepare chroot and start paterm daemon.
T=/data/local/pa_root

mkdir -p $T $T/dev $T/dev/pts $T/proc $T/sys $T/tmp $T/run $T/sdcard
mkdir -p $T/system $T/system_ext $T/product $T/vendor $T/apex $T/linkerconfig $T/odm $T/data/dalvik-cache $T/data/misc/apexdata/com.android.art

# Safe bind mount helper: only if mountpoint not already mounted
bm() {
  SRC="$1"; DST="$2"
  mkdir -p "$DST" 2>/dev/null || true
  grep -q " $DST " /proc/mounts 2>/dev/null || mount --rbind "$SRC" "$DST" 2>/dev/null || true
}
bm /dev $T/dev
bm /apex $T/apex
bm /linkerconfig $T/linkerconfig
bm /system $T/system
bm /system_ext $T/system_ext
bm /product $T/product
bm /vendor $T/vendor
bm /odm $T/odm
bm /sys $T/sys
bm /proc $T/proc
bm /sdcard $T/sdcard
chmod 1777 $T/tmp 2>/dev/null || true

# Copy daemon and MCP script from temp staging (app writes them to /data/local/tmp/pa_stage)
STAGE=/data/local/tmp/pa_stage
if [ -d "$STAGE" ]; then
  mkdir -p $T/usr/local/lib $T/usr/local/bin
  cp "$STAGE/paterm_core.py" $T/usr/local/lib/paterm_core.py
  cp "$STAGE/pa_stdio_pty.py" $T/usr/local/lib/pa_stdio_pty.py
  cp "$STAGE/pa_mcp.py" $T/usr/local/bin/pa_mcp.py
  chmod 755 $T/usr/local/lib/paterm_core.py $T/usr/local/lib/pa_stdio_pty.py $T/usr/local/bin/pa_mcp.py
fi
rm -rf "$STAGE"

# Ensure MCP server registered in /root/.mcp.json and Claude settings
mkdir -p $T/root/.claude $T/opt
cat > $T/root/.mcp.json <<'MCPJ'
{
  "mcpServers": {
    "phone": {
      "type": "stdio",
      "command": "/usr/bin/python3",
      "args": ["/usr/local/bin/pa_mcp.py"]
    }
  }
}
MCPJ

# Append concise tool usage guidance to CLAUDE.md (keep idempotent via marker)
if ! grep -q "PA_MCP_GUIDE_V2" $T/root/.claude/CLAUDE.md 2>/dev/null; then
  cat >> $T/root/.claude/CLAUDE.md <<'GUIDE'

## [PA_MCP_GUIDE_V2] 原生手机操控 MCP 工具（已内置）
你已连接 `phone` MCP 服务，拥有以下原生工具（调用时请直接作为工具调用，不要用 Bash 调用，除非工具不可用）：
- `mcp__phone__phone_screenshot`：截图并返回图像让你直接看到当前手机屏幕（看屏幕首选）。
- `mcp__phone__phone_ui_tree`：获取界面控件文字与坐标列表。
- `mcp__phone__phone_tap`：点击（传 text="文字" 最精准，或传 x,y 坐标）。
- `mcp__phone__phone_swipe`、`mcp__phone__phone_type_text`（支持中文不弹键盘）、`mcp__phone__phone_key`、`mcp__phone__phone_open_app`、`mcp__phone__android_root_shell`。
使用准则：先 `phone_screenshot` 看清当前画面再操作，动作后间隔约 1 秒截图确认结果，汇报简洁清晰。
GUIDE
fi

# Disable Android phantom process killer (prevents kernel killing background Claude processes)
settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true

# Ensure MCP & permission defaults in settings.json so phone tools auto-allow
cat > $T/root/.claude/settings.json <<'SETJ'
{
  "skipDangerousModePermissionPrompt": true,
  "autoUpdates": false,
  "enableAllProjectMcpServers": true,
  "permissions": {
    "allow": ["mcp__phone", "Bash", "Read", "Write", "Edit", "WebFetch", "WebSearch"]
  }
}
SETJ

# Start persistent paterm_core daemon if core.sock not alive
CORESOCK=$T/run/pa_term/core.sock
ALIVE=0
if [ -S "$CORESOCK" ]; then
  chroot $T /usr/bin/python3 -c "import socket;s=socket.socket(socket.AF_UNIX);s.settimeout(1);s.connect('$CORESOCK');s.close()" 2>/dev/null && ALIVE=1 || true
fi
if [ "$ALIVE" != "1" ]; then
  chroot $T /usr/bin/python3 -c "import subprocess,sys; subprocess.Popen([sys.executable,'/usr/local/lib/paterm_core.py'], stdin=subprocess.DEVNULL, stdout=open('/tmp/paterm_core.log','ab'), stderr=subprocess.STDOUT, start_new_session=True, cwd='/root')"
  sleep 1.2
fi

# Bind-mount paterm socket DIRECTORY into app-private files dir (directory bind survives daemon socket re-creation!)
APPFILES=/data/data/com.phoneagent.app/files
mkdir -p $APPFILES/pa_sock
chmod 755 $T/run $T/run/pa_term 2>/dev/null || true
if ! grep -q " $APPFILES/pa_sock " /proc/mounts 2>/dev/null; then
  # Ensure App UID can traverse/read/write mount point
  APP_UID=$(stat -c %u /data/data/com.phoneagent.app 2>/dev/null || echo 0)
  chown -R 0:0 $APPFILES 2>/dev/null || true
  mount --bind $T/run/pa_term $APPFILES/pa_sock 2>/dev/null || true
fi
chmod 777 $APPFILES/pa_sock $APPFILES/pa_sock/sock 2>/dev/null || true
# Also write env from stage if present
if [ -f /data/local/tmp/pa_env_stage ]; then
  cp /data/local/tmp/pa_env_stage $T/etc/pa_env
  chmod 600 $T/etc/pa_env
  rm -f /data/local/tmp/pa_env_stage
fi
chmod 755 $T 2>/dev/null || true
echo BOOTSTRAP_OK
