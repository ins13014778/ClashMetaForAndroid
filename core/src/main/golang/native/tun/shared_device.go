package tun

import (
	"encoding/json"
	"net/netip"
	"sync/atomic"

	C "github.com/metacubex/mihomo/constant"
)

const sharedDeviceUser = "cmfa:shared-device"

var sharedDeviceRoutes atomic.Pointer[map[netip.Addr]string]

func SetSharedDeviceRoutes(encoded string) {
	var routes map[netip.Addr]string
	if json.Unmarshal([]byte(encoded), &routes) != nil || len(routes) == 0 {
		sharedDeviceRoutes.Store(nil)
		return
	}
	sharedDeviceRoutes.Store(&routes)
}

// MarkSharedDevice is installed on the Root TUN listener only.
func MarkSharedDevice(metadata *C.Metadata) {
	if routes := sharedDeviceRoutes.Load(); routes != nil && (*routes)[metadata.SrcIP.Unmap()] != "" {
		metadata.InUser = sharedDeviceUser
	}
}

type sharedDeviceRule struct{ reject bool }

func (r sharedDeviceRule) RuleType() C.RuleType { return C.SrcIPCIDR }
func (r sharedDeviceRule) Payload() string      { return "CMFA shared device" }
func (r sharedDeviceRule) Adapter() string {
	if r.reject {
		return "REJECT"
	}
	return "CMFA device policy"
}
func (r sharedDeviceRule) ProviderNames() []string { return nil }

func (r sharedDeviceRule) Match(metadata *C.Metadata, _ C.RuleMatchHelper) (bool, string) {
	if metadata.Type != C.TUN || metadata.InUser != sharedDeviceUser {
		return false, ""
	}
	routes := sharedDeviceRoutes.Load()
	if routes == nil {
		return false, ""
	}
	target := (*routes)[metadata.SrcIP.Unmap()]
	if target == "" {
		return false, ""
	}
	if r.reject {
		return true, "REJECT"
	}
	return true, target
}

// A missing target or unsupported UDP must not send an assigned device via another route.
func WithSharedDeviceRules(rules []C.Rule) []C.Rule {
	return append([]C.Rule{sharedDeviceRule{}, sharedDeviceRule{reject: true}}, rules...)
}
