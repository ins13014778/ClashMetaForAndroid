# 使用 MCP 管理 Clash Meta Root

Python MCP 服务运行在 Agent 所在的电脑，通过 ADB 转发连到手机上的回环控制接口。手机上打开 **设置 → 网络 → MCP 智能体控制**，开启并复制令牌，保持 Clash 界面在前台。切到后台、关闭接口或退出应用会撤销这次连接，再次开启会生成新令牌。

## 连接

安装 Android Platform Tools 和 Python 3.10 以上。手机通过 USB 连接可信电脑并授权 USB 调试。

```bash
adb devices
adb forward tcp:18790 tcp:18790
python -m pip install -r tools/mcp/requirements.txt
```

如连接了多个设备，用 `adb -s <设备序列号> forward tcp:18790 tcp:18790` 选定那一台。如果电脑端口已占用，转发另一个电脑端口，并设置 `CMFA_AGENT_PORT`。

在 MCP 客户端添加 stdio 服务。将路径替换为本仓库的实际绝对路径。通过客户端的环境变量或秘密配置提供 `CMFA_AGENT_TOKEN`。

```json
{
  "mcpServers": {
    "clash-meta-root": {
      "command": "python",
      "args": ["/path/to/ClashMetaForAndroid/tools/mcp/server.py"],
      "env": {
        "CMFA_AGENT_TOKEN": "<手机当前显示的令牌>",
        "CMFA_AGENT_PORT": "18790"
      }
    }
  }
}
```

## 工具

| 工具 | 功能和参数 |
| --- | --- |
| `status` · `clash_start` · `clash_stop` | 查询运行、就绪、分享状态，启动和停止 |
| `network_get` · `network_patch` | 读取或成组更改 VPN、Root、热点/USB、DNS 劫持、IPv6、系统代理、TUN 栈、应用访问列表等。运行时自动重连 |
| `apps_list` | 查询可用于分流的独立 UID 应用及包名 |
| `profiles_list` · `profile_activate` | 查看配置摘要、选择已有配置 ID |
| `targets_list` · `group_get` · `group_select` · `group_healthcheck` | 检索节点与组、选节点及刷新延迟 |
| `core_get` · `core_patch` | 查看覆盖值和生效的监听端口，设置监听端口、局域网代理、DNS、模式、主机映射、嗅探、日志级别等 |
| `routing_get` · `routing_set` | 按顺序读取或替换应用、精确域名和域名后缀规则 |
| `forwards_get` · `forwards_set` | 读取或替换 Mihomo TCP/UDP 端口转发，监听地址为 `127.0.0.1:端口` |
| `sharing_status` | 查看当前接管的接口、设备地址、MAC、已保存分流和可选目标 |
| `sharing_set_device` | 为在线设备指定规则模式的节点或策略组，`target: null` 恢复跟随配置 |
| `sharing_test_start` | 为选定设备开启 3 分钟测速会话，由该设备打开返回的 URL。可选 Cloudflare 实测 |
| `sharing_test_status` · `sharing_test_stop` | 读取测速结果或关闭临时监听 |
| `hotspot_log` | 读取此前主动开启的热点连接日志 |

例如用 `network_patch` 的 `changes` 一次提交 `{"rootMode":true,"rootTethering":true}`。保存前会验证 Root 授权和 TUN。初次 Root 授权、Android VPN 授权在手机上完成。`status` 返回 `rootRouting`、`hotspotSharing`、`hotspotRecording` 和 `rootFailure`，可据此检查实际启动结果。

用 `core_patch` 的 `changes` 提交 `{"mixed-port":7890,"mode":"rule"}`，再用 `core_get` 确认生效端口。端口值 `0` 禁用监听，`null` 恢复继承配置。开启 Mihomo 的 `allow-lan` 前先在应用的覆盖设置中配置代理认证。控制器地址、凭据和原始订阅内容由手机界面管理。

`routing_set` 示例。目标从 `targets_list` 选择，不带通配符的域名后缀会同时匹配根域和子域。

```json
{
  "rules": [
    {"type": "App", "value": "org.mozilla.firefox", "target": "DIRECT"},
    {"type": "DomainSuffix", "value": "example.org", "target": "节点选择"}
  ]
}
```

按 App 分流需要 Android 10 以上和系统 VPN，只能匹配进入 VPN 且可识别归属的本机流量。Root 与热点流量可按域名分流。规则顺序从上到下，生效模式为 Rule。

## 端口转发和远程连接

`forwards_set` 示例把手机回环 TCP 端口转发到设备可访问的目标。此设置会替换覆盖层的整个转发列表。可设置 `proxy` 指定 Mihomo 节点或策略组。

```json
{
  "forwards": [
    {"network": ["tcp"], "address": "127.0.0.1:18880", "target": "192.168.1.10:8080"}
  ]
}
```

从连接手机的电脑访问该转发端口时，可用 `adb forward tcp:18880 tcp:18880`。异地 Agent 可通过自己控制的 SSH 或私有组网访问连接手机的电脑，然后在该电脑上运行 MCP stdio 服务。例如在 Agent 支持的 stdio 命令中用 `ssh` 启动远程 Python 服务，令牌在连接手机的电脑上配置。公网中继和反向隧道由自己的 SSH 或私有组网提供。

关闭手机上的 MCP 控制后，可用 `adb forward --remove tcp:18790` 清理电脑端映射。
