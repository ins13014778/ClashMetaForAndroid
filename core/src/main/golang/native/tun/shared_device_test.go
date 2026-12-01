package tun

import (
	"net/netip"
	"testing"

	C "github.com/metacubex/mihomo/constant"
)

func TestSharedDeviceRouting(t *testing.T) {
	client := netip.MustParseAddr("192.168.43.2")
	t.Cleanup(func() { SetSharedDeviceRoutes("{}") })
	SetSharedDeviceRoutes(`{"192.168.43.2":"节点 A","fd00::23":"DIRECT"}`)
	rules := WithSharedDeviceRules(nil)
	metadata := C.Metadata{Type: C.TUN, SrcIP: client}
	if ok, _ := rules[0].Match(&metadata, C.RuleMatchHelper{}); ok {
		t.Fatal("VPN without the Root listener addition matched")
	}

	MarkSharedDevice(&metadata)
	if ok, target := rules[0].Match(&metadata, C.RuleMatchHelper{}); !ok || target != "节点 A" {
		t.Fatalf("assigned client got %q, matched %v", target, ok)
	}
	if ok, target := rules[1].Match(&metadata, C.RuleMatchHelper{}); !ok || target != "REJECT" {
		t.Fatalf("missing or incompatible adapter fallback got %q, matched %v", target, ok)
	}

	SetSharedDeviceRoutes(`{"192.168.43.6":"节点 A","fd00::23":"DIRECT"}`)
	if ok, _ := rules[0].Match(&metadata, C.RuleMatchHelper{}); ok {
		t.Fatal("old DHCP address still matched")
	}
	for _, ip := range []string{"::ffff:192.168.43.6", "fd00::23"} {
		metadata = C.Metadata{Type: C.TUN, SrcIP: netip.MustParseAddr(ip)}
		MarkSharedDevice(&metadata)
		if ok, _ := rules[0].Match(&metadata, C.RuleMatchHelper{}); !ok {
			t.Fatalf("updated client %s did not match", ip)
		}
	}

	SetSharedDeviceRoutes("invalid")
	if ok, _ := rules[0].Match(&metadata, C.RuleMatchHelper{}); ok {
		t.Fatal("policy persisted after routes were cleared")
	}
}
