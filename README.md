# Clash Meta Root

> v2.11.37.4 的发布 APK 缺少首页使用的 Data Binding 类，启动时会闪退。v2.11.37.5 源码在 Release 打包时检查这些类。已有安装需要用原签名的新版覆盖更新，独立修复版可与旧版并排安装。

Clash Meta for Android 的 Root 增强版，使用 Mihomo 内核，支持日常 VPN 模式和 Root 模式。项目基于 [MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)。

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
| 热点转发优化 | 根据接口地址变化刷新路由。网络稳定时减少对 Android 热点服务的轮询，日志按客户端和目标去重 |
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

## 分流与 MCP

- **设置 → 网络 → 应用与域名分流**。启动后可从现有节点及策略组选择目标。启用 Rule 模式后，自定义规则优先于订阅规则。Root 和热点支持域名分流。
- **设置 → 覆盖** 可更改 Mihomo 监听端口和局域网代理。**设置 → 网络 → MCP 智能体控制** 提供 Agent 接入。
- [MCP 接入、工具表和远程连接](tools/mcp/README.md)
- [开发维护 Skill](skills/clash-meta-root/SKILL.md)

## 构建 ARM64 Release

安装 JDK 21、Go 1.26、Android SDK 35、NDK 29.0.14206865 和 CMake。按仓库 Release 工作流应用 `.github/patch` 下的 Go 补丁。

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
