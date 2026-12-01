package tun

import (
	"fmt"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/metacubex/mihomo/component/resolver"
	C "github.com/metacubex/mihomo/constant"
)

const hotspotLogCapacity = 128

type hotspotNetworks struct {
	prefixes []netip.Prefix
	own      map[netip.Addr]struct{}
}

type hotspotDestination struct {
	client   netip.Addr
	address  netip.Addr
	host     string
	port     uint16
	protocol C.NetWork
}

type hotspotEntry struct {
	at          time.Time
	destination hotspotDestination
}

var hotspotSource atomic.Pointer[hotspotNetworks]
var hotspotLog struct {
	sync.Mutex
	entries  [hotspotLogCapacity]hotspotEntry
	lastSeen map[hotspotDestination]time.Time
	next     int
}

func SetHotspotNetworks(addresses string) {
	networks := hotspotNetworks{own: make(map[netip.Addr]struct{})}
	for _, field := range strings.Fields(addresses) {
		prefix, err := netip.ParsePrefix(field)
		if err == nil {
			networks.own[prefix.Addr()] = struct{}{}
			networks.prefixes = append(networks.prefixes, prefix.Masked())
		}
	}
	if len(networks.prefixes) == 0 {
		hotspotSource.Store(nil)
		return
	}
	hotspotSource.Store(&networks)
}

func ClearHotspotLog() {
	hotspotSource.Store(nil)
	hotspotLog.Lock()
	defer hotspotLog.Unlock()
	hotspotLog.entries = [hotspotLogCapacity]hotspotEntry{}
	hotspotLog.next = 0
	hotspotLog.lastSeen = nil
}

func matchesHotspotClient(networks *hotspotNetworks, address netip.Addr) bool {
	if _, own := networks.own[address]; own {
		return false
	}
	for _, prefix := range networks.prefixes {
		if prefix.Contains(address) {
			return true
		}
	}
	return false
}

func RecordHotspotDestination(metadata *C.Metadata) {
	networks := hotspotSource.Load()
	client := metadata.SrcIP.Unmap()
	if networks == nil || !matchesHotspotClient(networks, client) || !hotspotLog.TryLock() {
		return
	}
	defer hotspotLog.Unlock()
	if hotspotSource.Load() == nil {
		return
	}

	target := hotspotDestination{client, metadata.DstIP.Unmap(), metadata.Host, metadata.DstPort, metadata.NetWork}
	now := time.Now()
	if now.Sub(hotspotLog.lastSeen[target]) < 15*time.Second {
		return
	}
	if hotspotLog.lastSeen == nil {
		hotspotLog.lastSeen = make(map[hotspotDestination]time.Time, hotspotLogCapacity)
	}
	expired := hotspotLog.entries[hotspotLog.next]
	if hotspotLog.lastSeen[expired.destination] == expired.at {
		delete(hotspotLog.lastSeen, expired.destination)
	}
	hotspotLog.lastSeen[target] = now
	hotspotLog.entries[hotspotLog.next] = hotspotEntry{now, target}
	hotspotLog.next = (hotspotLog.next + 1) % hotspotLogCapacity
}

func HotspotLog() string {
	hotspotLog.Lock()
	entries, next := hotspotLog.entries, hotspotLog.next
	hotspotLog.Unlock()

	var result strings.Builder
	for i := 1; i <= hotspotLogCapacity; i++ {
		entry := entries[(next+hotspotLogCapacity-i)%hotspotLogCapacity]
		if entry.at.IsZero() {
			break
		}
		target := entry.destination
		host := target.host
		if host == "" && target.address.IsValid() {
			host, _ = resolver.FindHostByIP(target.address)
			if host == "" {
				host = target.address.String()
			}
		}
		host = strings.Map(func(r rune) rune {
			if r <= ' ' || r == 127 {
				return -1
			}
			return r
		}, host)
		if len(host) > 253 {
			host = target.address.String()
		}
		fmt.Fprintf(&result, "%s  %s  %s → %s\n", entry.at.Format("15:04:05"),
			target.protocol, target.client, net.JoinHostPort(host, strconv.Itoa(int(target.port))))
	}
	return result.String()
}
