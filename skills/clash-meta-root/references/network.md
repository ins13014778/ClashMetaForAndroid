# 代码路径与排障

| 路径 | 负责的行为 |
| --- | --- |
| `design/.../NetworkSettingsDesign.kt` | 编辑网络设置草稿以及应用按钮 |
| `app/.../NetworkChanges.kt` · `SettingsTransactions.kt` | 串行保存、重连、就绪判断和恢复 |
| `service/.../TunService.kt` · `clash/module/TunModule.kt` | Android VPN 建立、保护出站 socket、按连接查询 UID |
| `service/.../ClashService.kt` · `root/RootTunSession.kt` | Root 服务控制、TUN 文件描述符、清理 |
| `service/.../root/RootAccess.kt` | 开启和保存 Root 设置前的提权及 TUN 校验 |
| `app/src/main/root/open_tun.c` | Root TUN 打开与文件描述符传递 |
| `service/.../clash/module/NetworkObserveModule.kt` | 接收 Android 网络变化，选择 DNS 和记住当前可用的网络 |
| `service/src/main/assets/cmfa-root-routing.sh` | 安装和清理策略路由、刷新热点及 USB 接口 |
| `service/src/main/assets/cmfa-root-diagnose.sh` | 路由出口、规则命中计数和 TUN 收发 |
| `core/src/main/golang/native/config/custom_routing.go` | 将自定义规则放在订阅规则之前 |
| `core/src/main/golang/native/tun/hotspot_log.go` | 热点连接元数据的限长去重记录 |
| `app/.../AgentControl.kt` · `AgentCommands.kt` · `tools/mcp/server.py` | Android 回环授权、配置执行与 MCP stdio 传输 |

**路由定位顺序**

1. 确认激活配置与 Mihomo 模式，规则分流选 Rule。
2. 确认正确识别共享接口和地址段。检查客户端发流后共享规则计数，再检查 Root TUN 收发计数。
3. 对照 Mihomo 日志中的规则、策略组和出站节点，从手机和独立热点设备分别获取出口地址。
4. 热点连接没有手机应用 UID。Android 10+ VPN 模式可以查询本机连接归属，多个包共用 UID 时不能可靠地区分。
5. 域名规则依赖 DNS 映射、连接已知主机名或嗅探。用真实域名和首次新建连接验证。
6. 修改 IPv6、选定应用或 TUN 栈后验证新旧 IPv4/IPv6 流路由。真实连接、热点设备和 OEM Root 授权需要实体 Android 设备验证。

**Root 与切网回归**

1. 检查无 `su`、拒绝 Root、授权超时、TUN 打不开和授权成功。开启三个开关以及 MCP 保存都应遵循相同检查。用 `--probe` 验证 UID 0 和 TUN 能力，检查过程无需建立网卡或改路由。
2. 对照 `StatusProvider` 的 `rootRouting`、`sharing` 和 `rootFailure`。已保存的设置代表用户选择。只有 `RootTunSession` 完成文件描述符交接、加载内核与规则后才能显示就绪。
3. 热点接口优先使用 Android 的共享状态，缺失时以 netd 的转发规则辅助识别。入口按下游接口跳转，再执行 DNS 和代理标记。模拟只更换 5G/Wi-Fi 上游地址，确认既有下游规则保持。新增或移除热点及 USB 接口时确认规则和日志前缀同步。
4. 在连着 5G 时接入一个尚未验证的 Wi-Fi，检查优先使用已验证网络的 DNS。切断两条网络后检查旧 DNS 已清除。验证重新连回网络时新域名可解析。
5. 在真机分别测手机和热点客户端吞吐。使用同一节点、上游和目标，记录下行、上行、首包延迟、丢包与短时切网恢复。用多次测量的中位数比较。保留原 MTU 与 TCP 全局参数，直到测量能支持调整。

**修改约束**

- 避免直接改订阅文件。用覆盖层合并自定义规则和端口，切换订阅时让缺失的自定义规则目标失效，以保留订阅可加载性。
- Root 会话结束前验证规则拆除。用有权限的短命令安装路由，避免让代理主进程或 MCP 接口接收任意 Root 命令。
- MCP 端口保持在回环上，用户主动开启并生成会话令牌。局域网代理、共享转发和远程管理是独立入口。
