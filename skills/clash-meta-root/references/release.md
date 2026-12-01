# 构建与发布

1. 按仓库 README 安装 JDK、Go、SDK 平台 36、NDK 和 CMake，初始化 Mihomo 子模块，应用 GitHub 工作流使用的 Go 补丁。
2. 确认当前覆盖更新的包名、关闭版本后缀、使用 Meta Release。v2.11.37.5 起的 Recovery 包名为 `com.github.metacubex.clash.root.recovery`。检查 `versionName` 和 `versionCode` 都已递增。把签名密钥放在有备份的私有位置，续发版本先核对旧 APK 的签名摘要。
3. 运行 Git diff 检查、修改范围内的测试及 Android Release 构建。保留全部 KAPT 任务，确认 `verifyMetaReleaseLauncherBindings` 执行。修改 native 方法后重新构建 Go 核心与 JNI 桥。拆分构建阶段时，核对 APK 中的 Root 小程序、路由脚本、测速页与源码对应。
4. 使用 `aapt dump badging` 验证包名、版本和 ABI。用 `apksigner verify --print-certs` 对比上一个用户版 Release 的签名摘要。发布前用 `zipalign -c` 和 APK ZIP 检查确认产物可读。
5. Fast-forward 推送用户仓库的分支后，以确切的源代码提交作为 Release 目标。发布正式版时确保 GitHub 不把它标成草稿或预发布。
6. 读回 GitHub 版本、资产名、尺寸和 SHA-256，与本地文件核对。Recovery 附件沿用 `ClashMeta-Root-Recovery-v<版本>-arm64-release.apk`，从已安装版本实测应用内更新入口和覆盖安装。

安装器版本与签名错误应优先核对版本后缀、Android 包名和证书。若仍失败，用设备的 `adb install -r` 取得具体错误字段。

## 已确认可用的 Recovery 基线

维护者于 2026 年 12 月 1 日确认小米 15／Android 17 上 v2.11.37.7 可用。后续版本回归应以此 Release 和对应源码为基线。

| 项目 | 值 |
| --- | --- |
| 版本 | v2.11.37.7 · versionCode `211044` |
| 应用包名 | `com.github.metacubex.clash.root.recovery` |
| APK | `ClashMeta-Root-Recovery-v2.11.37.7-arm64-release.apk` |
| 签名证书 SHA-256 | `b454e2b77487976a51710e283edb0d8f3dcda7fef65c8247ed4b3d10724d72e6` |
| APK SHA-256 | `938b3b7ce81bd806650d005b908ec67f21e419e57431031dffdc416b3018fc11` |
| 源码提交 | `db79a0811d7f1c1aee6213c825144fda2a7a3b76` |
| 密钥别名 | `cmfa-recovery` |

[GitHub Release](https://github.com/ins13014778/ClashMetaForAndroid/releases/tag/v2.11.37.7) · [公开签名证书](recovery-cert.pem)

## 恢复原签名

1. 找到私下保存的 `ClashMetaRoot-Recovery-signing-backup.zip`，解压得到加密的 PKCS#12 文件 `recovery.p12`。从维护者的密码管理器取出单独保管的解锁密码。
2. 用 `keytool -list -storetype PKCS12 -keystore /path/to/recovery.p12 -alias cmfa-recovery` 检查私钥条目并比对签名证书 SHA-256。使用交互提示输入密码，避免在终端历史中留下密码。
3. 在本机的私有签名配置中设置 `keystore.path` 与 `key.alias`，用相同密码填写 `keystore.password` 和 `key.password`。私钥、密码和本机签名配置应在仓库之外分开保管。
4. 签出 APK 后用 `apksigner verify --print-certs` 比对上表的证书指纹。若本机密钥丢失，先恢复备份再继续发布，避免已安装的 Recovery 用户无法覆盖更新。
