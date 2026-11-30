# CampusSplit（校园网分流防泄漏助手）

Android 上只能有一个 `VpnService`。CampusSplit 自己就是这个 VPN，并把 sing-box 的 `libbox` 嵌进来做 TUN / 代理内核。未写入规则的流量按你的默认策略走校园网或代理；标成「强制走代理」的流量在节点超时、断开或宕机时会被丢掉，不会悄悄改走直连。

界面是中文 Material 3，三个底栏：

- **首页**：启动 / 停止、运行状态、Wi-Fi 名称和本机 IP、节点 TCPing 延迟、今日校园直连次数和拦截回退次数，以及跳到系统「始终开启的 VPN」的说明。
- **分流规则**：在「强制走校园网」和「强制走代理（锁死）」之间切换。可以勾选已安装应用，管理域名 / URL / CIDR，一键填入可编辑的校园网预设（`*.edu.cn` 等），导入导出 JSON。
- **节点与日志**：SOCKS5、HTTP、Shadowsocks、VMess、VLESS、Trojan、WireGuard 表单，或粘贴订阅 / sing-box JSON。下面是最近连接：时间、来源应用、目标、命中类型（直连 / 代理 / 已拦截回退）。

校园网域名用系统 Wi-Fi / DHCP 的 DNS 解析，不使用 Fake-IP。勾选的校园应用会 `addDisallowedApplication`，绕过 TUN 走物理 Wi-Fi；域名和 IP 规则同时写进 sing-box。本应用自己的包名始终排除，避免回环。前台服务常驻通知里可以断开。改完规则后点「应用并重载内核」，在同一个 `VpnService` 里重载 sing-box，不必反复开关系统 VPN。

## 本地构建

需要 JDK 17 和 Android SDK 35（`platforms;android-35`、`build-tools;35.0.0`）。设置 `ANDROID_HOME`，或在仓库根目录写 `local.properties`：

```properties
sdk.dir=/path/to/android-sdk
```

然后：

```bash
chmod +x ./gradlew scripts/fetch-libbox.sh
./gradlew assembleDebug
./gradlew assembleRelease
```

`preBuild` 会调用 `scripts/fetch-libbox.sh`。Debug / Release APK 在：

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

没有配置签名密钥时，Release 使用仓库里的 `keystore/debug.keystore`。这是开发回退密钥，用来让重装保持同一签名，**不是**生产密钥，密码写在 `app/build.gradle.kts` 和下面的 `keytool` 命令里。

## libbox

已核对 [SagerNet/sing-box v1.14.6](https://github.com/SagerNet/sing-box/releases/tag/v1.14.6)（2026-11-27 的稳定版）：发布资产是 `SFA-*.apk`、桌面安装包和 `sing-box-*-android-*.tar.gz` 命令行包，**没有** `libbox.aar`。

因此脚本下载与 sing-box **1.14.6** 对应的 Android gomobile AAR，不把这个大约 115MB 的文件提交进 git：

```text
https://github.com/singbox-android/libbox/releases/download/1.14.6/libbox.aar
sha256 bac5c1d8e2f0c47cf3a9baa64250e8b5fd4a6075c0a41846df31006c1698ba95
```

下载结果放在 `app/libs/libbox.aar`（已 gitignore）。Kotlin 侧直接调用 `io.nekohasekai.libbox.*`（`Libbox.setup`、`CommandServer`、`PlatformInterface.openTun`）。

sing-box 1.14 已删除 WireGuard **outbound**。WireGuard 节点会写成 `endpoints` 里的 WireGuard endpoint（`system: false`），路由标签仍是 `proxy`。

## GitHub Actions 里的 APK

工作流：`.github/workflows/build-apk.yml`

- 推送到 `main`，或手动 `workflow_dispatch`：执行 `assembleRelease`，把 APK 传到该次运行的 **Artifacts**（名称 `campussplit-release`）。
- 推送标签 `v*`（例如 `v1.0.0`）：同样构建，并创建 **GitHub Release**，把 APK 挂在 Release 上。

Actions 页面：仓库的 Actions 标签。Release 页面：仓库的 Releases 标签。

## 换成你自己的签名

在本机生成密钥库（示例口令请换成你自己的）：

```bash
keytool -genkeypair -v \
  -keystore release.keystore \
  -alias campussplit \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass '你的库密码' -keypass '你的密钥密码' \
  -dname "CN=CampusSplit, OU=Dev, O=CampusSplit, L=Campus, ST=NA, C=CN"
```

把密钥库做成一行 Base64（macOS 用 `base64 -i release.keystore`，Linux 用 `base64 -w0 release.keystore`），然后在仓库的 GitHub Actions secrets 里添加这四个名字：

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | 密钥库文件的 Base64 |
| `KEYSTORE_PASSWORD` | 库密码 |
| `KEY_ALIAS` | 密钥别名，例如 `campussplit` |
| `KEY_PASSWORD` | 密钥密码 |

四个都配置后，`assembleRelease` 会用你的密钥签名。缺任何一个（或 `KEYSTORE_BASE64` 为空）时，仍回退到仓库里的开发密钥库，保证 CI 能签出 APK。不要把正式密钥库或这四个值提交进 git。

## 模块

单模块 `:app`，`applicationId` / 命名空间是 `app.campussplit`。`minSdk` 26，`targetSdk` / `compileSdk` 35。

```text
app/src/main/java/app/campussplit/
  core/     规则归一化、sing-box JSON、分享链接解析、TCPing
  data/     Room（应用、域名、节点、今日计数）和 DataStore（默认策略）
  vpn/      VpnService、libbox PlatformInterface、前台通知、网络信息
  ui/       三个中文页面
```
