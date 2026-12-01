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
| `service/.../root/TetheringWatcher.kt` | Android 16+ 框架事件、接口快照和旧系统回退 |
| `service/.../root/SharingPeers.kt` · `SharingRuntime.kt` | 校验下游邻居、MAC 绑定、路由热更新和测速会话 |
| `core/src/main/golang/native/tun/shared_device.go` | 仅给 Root TUN 的已分配设备匹配策略。按 Mihomo 规则模式运行 |
| `service/.../root/SharingSpeedServer.kt` · `service/src/main/assets/cmfa-sharing-test.html` | 绑定选定设备的临时测速服务、客户端结果 |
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
3. API 36 开始使用 `TetheringManager` 事件。未收到首次事件、旧系统或注册失败时使用 Root 探测。收到空列表后撤销共享规则。运行 `python3 tools/tests/check_sharing_routing.py`，模拟 USB 插拔、地址变化、空列表和退出，验证无关链和接口不改写。
4. 在连着 5G 时接入一个尚未验证的 Wi-Fi，检查优先使用已验证网络的 DNS。切断两条网络后检查旧 DNS 已清除。验证重新连回网络时新域名可解析。
5. 在真机分别测手机和热点客户端吞吐。使用同一节点、上游和目标，记录下行、上行、首包延迟、丢包与短时切网恢复。用多次测量的中位数比较。保留原 MTU 与 TCP 全局参数，直到测量能支持调整。

**设备分流与测速**

1. 用 `ip -o addr show` 和 `ip -o neigh show` 的同一轮快照确认接口、地址和 MAC。屏蔽上游、失效邻居、手机自身地址以及存在归属冲突的 IP。设备发流后才会出现在邻居表中，地址变化后等待下一轮刷新。
2. 在规则模式下分别给两个客户端设置不同策略。验证两个新连接的公网出口和 Mihomo 日志，再换 IP、切换订阅和发 UDP。分配目标不存在或不支持 UDP 时走拒绝策略。已有流由 Mihomo 继续处理。验证手机本机和 VPN 应用规则仍能独立运行。
3. 测速页只监听指定下游 IPv4 网关和系统分配的端口，并核对所选客户端 IP 及随机地址。会话 3 分钟后结束，接口或客户端变化时也会关闭。公网流量由浏览器直接向 Cloudflare 发送，记录的公网出口属于客户端本次连接。
4. 小米 15 / Android 17 实测时分别用 Wi-Fi 热点和 USB，记录同一节点、AP 频段、上游、芯片温度和短时切网表现。对照仅局域网和公网两组结果。用当前版本设置跑出基线后，再对比 MTU 或 TUN 栈变化。

**修改约束**

- 避免直接改订阅文件。用覆盖层合并自定义规则和端口，切换订阅时让缺失的自定义规则目标失效，以保留订阅可加载性。
- Root 会话结束前验证规则拆除。用有权限的短命令安装路由，避免让代理主进程或 MCP 接口接收任意 Root 命令。
- MCP 端口保持在回环上，用户主动开启并生成会话令牌。局域网代理、共享转发和远程管理是独立入口。
