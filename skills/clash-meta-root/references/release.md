# 构建与发布

1. 按仓库 README 安装 JDK、Go、SDK 平台 36、NDK 和 CMake，初始化 Mihomo 子模块，应用 GitHub 工作流使用的 Go 补丁。
2. 确认当前覆盖更新的包名、关闭版本后缀、使用 Meta Release。v2.11.37.5 起的 Recovery 包名为 `com.github.metacubex.clash.root.recovery`。检查 `versionName` 和 `versionCode` 都已递增。把签名密钥放在有备份的私有位置，续发版本先核对旧 APK 的签名摘要。
3. 运行 Git diff 检查、修改范围内的测试及 Android Release 构建。保留全部 KAPT 任务，确认 `verifyMetaReleaseLauncherBindings` 执行。修改 native 方法后重新构建 Go 核心与 JNI 桥。拆分构建阶段时，核对 APK 中的 Root 小程序、路由脚本、测速页与源码对应。
4. 使用 `aapt dump badging` 验证包名、版本和 ABI。用 `apksigner verify --print-certs` 对比上一个用户版 Release 的签名摘要。发布前用 `zipalign -c` 和 APK ZIP 检查确认产物可读。
5. Fast-forward 推送用户仓库的分支后，以确切的源代码提交作为 Release 目标。发布正式版时确保 GitHub 不把它标成草稿或预发布。
6. 读回 GitHub 版本、资产名、尺寸和 SHA-256，与本地文件核对。Recovery 附件沿用 `ClashMeta-Root-Recovery-v<版本>-arm64-release.apk`，从已安装版本实测应用内更新入口和覆盖安装。

安装器版本与签名错误应优先核对版本后缀、Android 包名和证书。若仍失败，用设备的 `adb install -r` 取得具体错误字段。
