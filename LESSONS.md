# Claude 版本实测总结（v1.0 → v2.0 原型演进与经验教训）

> 本项目（PhoneAgent）的探索历史记录：最终用户转向 DeepSeek `dsh`，本分支保留 Claude 方向已验证有效的基础设施、代码与踩坑经验，供后续参考。

## 1. 已被真机验证有效的成果

| 成果 | 状态 | 对应代码/文件 |
|---|---|---|
| **Root chroot Debian 跑通官方 Claude Code 二进制** | ✅ 实测 `2.1.358` 正常运行 | `scripts/prepare_payload.py` 构建 rootfs；`RootBridge.java` |
| **chroot 内直接运行 Android bionic 命令** | ✅ 挂载用 `mount --rbind` 把 `/dev`、`/apex`、`/linkerconfig`、`/system` 挂入 chroot 后，`/system/bin/screencap`、`input`、`wm` 在 chroot 里直接返回 0（无需中间网络守护进程） | `app/assets/chroot_bootstrap.sh` |
| **`phone` 命令行工具（截图/控件树/按文字点击/中文输入）** | ✅ 实测抓取 193 个控件节点并精准按文字点击跳转 WLAN | `app/assets/phone_cli` |
| **隐形输入法中文输入** | ✅ 自定义 `InputMethodService` 关闭键盘 View，通过 `ime set` 临时切换 `commitText` 后切回用户原输入法，无键盘弹出、不污染剪贴板 | `PhoneImeService.java`、`BridgeReceiver.java` |
| **官方 TUI + MCP 工具链原生运行（v2 原型）** | ✅ 官方 Claude TUI 在 PTY 中渲染，并通过自写的 MCP Server 成功调用 `phone_screenshot` 识屏（准确回答出当前前台是抖音及评论区内容） | `app/assets/pa_mcp.py`、`paterm_core.py`、`pa_stdio_pty.py`、`TerminalEmulator.java`、`TermView.java` |
| **官方 `stream-json` 协议热控制** | ✅ 实测 `interrupt` 中断并插话（sleep 60 被 3 秒内打断并改口）、`set_model` 热切换模型、`set_permission_mode` 切换权限模式、斜杠命令字符串如 `/context` 直接作为 user content 发送即执行 | 记录在 `ARCHITECTURE.md` |
| **Claude 版本独立升级/回滚** | ✅ 官方 GCS manifest 拉取 + SHA256 强校验 + 旧版本自动备份与一键回滚 | `VersionManager.java` |
| **自绘 Android 终端模拟器 + 快捷键栏 + 多皮肤 UI** | ⚠️ 原型可用但 UI 打磨未完成（用户决定转向 DeepSeek 并放弃自绘壳） | `TerminalEmulator.java`、`TermView.java`、`Theme.java` |

## 2. 关键踩坑清单（避免重蹈覆辙）

1. **KernelSU 挂载命名空间在 fork 时固定**：App 进程在开启 KSU Root 开关之前已在运行，则它的命名空间里没有 `su`（执行 `su` 报 `error=13 Permission denied`）。**开启 Root 后必须强制停止 App 再重启**。KernelSU 没有授权弹窗，只能在管理器里手动开启。
2. **不要在 App 里 `pkill -f "<路径>"` 杀自己**：执行 `sh -c "...pkill -f /data/adb/phone-agent/rootd..."` 时，`sh` 自己的命令行包含该字符串，`pkill` 会先把 `sh` 杀掉（自杀）。必须按精确 PID 或 `kill -9` 处理，且**绝对不要 `killall python3`**（会误杀宿主 Termux 的 Python 进程）。
3. **测试 chroot 内做 `mount --rbind` 后删除目录的危险**：测试目录挂载了真实 `/dev`、`/sdcard`、`/system` 后，**直接 `rm -rf` 测试目录会删穿真实设备节点和 SD 卡文件！** 必须先从 `/proc/mounts` 查出该目录下所有挂载点，由深到浅逐个 `umount -l` 并确认 `/proc/mounts` 不再包含该前缀后才能删。
4. **`rootd` 网络守护进程在 ColorOS 下寿命短**：脱离 Shizuku 后单纯靠普通 shell 启动的常驻 root 进程容易被后台策略或会话结束清理。更干净的架构是：**不常驻任何网络守护进程，App 直接通过 `su` 的标准输入/输出管道与 chroot 内的 Python 桥进程通信**（`paterm_core.py` 只由桥按需拉起，并通过 stdio 透传）。这样无 TCP 端口冲突、无鉴权 token 管理、无 SELinux 跨域 socket 限制。
5. **SELinux 跨域 Unix Socket 限制**：普通 App 的 `untrusted_app` 域连接 root 守护进程的 Unix socket 会被 SELinux 拒绝（`java.io.IOException: Permission denied`），即使文件权限设为 `0777` 也不行（`connectto` 权限按域检查）。所以 **stdio 管道直连优于 Unix socket 跨域**。
6. **终端列宽必须 PTY 与 View 双向同步**：内嵌终端出现“permi / ssions”断开或字符间距异常，根因是 View 实际像素宽度可容纳的列数与 PTY `TIOCSWINSZ` 的列数不一致。解法：View `onSizeChanged` 计算精确列数 → 立即发送 `resize` 控制帧给 PTY → PTY `ioctl(fd, TIOCSWINSZ, ...)` 触发 Claude TUI 重排。
