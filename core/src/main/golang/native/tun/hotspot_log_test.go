package tun

import (
	"fmt"
	"net/netip"
	"strings"
	"testing"

	C "github.com/metacubex/mihomo/constant"
)

func TestHotspotLogFiltersAndBoundsEntries(t *testing.T) {
	ClearHotspotLog()
	t.Cleanup(ClearHotspotLog)
	SetHotspotNetworks("192.168.44.1/24 fd12:3456::1/64")
	metadata := C.Metadata{
		NetWork: C.UDP,
		SrcIP:   netip.MustParseAddr("192.168.44.1"),
		DstIP:   netip.MustParseAddr("192.0.2.1"),
		DstPort: 443,
	}
	RecordHotspotDestination(&metadata)
	metadata.SrcIP = netip.MustParseAddr("192.168.1.9")
	RecordHotspotDestination(&metadata)
	if got := HotspotLog(); got != "" {
		t.Fatalf("recorded non-client traffic: %q", got)
	}

	metadata.SrcIP = netip.MustParseAddr("192.168.44.42")
	metadata.Host = "example.com"
	RecordHotspotDestination(&metadata)
	RecordHotspotDestination(&metadata)
	if got := HotspotLog(); strings.Count(got, "\n") != 1 ||
		!strings.Contains(got, "192.168.44.42 → example.com:443") {
		t.Fatalf("expected one entry, got %q", got)
	}

	metadata.SrcIP = netip.MustParseAddr("fd12:3456::42")
	for i := 0; i < hotspotLogCapacity+4; i++ {
		metadata.Host = fmt.Sprintf("site%d.example.com", i)
		RecordHotspotDestination(&metadata)
	}
	if got := HotspotLog(); strings.Count(got, "\n") != hotspotLogCapacity || strings.Contains(got, "site0.example.com") {
		t.Fatalf("expected %d latest entries", hotspotLogCapacity)
	}
	ClearHotspotLog()
	RecordHotspotDestination(&metadata)
	if got := HotspotLog(); got != "" {
		t.Fatalf("expected an empty log when disabled: %q", got)
	}
}
