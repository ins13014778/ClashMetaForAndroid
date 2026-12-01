---
name: clash-meta-root
description: 维护 Clash Meta Root Android 分支，包括 Root TUN、本机透明代理、Wi-Fi 热点和 USB 自动接管、每设备分流与实测诊断、运行时设置、应用与域名规则、MCP 控制，以及 ARM64 Release 构建和发布。
---

# 维护 Clash Meta Root

1. 确认当前分支和目标仓库。用户版在 `ins13014778/ClashMetaForAndroid` 的 `clash-meta-root` 分支。从已发布的提交追踪改动与 APK 的对应关系。
2. 按 [代码路径与排障](references/network.md) 追踪配置从界面、Android 服务到 JNI 和 Mihomo 的变化。区分 VPN、本机 Root 和共享流量三条路径。
3. 修改 Android 网络设置时复用 `SettingsTransactions` 和 `NetworkChanges`。Root 开关和保存都走 `RootAccess`。修改 Mihomo 覆盖项时复用 `ProxyConfiguration`，等待内核加载结果和端口绑定，失败时恢复旧配置。
4. 修改共享路由时覆盖热点先开、Clash 先开、USB 重连和出口切换。安卓事件报告的空列表表示共享接口已关闭。仅调整变动的下游接口。结束服务时只清理本项目创建的路由和规则。
5. 同时检查设备 MAC、邻居 IP 和 Mihomo 新连接的出站。客户端测速从设备浏览器发起。分别记录局域网吞吐、节点出口和公网延迟。
6. 按 [构建与发布](references/release.md) 验证签名、包名、版本、ABI 和 GitHub Release 附件。记录真机反馈的范围。以 v2.11.37.7 为当前可用基线，维护者已在小米 15／Android 17 上确认可用。续发时按发布文档恢复原 Recovery 签名并比对公开指纹。

修改 agent 工具时同步更新 Android 参数检查、Python 工具类型及 [接入文档](../../tools/mcp/README.md)。从 JSON-RPC 工具发现一路验证到设备结果。
