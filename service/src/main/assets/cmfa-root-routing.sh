#!/system/bin/sh
# Owned by one CMFA service session. The app keeps stdin open while the session runs.
set -eu
helper=$1
tun=$2
socket=$3
uid=$4
capture=$5
share=$6
ipv6=$7
v4=$8
v6=$9
shift 9
dns4=$1
dns6=$2
status_file=$3
prefix_file="${status_file}.prefixes"
event_file="${status_file}.events"
peer_file="${status_file}.peers"

mark_value=0x10000000
mark="$mark_value/$mark_value"
route_table=$((160000000 + uid))
tether_table=$((170000000 + uid))
output="cmfa_o_$uid"
preroute="cmfa_p_$uid"
shared="cmfa_s_$uid"
dnsin="cmfa_di_$uid"
forward="cmfa_f_$uid"
blockout="cmfa_b_$uid"
monitor=
# Legacy Android tether DNS forwarding uses AID_DNS_TETHER.
tether_dns_uid=1052
offload_previous=
routing_started=0
ipv6_dns_nat=0
stage=ROOT_AUTH

status() {
    stage=$1
    printf 'STAGE %s\n' "$stage"
}

run() {
    if "$@"; then
        return 0
    else
        code=$?
        printf '%s failed (exit %s)\n' "$1" "$code" >&2
        return "$code"
    fi
}

ipt() {
    run "$firewall" -w 2 "$@"
}

remove_chain() {
    ipt -t "$1" -D "$2" -j "$3" 2>/dev/null || true
    ipt -t "$1" -F "$3" 2>/dev/null || true
    ipt -t "$1" -X "$3" 2>/dev/null || true
}

remove_downstream_rules() {
    for downstream in $(ip "-$family" rule show 2>/dev/null | awk -v table="$tether_table" '
        $1 == "1100:" {
            iface = ""
            selected = 0
            for (i = 2; i <= NF; i++) {
                if ($i == "iif" && $(i + 1) ~ /^[A-Za-z0-9_.:-]+$/) iface = $(i + 1)
                if ($i == "lookup" && $(i + 1) == table) selected = 1
            }
            if (selected && iface != "") print iface
        }'); do
        ip "-$family" rule del pref 1100 iif "$downstream" lookup "$tether_table" 2>/dev/null || true
    done
}

cleanup() {
    if [ -n "$monitor" ]; then
        kill "$monitor" 2>/dev/null || true
        wait "$monitor" 2>/dev/null || true
    fi
    if [ "$routing_started" = 1 ]; then
        for family in 4 6; do
            firewall=iptables
            [ "$family" = 4 ] || firewall=ip6tables
            remove_chain mangle OUTPUT "$output"
            remove_chain filter OUTPUT "$blockout"
            remove_chain mangle PREROUTING "$preroute"
            ipt -t mangle -F "$shared" 2>/dev/null || true
            ipt -t mangle -X "$shared" 2>/dev/null || true
            remove_chain nat PREROUTING "$dnsin"
            remove_chain filter FORWARD "$forward"
            ip "-$family" rule del pref 900 iif "$tun" lookup 97 suppress_prefixlength 0 2>/dev/null || true
            ip "-$family" rule del pref 901 iif "$tun" lookup main suppress_prefixlength 0 2>/dev/null || true
            ip "-$family" rule del pref 1000 fwmark "$mark" lookup "$route_table" 2>/dev/null || true
            ip "-$family" route del default dev "$tun" table "$route_table" 2>/dev/null || true
            if [ "$share" = 1 ]; then
                remove_downstream_rules
                ip "-$family" route flush table "$tether_table" 2>/dev/null || true
            fi
        done
    fi
    if [ "$routing_started" = 1 ]; then
        : > "$status_file" || true
        if [ -f "$peer_file" ]; then
            : > "$peer_file" || true
        fi
        if [ -f "$prefix_file" ]; then
            : > "$prefix_file" || true
        fi
    fi
    if [ -n "$offload_previous" ] && [ "$(settings get global tether_offload_disabled)" = 1 ]; then
        if [ "$offload_previous" = null ]; then
            settings delete global tether_offload_disabled >/dev/null 2>&1 || true
        else
            settings put global tether_offload_disabled "$offload_previous" >/dev/null 2>&1 || true
        fi
    fi
}

finish() {
    code=$?
    if [ "$code" != 0 ]; then
        printf 'Root stage %s failed (exit %s)\n' "$stage" "$code" >&2
    fi
    cleanup
}

trap finish EXIT
trap 'exit 1' HUP INT TERM
if [ "$(id -u)" != 0 ]; then
    printf 'su did not grant UID 0\n' >&2
    exit 1
fi
status OPEN_TUN
# Do not disturb another process that already owns this interface.
run "$helper" "$tun" "$socket" "$uid"
status CONFIGURE_TUN
run ip link set dev "$tun" mtu 1500 up
run ip -4 addr add "$v4" dev "$tun"
# Linux uses the larger numeric value of all/rp_filter and the interface setting.
# Loose checking on this TUN allows valid replies with external source addresses.
rp_filter="/proc/sys/net/ipv4/conf/$tun/rp_filter"
if [ -w "$rp_filter" ]; then
    printf '2\n' > "$rp_filter" || true
fi
if [ "$ipv6" = 1 ]; then
    run ip -6 addr add "$v6" dev "$tun" nodad
fi
printf 'TUN\n'
# Install the routing hooks only after the app has initialized its packet reader.
read -r request && [ "$request" = START ] || exit 1
routing_started=1
# The interface was created exclusively, so stale rules with this UID are ours.
cleanup

bypass_cidrs() {
    if [ "$family" = 4 ]; then
        printf '%s\n' 0.0.0.0/8 10.0.0.0/8 127.0.0.0/8 169.254.0.0/16 \
            172.16.0.0/12 192.168.0.0/16 224.0.0.0/4 240.0.0.0/4
    else
        printf '%s\n' ::1/128 fe80::/10 fc00::/7 ff00::/8
    fi
}

bypass_destinations() {
    for cidr in $(bypass_cidrs); do
        ipt -t "$1" -A "$2" -d "$cidr" -j RETURN || return
    done
}

setup_output() {
    if [ "$family" = 6 ] && [ "$ipv6" = 0 ]; then
        ipt -N "$blockout"
        ipt -A "$blockout" -m owner --uid-owner "$uid" -j RETURN
        if [ "$share" = 0 ]; then
            ipt -A "$blockout" -m owner --uid-owner "$tether_dns_uid" -j RETURN
        fi
        bypass_destinations filter "$blockout"
        ipt -A "$blockout" -j REJECT
        ipt -I OUTPUT -j "$blockout"
        return
    fi
    ipt -t mangle -N "$output"
    ipt -t mangle -A "$output" -m owner --uid-owner "$uid" -j RETURN
    if [ "$share" = 0 ]; then
        ipt -t mangle -A "$output" -m owner --uid-owner "$tether_dns_uid" -j RETURN
    fi
    ipt -t mangle -A "$output" -o lo -j RETURN
    for protocol in udp tcp; do
        ipt -t mangle -A "$output" -p "$protocol" --dport 53 -j MARK --set-xmark "$mark"
    done
    bypass_destinations mangle "$output"
    ipt -t mangle -A "$output" -j MARK --set-xmark "$mark"
    ipt -t mangle -A OUTPUT -j "$output"
}

setup_forwarding() {
    ipt -N "$forward"
    ipt -I FORWARD -j "$forward"
    if [ "$family" = 6 ] && [ "$ipv6" = 0 ]; then
        return
    fi
    ipt -t mangle -N "$preroute"
    ipt -t mangle -N "$shared"
    bypass_destinations mangle "$shared"
    ipt -t mangle -A "$shared" -j MARK --set-xmark "$mark"
    ipt -t mangle -A PREROUTING -j "$preroute"
    # Some Android kernels ship IPv6 filter/mangle without the IPv6 NAT table.
    if [ "$family" = 4 ] || ipt -t nat -S PREROUTING >/dev/null 2>&1; then
        ipt -t nat -N "$dnsin"
        ipt -t nat -I PREROUTING -j "$dnsin"
        [ "$family" = 4 ] || ipv6_dns_nat=1
    fi
    # Android netd keeps the connected tether subnets in the local_network table.
    run ip "-$family" rule add pref 900 iif "$tun" lookup 97 suppress_prefixlength 0
    run ip "-$family" rule add pref 901 iif "$tun" lookup main suppress_prefixlength 0
    # Interface routing also works when an OEM overwrites a forwarded packet mark.
    run ip "-$family" route add default dev "$tun" table "$tether_table"
    for cidr in $(bypass_cidrs); do
        run ip "-$family" route add throw "$cidr" table "$tether_table"
    done
}

for family in 4 6; do
    firewall=iptables
    [ "$family" = 4 ] || firewall=ip6tables
    status "IPV${family}_ROUTING"
    if [ "$family" = 4 ] || [ "$ipv6" = 1 ]; then
        run ip "-$family" route add default dev "$tun" table "$route_table"
        run ip "-$family" rule add pref 1000 fwmark "$mark" lookup "$route_table"
    fi
    if [ "$capture" = 1 ]; then
        setup_output
    fi
    if [ "$share" = 1 ]; then
        setup_forwarding
    fi
done

get_tether_interfaces() {
    # Prefer explicit tethering states and supplement them with netd's downstream rules.
    dump=$(dumpsys -t 2 tethering 2>/dev/null) || dump=
    case "$dump" in
        *Tethering*|*TetheredState*) ;;
        *) dump=$(dumpsys -t 2 connectivity 2>/dev/null) || dump= ;;
    esac
    {
        printf '%s\n' "$dump"
        case "$dump" in
            *' - TetheredState'*) ;;
            *)
                iptables -w 2 -S tetherctrl_FORWARD 2>/dev/null || true
                ip -4 rule show 2>/dev/null || true
                ip -6 rule show 2>/dev/null || true
                ;;
        esac
    } | awk '
        $2 == "-" && $3 == "TetheredState" && $1 ~ /^[A-Za-z0-9_.:-]+$/ { print $1 }
        $1 == "-A" && $2 == "tetherctrl_FORWARD" && $3 == "-i" &&
            $4 ~ /^[A-Za-z0-9_.:-]+$/ && $5 == "-o" && NF == 8 &&
            $7 == "-g" && $8 == "tetherctrl_counters" { print $4 }
        ($1 == "18000:" || $1 == "21000:") && $2 == "from" && $3 == "all" &&
            $4 == "iif" && $5 != "lo" && $5 ~ /^[A-Za-z0-9_.:-]+$/ &&
            $6 == "lookup" && NF == 7 { print $5 }
    ' | sort -u
}

network_addresses() {
    assigned=$(ip -o addr show 2>/dev/null) || return 1
    printf '%s\n' "$assigned" | awk '($3 == "inet" || $3 == "inet6") && $4 ~ /^[0-9a-fA-F:.]+\/[0-9]+$/ {
        sub(/@.*/, "", $2)
        if ($2 ~ /^[A-Za-z0-9_.:-]+$/) print $2, $3, $4
    }' | sort -u
}

address_interfaces() {
    printf '%s\n' "$1" | awk 'NF && $1 != iface { iface = $1; print iface }'
}

downstream_addresses() {
    printf '%s\n' "$1" | awk -v downstream="$interfaces" '
        BEGIN { split(downstream, names); for (i in names) selected[names[i]] = 1 }
        NF && ($1 in selected) { print }
    '
}

select_interfaces() {
    if [ -f "$event_file" ]; then
        # A successfully registered framework callback is authoritative, even when empty.
        awk '$0 ~ /^[A-Za-z0-9_.:-]+$/ && length($0) <= 15 && $0 != "lo"' "$event_file" | sort -u
    else
        get_tether_interfaces
    fi
}

contains_line() {
    case "
$1
" in
        *"
$2
"*) return 0 ;;
        *) return 1 ;;
    esac
}

configure_downstream_address() {
    action=$1
    device=$2
    address=${3%/*}
    position=$action
    if [ "$action" = -A ]; then position=-I; fi
    ipt -t mangle "$position" "$shared" -i "$device" -d "$address" -j RETURN || return
    if [ "$dns_nat" = 1 ]; then
        for transport in udp tcp; do
            ipt -t nat "$action" "$dnsin" -i "$device" -d "$address" -p "$transport" \
                --dport 53 -j DNAT --to-destination "$dns" || return
        done
    fi
}

configure_downstream() {
    action=$1
    device=$2
    if [ "$family" = 6 ] && [ "$ipv6" = 0 ]; then
        ipt "$action" "$forward" -i "$device" ! -o "$device" -j REJECT
        return
    fi
    if [ "$action" = -A ]; then
        run ip "-$family" rule add pref 1100 iif "$device" lookup "$tether_table" || return
    fi
    ipt "$action" "$forward" -i "$device" -o "$tun" -j ACCEPT || return
    ipt "$action" "$forward" -i "$tun" -o "$device" -j ACCEPT || return
    for transport in udp tcp; do
        ipt -t mangle "$action" "$preroute" -i "$device" -p "$transport" --dport 53 \
            -j MARK --set-xmark "$mark" || return
    done
    ipt -t mangle "$action" "$preroute" -i "$device" -g "$shared" || return
    if [ "$action" = -D ]; then
        # A disconnected interface may already have lost its kernel association.
        ip "-$family" rule del pref 1100 iif "$device" lookup "$tether_table" 2>/dev/null || true
    fi
}

refresh_forwarding() {
    old_interfaces=$1
    old_addresses=$2
    new_addresses=$3
    for family in 4 6; do
        firewall=iptables
        dns=$dns4
        dns_nat=1
        kind=inet
        if [ "$family" = 6 ]; then
            firewall=ip6tables
            dns=$dns6
            dns_nat=$ipv6_dns_nat
            kind=inet6
        fi
        if [ "$family" = 4 ] || [ "$ipv6" = 1 ]; then
            # Address changes leave the interface route and unrelated connections alone.
            additions=$(printf '%s\n' "$new_addresses" | awk -v kind="$kind" '$2 == kind { print $1, $3 }')
            removals=$(printf '%s\n' "$old_addresses" | awk -v kind="$kind" '$2 == kind { print $1, $3 }')
            while read -r device address; do
                [ -n "$device" ] || continue
                if ! contains_line "$removals" "$device $address"; then
                    configure_downstream_address -A "$device" "$address" || return
                fi
            done <<EOF
$additions
EOF
            while read -r device address; do
                [ -n "$device" ] || continue
                if ! contains_line "$additions" "$device $address"; then
                    configure_downstream_address -D "$device" "$address" || return
                fi
            done <<EOF
$removals
EOF
        fi
        for downstream in $interfaces; do
            if ! contains_line "$old_interfaces" "$downstream"; then
                configure_downstream -A "$downstream" || return
            fi
        done
        for downstream in $old_interfaces; do
            if ! contains_line "$interfaces" "$downstream"; then
                configure_downstream -D "$downstream" || return
            fi
        done
    done
    printf '%s\n' "$interfaces" > "$status_file"
    if [ -f "$prefix_file" ]; then
        printf '%s\n' "$new_addresses" | awk -v ipv6="$ipv6" '$2 == "inet" || ($2 == "inet6" && ipv6 == 1) { print $3 }' > "$prefix_file"
    fi
}

publish_peers() {
    [ -f "$peer_file" ] || return 0
    neighbors=
    if [ -n "$interfaces" ]; then
        neighbors=$(ip -o neigh show 2>/dev/null) || return 0
    fi
    # Frame the snapshot so readers ignore an unfinished write.
    {
        printf 'V1\n'
        for device in $interfaces; do printf 'IFACE %s\n' "$device"; done
        printf '%s\n' "$applied" | awk 'NF == 3 { print "LINK", $1, $3 }'
        printf '%s\n' "$neighbors" | awk -v names="$interfaces" '
            BEGIN { n = split(names, interfaces); for (i = 1; i <= n; i++) active[interfaces[i]] = 1 }
            $1 ~ /^[0-9a-fA-F:.]+$/ && $2 == "dev" && ($3 in active) &&
                $NF ~ /^(REACHABLE|STALE|DELAY|PROBE|PERMANENT)$/ {
                for (i = 4; i < NF; i++) {
                    if ($i == "lladdr" && $(i + 1) ~ /^[0-9a-fA-F:]+$/ && ++peers <= 256)
                        print "PEER", $3, $1, tolower($(i + 1))
                }
            }'
        printf 'END\n'
    } > "$peer_file"
}

if [ "$share" = 1 ]; then
    status TETHERING
    : > "$status_file"
    # Keep tethered packets on the routed path. Restore Android's setting on close.
    previous=$(settings get global tether_offload_disabled)
    case "$previous" in
        null|0)
            offload_previous=$previous
            settings put global tether_offload_disabled 1
            ;;
    esac
    interfaces=$(select_interfaces)
    topology=$(network_addresses)
    link_names=$(address_interfaces "$topology")
    applied=$(downstream_addresses "$topology")
    refresh_forwarding "" "" "$applied"
    publish_peers
    session_pid=$$
    # Ignore an early signal until the child installs its wakeup handler.
    trap '' USR1
    (
        trap - EXIT
        timer=
        wakeup=0
        trap 'if [ -n "$timer" ]; then kill "$timer" 2>/dev/null || true; fi; exit 0' HUP INT TERM
        trap 'wakeup=1; if [ -n "$timer" ]; then kill "$timer" 2>/dev/null || true; fi' USR1
        checks=0
        while :; do
            if [ "$wakeup" = 0 ]; then
                sleep 3 &
                timer=$!
                if [ "$wakeup" = 1 ]; then kill "$timer" 2>/dev/null || true; fi
                wait "$timer" 2>/dev/null || [ "$wakeup" = 1 ] || exit 1
                timer=
            fi
            force=$wakeup
            wakeup=0
            next_topology=$(network_addresses) || continue
            checks=$((checks + 1))
            next_links=$link_names
            next_downstreams=$applied
            if [ "$next_topology" != "$topology" ]; then
                next_links=$(address_interfaces "$next_topology")
                next_downstreams=$(downstream_addresses "$next_topology")
                topology=$next_topology
            fi
            if [ "$force" = 1 ] || [ "$next_links" != "$link_names" ] ||
                [ "$next_downstreams" != "$applied" ] || [ "$checks" -ge 5 ]; then
                checks=0
                link_names=$next_links
                latest=$(select_interfaces)
                if [ "$latest" != "$interfaces" ] || [ "$next_downstreams" != "$applied" ]; then
                    old_interfaces=$interfaces
                    old_applied=$applied
                    interfaces=$latest
                    applied=$(downstream_addresses "$topology")
                    refresh_forwarding "$old_interfaces" "$old_applied" "$applied" ||
                        { kill -TERM "$session_pid"; exit 1; }
                fi
            fi
            publish_peers
        done
    ) </dev/null &
    monitor=$!
fi
# A routing lookup exercises the policy table without sending a network packet.
status IPV4_ROUTING
if route=$(ip -4 route get 192.0.2.1 mark "$mark_value" 2>/dev/null); then
    if ! printf '%s\n' "$route" | awk -v tun="$tun" '{for (i = 1; i <= NF; i++) if ($i == "dev" && $(i + 1) == tun) found = 1} END {exit !found}'; then
        printf 'Marked IPv4 lookup did not select the Root TUN\n' >&2
        exit 1
    fi
fi
status RUNNING
printf 'READY\n'
# EOF also triggers cleanup if Android kills the app process.
while IFS= read -r request; do
    if [ "$request" = TOPOLOGY ] && [ -n "$monitor" ]; then
        kill -USR1 "$monitor" 2>/dev/null || true
    fi
done
