#!/usr/bin/env python3
"""Regression for hotspot/USB topology updates without Root or kernel network changes."""

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time

ROUTING = Path(__file__).resolve().parents[2] / "service/src/main/assets/cmfa-root-routing.sh"

MOCK = r"""
import json, os, sys
from pathlib import Path
name = Path(sys.argv[0]).name
args = sys.argv[1:]
folder = Path(os.environ["CMFA_TEST_DIR"])
state = json.loads((folder / "state").read_text())
with (folder / "trace").open("a") as trace:
    print(state["phase"], name, *args, file=trace)
if name == "id":
    print(0)
elif name == "sleep":
    os.execv("/bin/sleep", ["sleep", *args])
elif name == "settings":
    setting = folder / "tether_offload_disabled"
    if args[0] == "get":
        print(setting.read_text() if setting.is_file() else "null")
    elif args[0] == "put":
        setting.write_text(args[-1])
    elif args[0] == "delete":
        setting.unlink(missing_ok=True)
elif name == "dumpsys":
    print("Tethering")
    print("wlan1 - TetheredState - lastError = 0")
elif name == "ip":
    if args == ["-o", "addr", "show"]:
        print("1: lo inet 127.0.0.1/8 scope host lo")
        print("2: rmnet0 inet", state["up"], "scope global rmnet0")
        print("3: wlan1 inet 192.168.43.1/24 scope global wlan1")
        print("3: wlan1 inet6 fd12:34::1/64 scope global")
        if state["usb"]:
            print("4: rndis0@if18 inet 192.168.44.1/24 scope global rndis0")
    elif args == ["-o", "neigh", "show"]:
        print(state["peer"], "dev wlan1 lladdr a2:11:22:33:44:55 STALE")
        print("fd12:34::f dev wlan1 lladdr a2:11:22:33:44:55 REACHABLE")
        print("100.64.0.11 dev rmnet0 lladdr 46:21:22:23:24:25 REACHABLE")
        print("192.168.43.21 dev wlan1 lladdr a2:11:22:33:44:11 FAILED")
    elif args[:3] == ["-4", "route", "get"]:
        print("192.0.2.1 dev cmf10000 table 160010000")
"""


def wait_for(check, message, timeout=15):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if check():
            return
        time.sleep(0.03)
    raise AssertionError(message)


def run(ipv6):
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        binaries = folder / "bin"
        binaries.mkdir()
        for name in ("id", "ip", "iptables", "ip6tables", "dumpsys", "settings", "sleep"):
            tool = binaries / name
            tool.write_text(f"#!{sys.executable}\n{MOCK}")
            tool.chmod(0o755)

        status = folder / "downstreams"
        events = status.with_suffix(".events")
        peers = status.with_suffix(".peers")
        prefixes = status.with_suffix(".prefixes")
        trace = folder / "trace"
        output, errors = folder / "output", folder / "errors"
        for file in (status, peers, prefixes, trace):
            file.touch()

        def state(phase, up="100.64.0.5/24", usb=False, peer="192.168.43.20"):
            temporary = folder / "state.next"
            temporary.write_text(json.dumps(dict(phase=phase, up=up, usb=usb, peer=peer)))
            temporary.replace(folder / "state")

        def seen(phase, match):
            return [line for line in trace.read_text().splitlines()
                    if line.startswith(phase + " ") and match in line]

        state("start")
        env = dict(os.environ, PATH=f"{binaries}:{os.environ['PATH']}", CMFA_TEST_DIR=tmp)
        with output.open("w") as stdout, errors.open("w") as stderr:
            process = subprocess.Popen(
                ["/bin/sh", str(ROUTING), "/bin/true", "cmf10000", "test", "10000", "1", "1", str(ipv6),
                 "172.28.227.1/30", "fd31:141e:5bb4::1/126", "172.28.227.2", "fd31:141e:5bb4::2", str(status)],
                stdin=subprocess.PIPE, stdout=stdout, stderr=stderr, text=True, env=env,
            )
            try:
                def send(value):
                    process.stdin.write(value + "\n")
                    process.stdin.flush()

                send("START")
                wait_for(lambda: "READY\n" in output.read_text() or process.poll() is not None,
                         "Missing READY")
                assert process.poll() is None, errors.read_text()
                assert status.read_text().split() == ["wlan1"]
                assert "PEER wlan1 192.168.43.20 a2:11:22:33:44:55" in peers.read_text()
                assert "rmnet0" not in peers.read_text() and "192.168.43.21" not in peers.read_text()
                assert ("fd12:34::1/64" in prefixes.read_text()) == bool(ipv6)
                wait_for(lambda: seen("start", "sleep 3"), "Monitor did not start")

                state("usb", usb=True)
                events.write_text("wlan1\nrndis0\nlo\nnot an interface")
                send("TOPOLOGY")
                wait_for(lambda: sorted(status.read_text().split()) == ["rndis0", "wlan1"],
                         "Framework event did not wake sharing monitor", timeout=2.8)
                assert seen("usb", "ip -4 rule add pref 1100 iif rndis0")
                assert not seen("usb", "dumpsys")
                assert not seen("usb", " -F cmfa_") and not seen("usb", " -D cmfa_")
                assert not seen("usb", "iif wlan1")

                state("uplink", up="100.64.0.8/24", usb=True, peer="192.168.43.26")
                send("TOPOLOGY")
                wait_for(lambda: "PEER wlan1 192.168.43.26 " in peers.read_text(), "Changed client IP not detected")
                assert "192.168.43.20" not in peers.read_text()
                assert not seen("uplink", " -F cmfa_") and not seen("uplink", "rule add pref 1100")

                state("unplug")
                events.write_text("wlan1")
                send("TOPOLOGY")
                wait_for(lambda: status.read_text().split() == ["wlan1"], "USB interface not removed")
                assert seen("unplug", "ip -4 rule del pref 1100 iif rndis0")
                assert not seen("unplug", " -F cmfa_") and not seen("unplug", "iif wlan1")

                state("hotspot-off")
                events.write_text("")
                send("TOPOLOGY")
                wait_for(lambda: not status.read_text().strip(), "Empty framework snapshot was ignored")
                wait_for(lambda: peers.read_text() == "V1\nEND\n", "Stale peer after disabling hotspot")
                assert not seen("hotspot-off", "dumpsys")
            finally:
                process.stdin.close()
                try:
                    process.wait(timeout=12)
                except subprocess.TimeoutExpired:
                    process.terminate()
                    process.wait(timeout=5)
                    raise
        assert process.returncode == 0, errors.read_text()
        assert not status.read_text() and not peers.read_text() and not prefixes.read_text()
        assert "settings delete global tether_offload_disabled" in trace.read_text()


if __name__ == "__main__":
    for ipv6 in (0, 1):
        run(ipv6)
    print("Sharing routing passed with IPv6 disabled and enabled.")
