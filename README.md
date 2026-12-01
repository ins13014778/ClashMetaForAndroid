# Clash Meta Root

> v2.11.37.4 的发布 APK 缺少首页使用的 Data Binding 类，启动时会闪退。v2.11.37.5 源码在 Release 打包时检查这些类。已有安装需要用原签名的新版覆盖更新，独立修复版可与旧版并排安装。

Clash Meta for Android 的 Root 增强版，使用 Mihomo 内核，支持日常 VPN 模式和 Root 模式。项目基于 [MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)。

## v2.11.37.7 更新记录

仓库维护者已于 2026 年 12 月 1 日确认此版可在小米 15／Android 17 上正常使用。

- **共享自动接管**。Clash 开启 Root 共享后，自动识别 Wi-Fi 热点和 USB 网络共享。Android 16 及更新版本优先使用系统事件，旧系统或事件接口不可用时定时检测。单个接口插拔只更新它的转发规则，5G/Wi-Fi 出口变化时保留已安装的下游规则。
- **每设备分流**。进入 **设置 → 网络 → Root 设置 → 共享网络**，选共享设备后分配节点、策略组、直连或拒绝。按设备 MAC 保存，重新发现设备时跟进 IP 变更。规则模式下立即影响新建连接。
- **实测诊断**。在共享设备的浏览器里测手机到设备的延迟、上下行，也可加测该设备经共享网络到 Cloudflare 的延迟、上下行和公网出口 IP。
- MCP 新增共享状态、设备分流和测速会话工具。ARM64 Recovery 版沿用上版包名和签名。

## v2.11.37.6 更新记录

- Root 透明代理、热点及 USB 共享、热点日志开启前会校验实际 Root 授权和 TUN。应用设置和 MCP 同样遵循权限检查。权限被拒绝时会提示原因。
- 网络页显示 Root 路由与共享的实际运行状态。热点日志仅在启用记录且共享服务就绪时读取。
- 热点规则按共享接口和下游地址更新。5G、Wi-Fi 上游地址变化时保留已生效的共享规则。共享分流只匹配下游入口，减少上游收包时遍历的规则。
- 切网时优先采用已验证网络的 DNS，断网后清除失效的系统 DNS。仅保存当前模式用不到的设置时保留现有连接。
- ARM64 Recovery APK 与 v2.11.37.5 Recovery 使用同一包名和签名，支持覆盖安装。应用内更新识别对应的 Recovery 附件。

## 新增功能

| 功能 | 说明 |
| --- | --- |
| Root 透明代理 | 在有 Root 的设备上，通过独立 TUN 接管本机流量，使用 Mihomo 的规则、策略组和节点 |
| Wi-Fi 热点与 USB 共享 | 接管已识别的热点或 USB 网络共享接口，让连接设备使用 Clash 的规则和节点。支持 VPN 模式和 Root 模式 |
| Root 流量诊断 | 查看识别到的共享接口、路由出口、本机及热点规则命中数、Mihomo 收发包数 |
| 热点连接日志 | 可选记录客户端内网 IP、目的域名或 IP、端口及协议。在本机内存保留最近 128 条记录，停止服务后清空 |
| 热点转发优化 | 优先监听 Android 共享状态事件。仅调整变动接口和它的地址规则 |
| 每设备分流 | 按设备 MAC 保存节点或策略组。在规则模式下对新连接生效 |
| 共享实测 | 由选中的共享设备测试本地链路，以及可选的 Cloudflare 公网链路 |
| GitHub 更新 | 在设置里检查本仓库的最新 Release，并下载匹配的 ARM64 APK |
| 运行中修改网络设置 | 编辑 VPN、Root、热点和应用访问设置后点 **应用更改**。改动影响当前隧道时自动短暂重连 |
| 应用与域名分流 | 自定义应用包、精确域名或域名后缀，并选择节点、策略组或直连。应用分流支持 Android 10+ 的系统 VPN |
| MCP 智能体控制 | 通过验证令牌的回环接口管理网络设置、热点/USB、规则、节点、配置摘要、监听端口和 TCP/UDP 转发 |

## 安装和使用

1. 在 [GitHub Releases](https://github.com/ins13014778/ClashMetaForAndroid/releases) 下载 ARM64 Recovery APK，包名为 `com.github.metacubex.clash.root.recovery`。
2. 导入并启用 Clash 配置。在 **设置 → 网络 → Root 设置** 确认 Root 校验，按需开启透明代理和热点共享，然后点 **应用更改**。系统出现提示时，在 Root 管理器里授权。
3. 启动 Clash。查看同页的运行状态和 **Root 流量诊断**，确认需要的功能已经就绪。
4. 要记录热点访问，开启 **记录热点访问** 并应用设置。在同一页面打开 **热点连接日志**。能识别的域名会显示域名，其余连接显示目标 IP。日志仅涵盖进入 Root TUN 的连接。
5. 打开 **设置 → 检查 GitHub 更新**。发现新版本后可跳转下载，安装由 Android 确认。覆盖更新需要相同的签名证书。

## 共享网络测速

1. 打开热点或 USB 网络共享，让目标设备连上并访问网页。手机里进入 **设置 → 网络 → Root 设置 → 共享网络**，刷新后选中它。
2. 选 **实测诊断 → 局域网**，或加测公网。用这台共享设备的浏览器打开 3 分钟有效的链接，点 **开始测速**。若设备有蜂窝数据、其他 Wi-Fi 或 VPN，测试时只保留与手机的共享连接。
3. **局域网** 结果反映手机到设备的链路。**Cloudflare** 结果还包含上游网络、选定节点和测试站点的影响。测试有传输上限。在同一台设备、同一节点和同一地点重复测试，比较中位数。

设备分流优先于配置文件中的域名和其他规则。选择 **跟随配置** 可恢复常规分流。已建立的连接保留原出站。若策略目标已移除，或它无法转发该连接的 UDP，规则模式会拒绝对应流量。设备使用随机 MAC 时，以连接到当前热点的 MAC 为准。

## 分流与 MCP

- **设置 → 网络 → 应用与域名分流**。启动后可从现有节点及策略组选择目标。启用 Rule 模式后，自定义规则优先于订阅规则。Root 和热点支持域名分流。
- **设置 → 覆盖** 可更改 Mihomo 监听端口和局域网代理。**设置 → 网络 → MCP 智能体控制** 提供 Agent 接入。
- [MCP 接入、工具表和远程连接](tools/mcp/README.md)
- [开发维护 Skill](skills/clash-meta-root/SKILL.md)

## 正式版签名与覆盖更新

| 项目 | 值 |
| --- | --- |
| 版本 | v2.11.37.7 · versionCode `211044` |
| 应用包名 | `com.github.metacubex.clash.root.recovery` |
| APK | `ClashMeta-Root-Recovery-v2.11.37.7-arm64-release.apk` |
| 签名证书 SHA-256 | `b454e2b77487976a51710e283edb0d8f3dcda7fef65c8247ed4b3d10724d72e6` |
| APK SHA-256 | `938b3b7ce81bd806650d005b908ec67f21e419e57431031dffdc416b3018fc11` |

此版与 v2.11.37.6 Recovery 使用同一签名。用 `apksigner verify --print-certs <APK>` 核对签名证书指纹，用 `sha256sum <APK>` 核对下载文件。续签使用原 Recovery 私钥。开发维护文档记录了加密签名备份的恢复方法。

[正式版下载](https://github.com/ins13014778/ClashMetaForAndroid/releases/tag/v2.11.37.7) · [公开签名证书](skills/clash-meta-root/references/recovery-cert.pem) · [签名恢复说明](skills/clash-meta-root/references/release.md#恢复原签名)

## 构建 ARM64 Release

安装 JDK 21、Go 1.26、Android SDK 平台 36、NDK 29.0.14206865 和 CMake。按仓库 Release 工作流应用 `.github/patch` 下的 Go 补丁。

```bash
git submodule update --init --recursive
```

在项目根目录创建 `local.properties`。

```properties
sdk.dir=/path/to/android-sdk
custom.application.id=com.github.metacubex.clash.root.recovery
custom.application.label=Clash Meta Root Recovery
remove.suffix=true
release.minify=false
```

将构建机的公开 CA 证书包放到 `core/src/foss/golang/clash/component/ca/ca-certificates.crt`。发布构建使用自己的 `signing.properties`，其中包含 `keystore.path`、`keystore.password`、`key.alias` 和 `key.password`。

```bash
./gradlew :app:assembleMetaRelease \
  -Pandroid.injected.build.abi=arm64-v8a \
  -Pandroid.injected.build.only.target.abi=true \
  -Pandroid.injected.testOnly=false \
  -x :core:externalGolangBuildAlphaReleaseArm64V8a
```

代码遵循 [GPL-3.0](LICENSE)。
