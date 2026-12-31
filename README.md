# PhoneAgent（手机 Claude Agent）

> **只有 Root 就能用**的 Android 端 Claude Code 一体化驾驶舱。
> **不需要 Termux、不需要 proot、不需要 Shizuku、不需要 ADB**——安装 APK、在 KernelSU / Magisk 里开启 Root 权限、点一下初始化，就能直接在手机上运行官方原版 Claude Code，并让它**实时看到屏幕、点击应用、中文输入、执行任意 Root 脚本**。
> 自带**实时进度悬浮窗**、**随时插话打断**、**斜杠命令全中文配置面板**、**从接口自动拉取模型并一键热切换**、**Claude 版本独立更新与回滚**、**iOS / Miuix 双皮肤切换**。

---

## ✨ 核心特性

### 1. 真正独立于任何环境的运行底座
- **Root `chroot` Debian 环境（glibc）**：APK 离线自带精简 Debian trixie (arm64) rootfs（含 Bash、Python 3.13、Git、curl、CA 证书等）和官方 `claude` 二进制（基于官方 `linux-arm64` 原版发行文件）。
- 相比 `proot`：
  - **没有 ptrace 路径改写**，因此 `/system/bin/su` 内核钩子、`execve`、文件锁、网络套接字行为与真机一致。
  - 性能更好（无 syscall 拦截开销），并且可以直接调用宿主机的 `su`。
- **Chroot 之外由原生 C 守护进程 `rootd` 负责 Android 侧操作**：监听本地回环端口（`127.0.0.1:8765` TCP 二进制协议 / `8766` HTTP），执行 `screencap`、`input`、`uiautomator`、`am`、`settings` 等 Android 命令，并提供 20MB+ 级别的二进制文件流上传（经实测 SHA256 完全一致）。
- **开机自启**：自动写入 `/data/adb/service.d/pa_rootd.sh`（KernelSU / Magisk 通用启动脚本目录），重启手机后 rootd 自动在后台拉起，并兜底监听开机广播。

### 2. 手机感知与操控：`phone` 工具链 + 内置技能
预置在 chroot 内的 `/usr/local/bin/phone` 命令与 `CLAUDE.md` 提示词（以及 `phone-control` Skill），让 Claude 开箱即懂如何操控手机：

| 命令 | 功能 |
|---|---|
| `phone shot [路径]` | 截取当前真实屏幕为 PNG，Claude 用原生 `Read` 直接看图 |
| `phone ui` | 抓取无障碍控件树并打印精简列表（屏幕像素坐标、是否可点、文字/描述；密码框内容自动打码） |
| `phone tap-text "刷新"` | 按控件文字精准点击（避免手算分辨率坐标误差） |
| `phone tap x y` | 按物理像素坐标点击 |
| `phone swipe x1 y1 x2 y2 [ms]` | 滑动屏幕 |
| `phone text "中文 / Emoji / 任意字符"` | **隐藏输入法直提交（`commitText`）**，不弹软键盘、不改用户剪贴板，提交后自动切回原输入法 |
| `phone key BACK/ENTER/HOME` | 发送按键事件 |
| `phone open 包名 / URL` | 打开指定 App 或网页 |
| `phone wake` | 亮屏并尝试滑开无密码锁屏 |
| `phone root "命令"` | 在真实 Android 命名空间以 `uid=0` 执行 Root Shell |

### 3. 实时悬浮窗与「随时插话打断」
- **收起态**：屏幕边缘一枚半透明胶囊，实时显示当前正在执行的动作（如 `⚙ 查看 截图` / `💬 ...`）与状态指示灯。
- **展开态**：点击胶囊展开最近步骤列表与**「插话或下指令…」输入框**。
- **插话打断原理**：底层连接的是 Claude Code 官方 `stream-json` 双向通道。当你在它忙的时候发送插话时，桥接器先发送官方 `control_request` `{"subtype":"interrupt"}` **中断当前正在执行的工具调用**，紧接着发送你的新指令，Claude 会立刻停下当前动作并响应你的新要求。（已在真机实测：正在 `sleep 60` 时插话，3 秒内取消任务并回复新指令。）
- **不抢前台焦点**：悬浮窗默认 `FLAG_NOT_FOCUSABLE`，只有你点击输入框时才临时允许获取键盘焦点，发送后 0.1 秒内立即恢复不可聚焦并把焦点还给正在操控的 App。

### 4. `/` 斜杠命令全汉化配置面板
手机输入英文命令不方便，所有 `/` 命令均做成了中文分组卡片（每组备注对应的原命令，方便对照）：
- **模型选择**：从 `BASE_URL` **自动拉取可用模型列表**（`GET /v1/models`），支持搜索与点击切换；切换通过官方 `set_model` 控制指令**热生效，无需重开会话**。
- **权限模式**：`标准确认 (default)` / `自动改文件 (acceptEdits)` / `计划模式 (plan)` / `全自动 (bypassPermissions)`，通过 `set_permission_mode` 热切换。
- **对话与上下文**：`压缩上下文 (/compact)`（可自定义保留重点）、`查看上下文用量 (/context)`、`查看用量与消耗 (/usage)`、`开启全新会话 (/clear)`。
- **代码与任务工具**：`代码审查 (/code-review)`、`安全漏洞扫描 (/security-review)`、`代码精简重构 (/simplify)`、`生成项目说明文档 (/init)`、`自动验证改动 (/verify)`、`环境自检诊断 (/doctor)`。
- **扩展能力**：`子智能体列表 (/agents)`、`MCP 服务状态 (/mcp)`、`重新加载技能 (/reload-skills)`、**记忆文件编辑器（直接编辑 `CLAUDE.md`）**。
- **外观皮肤**：一键切换 **iOS 风**（iOS Human Interface Guidelines 配色/圆角）与 **Miuix 澎湃风**（橙色强调色、26dp 大圆角分组卡片），并支持浅色/深色模式。悬浮窗同步换肤。

### 5. Claude 版本独立更新与回滚（应对官方更新）
APK 里的 Claude 二进制不是锁死的。设置面板「检查更新」可输入：
- `stable`（官方稳定版） / `latest`（官方最新版） / 任意具体版本号（如 `2.1.352`）。

流程：**请求官方分发站 `manifest.json` → 下载对应 `linux-arm64/claude` → SHA256 严格比对校验 → 自动备份当前版本到 `/opt/claude-backups/` → 原子替换**。校验失败自动丢弃损坏文件、绝不影响现有可用版本；「回滚上一版」可一键还原（最多保留 3 个历史版本）。

### 6. 安全护栏（Root 下的防变砖保护）
预置 `PreToolUse` Hook（`pa_safety_hook.py`），拦截：
- `rm -rf /` / 删 `/data` / 删 `/system` 等毁灭性删除；
- `mkfs.*` 格式化分区、`dd` 覆写块设备、`fastboot` 刷分区；
- 卸载/禁用 Android 系统核心组件（`systemui`、`settings`、`android`）或本工具自身；
- 删除 KernelSU/Magisk Root 组件或 Claude 本体。

---

## 📱 新机安装即用指南

1. 在已 Root（KernelSU / KernelSU Next / Magisk / APatch）的安卓手机上下载并安装 `PhoneAgent.apk`。
2. **授予 Root**：
   - **KernelSU 用户注意**：KernelSU 默认**没有授权弹窗**！请点 App 里的「在 KernelSU 中开启 Root 授权 ›」按钮跳转到 KernelSU 超级用户列表，找到 **手机 Claude Agent** 打开开关，然后返回（如仍提示未授权，彻底关闭 App 重开一次即可，因为 Android 进程在 fork 时确定了挂载命名空间）。
   - **Magisk 用户**：会弹出 Magisk 的授权对话框，点「允许」。
3. 回到 App，点击 **「初始化运行环境」**。首次初始化完全离线（解压内置 Linux rootfs 和 Claude 二进制，约 10–30 秒），完成后状态胶囊显示 `环境已就绪`。
4. 点右上角 **「接口」**：
   - 填入你的 `BASE_URL`（例如 `https://api.anthropic.com` 或你的中转站地址，填不填 `/v1` 都可以，内部会自动规范化）和 `API Key`。
   - 点击 **「从 BASE_URL 自动拉取可用模型」**，列表出来后直接点选一个支持看图的模型（例如 `claude-sonnet-4-6` / `claude-opus-4-6` 等视觉模型），保存。
5. 点右上角 **「悬浮窗」** 开启悬浮进度窗（自动通过 Root `appops` 授予悬浮窗权限）。
6. 在底部输入框输入任务（例如：`打开设置看看现在连接的 Wi-Fi 叫什么名字`），发送后切到任意界面观察悬浮窗的实时进度。在它运行时随时点击悬浮窗展开输入插话！

> **提示**：编程/看图任务建议使用支持图像输入的模型。如果用纯文本模型，它依然可以用 `phone ui` 和 `phone root` 读取界面控件树来操控手机，但直接看截图识物更直观。

---

## 🏗 项目目录结构

```
├── app/
│   ├── AndroidManifest.xml          # 应用清单（含隐藏输入法、Receiver、前台服务声明）
│   ├── src/com/phoneagent/app/       # Java 源码
│   │   ├── MainActivity.java        # 极简主界面（iOS / Miuix 皮肤、会话流、API 配置弹窗）
│   │   ├── OverlayService.java      # 悬浮窗（折叠/展开、步骤实时刷新、插话输入不抢焦点）
│   │   ├── CommandPanel.java        # / 斜杠命令汉化配置面板 + 自动拉取模型选择器
│   │   ├── ModelsFetcher.java       # 从 BASE_URL 拉取 /v1/models
│   │   ├── ClaudeSession.java       # Claude stream-json 会话客户端（TCP 连接桥）
│   │   ├── SessionHub.java          # 会话与配置状态中心（事件分发到 UI 与悬浮窗）
│   │   ├── EnvironmentManager.java  # 首次离线解压 rootfs、写入技能与安全 Hook
│   │   ├── VersionManager.java      # 官方 GCS manifest 查询、下载、SHA256 校验、备份与回滚
│   │   ├── RootBridge.java          # Java 层 Root `su` 执行器与本地资源流式 HTTP 服务
│   │   ├── PhoneImeService.java     # 隐形输入法（commitText 中文/Emoji 无键盘输入）
│   │   ├── BridgeReceiver.java      # 输入法切换提交广播接收器
│   │   └── Theme.java / Ui.java     # 皮肤引擎与设计组件工具
│   └── assets/
│       ├── CLAUDE.md                # 预置给 Claude 的手机操控指南
│       ├── phone_cli                # 注入到 chroot /usr/local/bin/phone 的操控脚本
│       ├── pa_bridge.py             # chroot 内 Claude stream-json 会话桥（支持 interrupt / set_model / slash）
│       └── pa_safety_hook.py        # PreToolUse 防变砖安全拦截脚本
├── native/
│   ├── rootd.c                      # 原生 C Root 守护进程（TCP 8765 + HTTP 8766）
│   └── bin/                         # 预编译参考二进制
└── scripts/
    ├── prepare_payload.py           # 下载官方 claude 二进制（SHA256 校验）并在线构建 Debian rootfs
    └── build_apk.py                 # 一键编译资源、Java、DEX、打包对齐签名 APK
```

---

## 🔧 从源码重新构建

### 方式一：在普通 Linux 电脑上构建
需要：Python 3、JDK 17+、Android SDK（含 `platforms;android-34` 与 `build-tools`）。Rootfs 打包如需解压 `.zst` 请安装 `zstd`。

```bash
# 1. 自动从官方源下载 claude (linux-arm64) 并校验 SHA256，同时在线拉取 deb 组装 Debian rootfs
python3 scripts/prepare_payload.py latest

# 2. 编译打包（自动使用 ANDROID_HOME 里的 aapt/d8/zipalign/apksigner；也可放在 Android proot 中运行）
export ANDROID_HOME=/path/to/android-sdk
python3 scripts/build_apk.py
# 产物输出在 dist/PhoneAgent.apk
```

### 方式二：在 Android 手机本机离线/在线构建（无需电脑）
APK 源码为零第三方依赖纯 Java，在 Termux proot Debian 中准备好 `openjdk-17-headless`、`aapt`、`d8`、`apksigner`、`zipalign`（Termux APT 源均有对应包：`openjdk-17`、`aapt`、`apksigner`、`d8`，解包到独立目录后设 `JAVA_HOME` 和 `PATH` 即可），用 `scripts/build_apk.py` 同样可完成构建。

---

## ⚠️ 注意事项与已知边界

- **SELinux 与 Root 隐藏模块**：在开启严格 Root 隐藏（如 KernelSU `umount modules` 或特定 `selinux_hide`）的设备上，**请确保把 PhoneAgent 加入 KernelSU 授权列表并选择不隐藏 su 的默认配置**，否则 Zygote 不会给该 App 暴露 `su`。
- **锁屏密码**：遇到图案/数字/指纹锁屏时，按安全策略不会尝试盲输密码，会提示你手动解锁。
- **支付与敏感页面**：建议不给 Claude 下达涉及转账、支付密码、短信验证码的指令；控屏过程中如果你自己正在操作手机，可通过「控制台 → 权限模式 → 标准确认/计划模式」减少自动动作。
- **签名**：仓库不提供作者的发布签名私钥。自行构建时脚本会生成 `debug.keystore` 自签；如果你从 Release 安装了预编译包，想换自己编译的包覆盖安装，需要先卸载旧包（注意备份应用内配置）。

## License
MIT License — 自由使用、修改与二次分发。`claude` 二进制版权归 Anthropic 所有，本项目仅作为运行宿主与自动化工具集成。
