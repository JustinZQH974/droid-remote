# DroidRemote — 免 Root 安卓远程控制安卓工具

一套专为 **Android 手机远程控制另一台 Android 手机** 打造的完整开源方案（Kotlin + Jetpack Compose + 轻量 WebSocket 跨网中继）。同一份安装包（单 APK）同时内置 **控制端** 与 **被控端** 两种模式。

## 核心功能

- **跨网络异地远控 + 免服务器直连双模式**
  - **跨网中继模式（推荐）**：通过自建 `relay-server`（Node.js / Docker 一键部署），使用 **6 位设备码 + 连接密码 (PIN)** 即可在 4G/5G/不同 Wi-Fi 间跨网远控。
  - **免服务器直连模式**：被控手机内置轻量 WebSocket 服务端，在同一 Wi-Fi 或配合 **Tailscale / ZeroTier** 异地组网时，无需购买云服务器即可点对点直连。
- **实时同屏与手势模拟（免 Root）**
  - 基于 `MediaProjection` + `ImageReader` 捕获实时画面（支持 **流畅省流 / 均衡标准 / 高清高帧** 动态切换，内置 ACK 背压控流，弱网不积压延迟，横竖屏自动适配）。
  - 基于 `AccessibilityService` 归一化坐标注入手势：支持 **点击、长按、任意方向滑动翻页/解锁**。
- **一键远程打开软件 + 全局导航键**
  - 控制端底部点击 **「打开软件」** 即可拉取被控手机所有已安装应用（带应用图标与搜索框），点击任意应用即可在被控手机上立即启动。
  - 内置快捷系统按键：**返回、桌面、最近任务、下拉通知栏、一键锁屏**。

---

## 目录结构

```text
droid-remote/
├── android-app/                  # 原生 Android 客户端工程 (Kotlin + Jetpack Compose)
│   └── app/src/main/
│       ├── AndroidManifest.xml   # 录屏前台服务、无障碍与软件列表查询权限声明
│       └── java/com/droidremote/app/
│           ├── MainActivity.kt               # 应用入口与录屏/通知授权流程
│           ├── protocol/ProtocolModels.kt    # JSON 控制指令与二进制视频帧编解码
│           ├── network/HostTransport.kt      # 被控端通信层（跨网中继 + 本机直连服务端）
│           ├── network/ControllerClient.kt   # 控制端客户端与实时帧解码
│           ├── service/ScreenCaptureEngine.kt        # 兼容 Android 14+ 的屏幕捕获引擎
│           ├── service/RemoteAccessibilityService.kt # 免 Root 手势与系统按键注入服务
│           ├── service/HostForegroundService.kt      # 被控端常驻保活前台服务
│           ├── util/AppLauncherManager.kt            # 已安装软件列表提取与远程拉起
│           └── ui/                                   # Compose 主面板、同屏触控画布与应用抽屉
├── relay-server/                 # 跨网信令与二进制视频流中继服务器 (Node.js)
│   ├── server.js
│   ├── test-relay.js             # 端到端协议联调测试脚本
│   ├── Dockerfile
│   └── docker-compose.yml
└── .github/workflows/
    └── build-apk.yml             # GitHub Actions 云端免环境自动编译 APK
```

---

## 第一步：编译生成 APK 安装包

将编译出的同一个 APK 安装到你的两台 Android 手机上（最低支持 Android 8.0，完整适配至 Android 14/15）。

### 方式 A：使用 Android Studio 本地打包
1. 使用 **Android Studio (Ladybug / Koala 或更新版本)** 打开 `android-app` 目录。
2. 等待 Gradle 自动同步依赖完成。
3. 点击菜单 **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**，生成的安装包位于：
   `android-app/app/build/outputs/apk/debug/app-debug.apk`

### 方式 B：使用 GitHub Actions 云端免费打包（无需本地安装 Android SDK）
1. 将本项目上传到你的 GitHub 仓库（公开或私有均可）。
2. 打开仓库顶部的 **Actions** 标签页，运行 `Build DroidRemote APK` 工作流。
3. 编译完成后直接下载构建产物 `DroidRemote-debug-apk` 解压即可获得 `app-debug.apk`。

---

## 第二步：部署跨网中继服务器（或使用直连模式）

### 1. Docker 一键部署到云服务器（推荐跨网使用）
在任意拥有公网 IP 的轻量云服务器上执行：
```bash
cd relay-server
docker compose up -d
```
并在云服务器防火墙/安全组放行 `8787` TCP 端口。连接地址即为：`ws://你的云服务器公网IP:8787`（若配合 Nginx / Caddy 反代 HTTPS，则可使用加密的 `wss://你的域名`）。

### 2. 直接使用 Node.js 启动（适合电脑局域网联调或云服务器）
```bash
cd relay-server
npm install
PORT=8787 npm start
```

### 3. 完全免服务器（同 Wi-Fi 或 Tailscale 异地组网）
若不想部署服务器，可在两台手机上安装免费组网工具（如 Tailscale），在被控手机 App 中选择 **「本机免服务器直连」**，控制端直接输入被控手机显示的 `ws://100.x.y.z:8989` 即可跨网直连。

---

## 第三步：真机设置与使用（重要避坑提示）

1. **在被控手机上开启权限**：
   - 打开 `DroidRemote 远控`，切换到 **「作为被控手机」** 标签页。
   - 点击开启 **无障碍远程操控服务**。
     > **Android 13 / 14 / 15 重要提示**：通过 APK 直接安装的应用在开启无障碍时，系统若提示 **「受限制的设置 (Restricted setting)」** 导致开关置灰，请前往系统 **设置 -> 应用管理 -> DroidRemote 远控 -> 点击右上角 `⋮`（或滑到最底部）-> 点击「允许受限制的设置」**，返回即可正常开启无障碍服务！
   - 点击开启 **悬浮窗 / 后台拉起应用权限**（小米 HyperOS/MIUI 用户建议在应用详情中同时勾选「后台弹出界面」，确保锁屏/后台时可顺畅远程打开任意软件）。
   - 为避免被控手机息屏后杀后台，建议在系统电池设置中将本应用设为 **「无限制 / 允许后台高耗电」**。
2. **开始共享**：
   - 填写中继服务器地址与自定义 PIN 密码，点击 **「开启此手机远程被控共享」**，在系统录屏弹窗中点击「立即开始」（Android 14+ 若询问录制单个应用还是整个屏幕，请选择 **「整个屏幕」**）。
3. **在控制端手机上远程连接**：
   - 打开另一台手机上的 `DroidRemote 远控`，保持在 **「远程控制他机」** 标签页。
   - 输入相同的中继服务器地址、被控手机的 **6 位设备码** 与 **PIN 密码**，点击 **「立即连接远端手机」**。
   - 连接成功后即可实时查看屏幕并进行点击、长按、滑动，或点击底部 **「打开软件」** 抽屉直接启动对方手机上的任意应用！
