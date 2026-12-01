# Clash Meta Root

Clash Meta for Android 的 Root 增强版，使用 Mihomo 内核，支持日常 VPN 模式和 Root 模式。项目基于 [MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)。

## 新增功能

| 功能 | 说明 |
| --- | --- |
| Root 透明代理 | 在有 Root 的设备上，通过独立 TUN 接管本机流量，使用 Mihomo 的规则、策略组和节点 |
| Wi-Fi 热点与 USB 共享 | 接管已识别的热点或 USB 网络共享接口，让连接设备使用 Clash 的规则和节点。支持 VPN 模式和 Root 模式 |
| Root 流量诊断 | 查看识别到的共享接口、路由出口、本机及热点规则命中数、Mihomo 收发包数 |

## 安装和使用

1. 在 [GitHub Releases](https://github.com/ins13014778/ClashMetaForAndroid/releases) 下载 ARM64 APK。应用包名为 `com.github.metacubex.clash.root`。
2. 导入并启用 Clash 配置。停止服务后，在 **设置 → 网络 → Root 设置** 按需开启透明代理和热点共享。
3. 启动 Clash 并在 Root 管理器授权。需要排查转发时，在同一页面打开 **Root 流量诊断**。

## 构建 ARM64 Release

安装 JDK 21、Go 1.26、Android SDK 35、NDK 29.0.14206865 和 CMake。按仓库 Release 工作流应用 `.github/patch` 下的 Go 补丁。

```bash
git submodule update --init --recursive
```

在项目根目录创建 `local.properties`。

```properties
sdk.dir=/path/to/android-sdk
custom.application.id=com.github.metacubex.clash.root
custom.application.label=Clash Meta Root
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
