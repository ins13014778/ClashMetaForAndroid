#!/system/bin/sh
# Read-only diagnostics. Print the egress interface, never source or destination IPs.
uid=$1
tun="cmf$uid"
if [ "$(id -u)" != 0 ]; then
    exit 1
fi
route=$(ip -4 route get 192.0.2.1 mark 0x10000000 2>/dev/null | awk '{for (i=1; i<NF; i++) if ($i=="dev") {print $(i+1); exit}}')
local_hits=$(iptables -w 1 -t mangle -nvxL "cmfa_o_$uid" 2>/dev/null | awk '$3=="MARK"{sum+=$1} END{print sum+0}')
share_hits=$(iptables -w 1 -nvxL "cmfa_f_$uid" 2>/dev/null | awk -v dev="$tun" '$3=="ACCEPT" && $7==dev{sum+=$1} END{print sum+0}')
printf 'tun=%s\nroute=%s\nlocal=%s\nshare=%s\n' "$tun" "$route" "$local_hits" "$share_hits"
for field in tx_packets rx_packets; do
    count=$(cat "/sys/class/net/$tun/statistics/$field" 2>/dev/null) || count=
    printf '%s=%s\n' "$field" "$count"
done
