"""Local MCP bridge for a user-authorized Clash Meta Root Android session."""

import json
import os
import re
import urllib.error
import urllib.request
from typing import Any, Literal

from mcp.server.fastmcp import FastMCP
from typing_extensions import NotRequired, TypedDict

mcp = FastMCP(
    "clash-meta-root",
    instructions="Manage one authorized Android device. Inspect status and configuration before editing.",
)


class NetworkPatch(TypedDict, total=False):
    enableVpn: bool
    bypassPrivateNetwork: bool
    dnsHijacking: bool
    allowBypass: bool
    allowIpv6: bool
    systemProxy: bool
    tunStackMode: Literal["system", "gvisor", "mixed", "mips"]
    accessControlMode: Literal["AcceptAll", "AcceptSelected", "DenySelected"]
    accessControlPackages: list[str]
    rootMode: bool
    rootTethering: bool
    rootHotspotLog: bool
    dynamicNotification: bool


class RoutingRule(TypedDict):
    type: Literal["App", "Domain", "DomainSuffix"]
    value: str
    target: str


class PortForward(TypedDict):
    network: list[Literal["tcp", "udp"]]
    address: str
    target: str
    proxy: NotRequired[str]


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


http = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def request(operation: str, **args: Any) -> Any:
    token = os.environ.get("CMFA_AGENT_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43}", token):
        raise RuntimeError("Set CMFA_AGENT_TOKEN to the token currently displayed in Clash.")
    port = int(os.environ.get("CMFA_AGENT_PORT", "18790"))
    if not 1 <= port <= 65535:
        raise ValueError("CMFA_AGENT_PORT must be between 1 and 65535.")
    data = json.dumps({"operation": operation, "args": args}).encode()
    if len(data) > 65_536:
        raise ValueError("The request exceeds the Android endpoint's 64 KiB limit.")
    message = urllib.request.Request(
        f"http://127.0.0.1:{port}/control",
        data=data,
        headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"},
    )
    try:
        with http.open(message, timeout=62) as response:
            payload = response.read(4 * 1024 * 1024 + 1)
            if len(payload) > 4 * 1024 * 1024:
                raise RuntimeError("Clash response exceeds 4 MiB.")
            return json.loads(payload)
    except urllib.error.HTTPError as exc:
        if exc.code == 403:
            raise RuntimeError("Clash rejected the token. Read the current token from the phone.") from exc
        try:
            error = json.loads(exc.read(4096)).get("error")
        except (ValueError, AttributeError):
            error = None
        raise RuntimeError(error or f"Clash returned HTTP {exc.code}.") from exc
    except (urllib.error.URLError, TimeoutError) as exc:
        raise RuntimeError("Clash is unreachable. Check the ADB forward and whether the app is in the foreground.") from exc


@mcp.tool()
def status() -> dict:
    """Read whether Clash is running, ready, sharing hotspot traffic, and its current mode."""
    return request("status")


@mcp.tool()
def network_get() -> dict:
    """Read saved Android VPN, Root, hotspot/USB and per-app access settings."""
    return request("network_get")


@mcp.tool()
def network_patch(changes: NetworkPatch) -> dict:
    """Patch selected Android network settings. Running Clash reconnects once for this batch."""
    return request("network_patch", **changes)


@mcp.tool()
def apps_list() -> list[dict]:
    """List installed packages with distinct Android UIDs and their labels for per-app routing."""
    return request("apps_list")


@mcp.tool()
def clash_start() -> dict:
    """Start Clash with the selected profile. Initial Android VPN/Root consent is on the phone."""
    return request("clash_start")


@mcp.tool()
def clash_stop() -> dict:
    """Stop Clash and remove its active Android VPN or Root routing session."""
    return request("clash_stop")


@mcp.tool()
def profiles_list() -> list[dict]:
    """List profile IDs, names, types and update metadata. Returns no subscription URLs."""
    return request("profiles_list")


@mcp.tool()
def profile_activate(id: str) -> dict:
    """Request activation of an existing imported profile by ID."""
    return request("profile_activate", id=id)


@mcp.tool()
def targets_list() -> list[str]:
    """List current routing targets, including configured groups, nodes, DIRECT and REJECT."""
    return request("targets_list")


@mcp.tool()
def group_get(group: str) -> dict:
    """Inspect a proxy group's available nodes, current choice and measured delays."""
    return request("group_get", group=group)


@mcp.tool()
def group_select(group: str, target: str) -> dict:
    """Switch a selectable proxy group to one of its existing targets."""
    return request("group_select", group=group, target=target)


@mcp.tool()
def group_healthcheck(group: str) -> dict:
    """Run the configured health check for a proxy group and refresh its delays."""
    return request("group_healthcheck", group=group)


@mcp.tool()
def core_get() -> dict:
    """Read saved Mihomo overrides and effective proxy listeners. Credentials are excluded."""
    return request("core_get")


@mcp.tool()
def core_patch(changes: dict[str, Any]) -> dict:
    """Merge Mihomo override keys, e.g. mixed-port, allow-lan, mode, dns, sniffing and tcp-concurrent.

    Use 0 to disable a proxy listener and null to inherit the profile's value for nullable keys.
    LAN access requires proxy authentication configured in the app.
    """
    return request("core_patch", **changes)


@mcp.tool()
def routing_get() -> list[dict]:
    """Read ordered App, Domain and DomainSuffix rules evaluated before profile rules."""
    return request("routing_get")


@mcp.tool()
def routing_set(rules: list[RoutingRule]) -> dict:
    """Replace the ordered custom rules. App rules require Android 10+ VPN mode and a distinct UID."""
    return request("routing_set", rules=rules)


@mcp.tool()
def forwards_get() -> list[dict]:
    """Read the saved Mihomo TCP/UDP forwarding override."""
    return request("forwards_get")


@mcp.tool()
def forwards_set(forwards: list[PortForward]) -> dict:
    """Replace TCP/UDP port forwards. Listen on 127.0.0.1 and supply an authorized host:port target."""
    return request("forwards_set", forwards=forwards)


@mcp.tool()
def hotspot_log() -> dict:
    """Read the optional in-memory hotspot destination log."""
    return request("hotspot_log")


@mcp.tool()
def sharing_status() -> dict:
    """List routed hotspot/USB interfaces, observed devices, saved policies, and available targets."""
    return request("sharing_status")


@mcp.tool()
def sharing_set_device(mac: str, target: str | None) -> dict:
    """Set a device's policy for new Rule-mode connections. Pass null to follow the profile."""
    return request("sharing_set_device", mac=mac, target=target)


@mcp.tool()
def sharing_test_start(mac: str, internet: bool = False) -> dict:
    """Start a temporary speed test for one IPv4 device. Open the returned URL on that device."""
    return request("sharing_test_start", mac=mac, internet=internet)


@mcp.tool()
def sharing_test_status() -> dict | None:
    """Read the current speed test and any measurements reported by the selected device."""
    return request("sharing_test_status")


@mcp.tool()
def sharing_test_stop() -> dict:
    """Close the temporary speed-test listener."""
    return request("sharing_test_stop")


if __name__ == "__main__":
    mcp.run(transport="stdio")
