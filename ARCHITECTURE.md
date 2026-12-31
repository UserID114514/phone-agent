# 架构与踩坑笔记（PhoneAgent）

本文记录了在真机（OnePlus PJF110 / ColorOS 15 / KernelSU 3.3）上把 Claude Code 独立做成 APK 时验证过的重要技术事实，供二次开发者参考。

## 1. 为什么用 chroot 而不是 proot 跑 Claude Code？
- `claude` Linux 版二进制链接的是 **glibc**（`libc.so.6`、`ld-linux-aarch64.so.1`），Android 系统是 **bionic**（`libc.so`），无法直接在 Android 命名空间运行，必须套一层 glibc 用户态。
- `proot` 靠 **ptrace 拦截 `execve`/`openat` 并改写路径字符串**：
  - KernelSU 的 `su` 是**内核系统调用钩子虚拟出来的文件**（拦截字符串恰好等于 `/system/bin/su` 的 `execve`），磁盘上 `ksud` bind 挂载也有特殊处理。proot 把 `/system/bin/su` 改写成容器内路径 `/data/.../rootfs/system/bin/su`，内核钩子认不出这个字符串，直接返回 `ENOENT`（表现就是 `ls` 能看见 `su`，一运行就报不存在）。
  - proot 还会劫持 `getuid()` 让子进程以为自己是普通容器用户（例如 `10378`），导致 `su` 认为调用者无权限拒绝提权。
- **Root `chroot`**（内核原生 `chroot` 系统调用）没有 ptrace，路径和 UID 全真实，`claude` 直接以 `uid=0` 原生运行。
- **代价**：chroot 里的 glibc 程序不能直接执行 Android 的 bionic 命令脚本（如 `/system/bin/wm`、`/system/bin/input` 是 shell 脚本调 `app_process`，依赖完整 Android linker 配置）。**所以分工：chroot 跑 Claude、Python、Git；`rootd` 跑在 Android 原生空间负责截图/点击/控件树等所有 `bionic` 命令。** 二者通过本机 `127.0.0.1` 回环 TCP 通信（chroot 默认共享网络命名空间，无需端口转发）。

## 2. KernelSU 的关键特性（区别于 Magisk）
- **KernelSU 没有授权弹窗**，授权只能在 KernelSU 管理器 App 的「超级用户」列表手动打开。
- **进程挂载命名空间是在 fork 时确定的**：App 如果在你打开 Root 开关前已经启动，它仍运行在“无 su 可见”的旧挂载命名空间，必须**彻底杀掉 App 进程重新启动**才能看到并执行 `su`。
- **Root 守护进程必须脱离调用者的进程组**：如果通过 `rish`/`su -c` 直接后台起 `&`，会话结束时容易收到 SIGHUP/SIGKILL。正确做法：C 程序内 `fork -> setsid -> fork` 双 fork 自守护化，并由 `setsid` 或 Python `subprocess.Popen(..., start_new_session=True)` 启动，脱离调用方的进程组与文件描述符。
- **不要用 `pkill -f "路径"` 杀自己**：脚本本身命令行里包含这串路径，`pkill -f` 会先把执行脚本的 `sh` 进程杀掉（自杀），导致后续启动逻辑根本没机会执行。用 `killall rootd` 或 PID 文件。

## 3. `uiautomator dump` 的两个坑
1. 如果在构造子进程环境时删除了 `EXTERNAL_STORAGE` 环境变量，`uiautomator` Java 进程启动时会因 `Environment.getLegacyExternalStorageDirectory()` 返回 `null` 抛出 `NullPointerException` 导致 `FATAL EXCEPTION`（退出码 137）。守护进程应主动补 `EXTERNAL_STORAGE=/sdcard`、`ANDROID_STORAGE=/storage`。
2. 直接以 `root` (`u:r:ksu:s0`) 运行 `uiautomator dump <path>` 是可行的；若屏幕上有持续动画导致 `could not get idle state`，用 `phone shot` 看画面最稳。

## 4. 中文输入无软键盘方案
- Android `input text` 不支持中文，空格也需要转义 `%s`。
- 剪贴板 + 粘贴键（keycode 279）在 Android 10+ 会受后台剪贴板读取限制，且污染用户剪贴板。
- 最佳方案：App 内置一个**不显示任何 View 的 `InputMethodService`**（重写 `onEvaluateInputViewShown()` 返回 `false`）。需要输入非 ASCII 文本时：写入临时文件 → `am broadcast` 给 App → App 通过 `su` 执行 `ime enable` + `ime set` 切到该 IME → `commitText` 提交文本 → `ime set` 切回用户原来的输入法（毫秒级完成，输入法键盘完全不弹出）。

## 5. Claude Code 的「打断 + 插话」控制协议（SDK stream-json）
以 `claude -p --input-format stream-json --output-format stream-json --verbose --dangerously-skip-permissions` 启动：
- **Root 限制**：官方禁止 root 直接用 `--dangerously-skip-permissions`，需额外环境变量 **`IS_SANDBOX=1`**。
- **插话打断**：
  ```json
  {"type":"control_request","request_id":"...","request":{"subtype":"interrupt"}}
  {"type":"user","message":{"role":"user","content":[{"type":"text","text":"新的指令内容"}]}}
  ```
  实测发送 interrupt 后立即发送 user 消息，Claude 取消正在运行的 Bash 工具并马上处理新消息（原被中断的 turn 会返回一个 `is_error: true` 的 result，随后紧接着新一轮开始）。
- **热切换模型**：`{"type":"control_request","request":{"subtype":"set_model","model":"<model_id>"}}` 立即生效。
- **热切换权限模式**：`{"type":"control_request","request":{"subtype":"set_permission_mode","mode":"plan|acceptEdits|default|bypassPermissions"}}`（注意切到 `bypassPermissions` 要求启动时带 `--dangerously-skip-permissions`）。
- **内置斜杠命令**：在 user 消息 `content` 中直接发送字符串 `"/compact"`、`"/context"`、`"/usage"`、`"/model"` 等，Claude Code 会作为本地 slash command 执行并返回 `result`。在初始化时系统 `init` 消息里带有 `slash_commands` 字段列出全部可用命令。

## 6. Claude 版本更新源（官方）
基础 URL：`https://storage.googleapis.com/claude-code-dist-86c565f3-f756-42ad-8dfa-d59b1c096819/claude-code-releases`
- `<BASE>/stable` 与 `<BASE>/latest` 返回纯文本版本号（如 `2.1.352`）。
- `<BASE>/<version>/manifest.json` 内含 `platforms["linux-arm64"] = { "binary": "claude", "checksum": "<sha256>", "size": ... }`。
- 二进制下载地址：`<BASE>/<version>/<binary>`，必须核对 SHA256 后再替换。
