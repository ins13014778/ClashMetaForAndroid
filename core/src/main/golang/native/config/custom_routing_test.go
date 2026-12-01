package config

import (
	"reflect"
	"testing"

	processMode "github.com/metacubex/mihomo/component/process"
	"github.com/metacubex/mihomo/config"
	LC "github.com/metacubex/mihomo/listener/config"
)

func TestCustomRoutingPrecedesProfileRules(t *testing.T) {
	cfg := &config.RawConfig{
		Rule:            []string{"MATCH,DIRECT"},
		Proxy:           []map[string]any{{"name": "Node"}},
		ProxyGroup:      []map[string]any{{"name": "Group"}},
		FindProcessMode: processMode.FindProcessOff,
	}
	applyCustomRouting(cfg, customRoutingOverride{Rules: []customRule{
		{Type: "DomainSuffix", Value: "EXAMPLE.org", Target: "Group"},
		{Type: "App", Value: "org.mozilla.firefox", Target: "Node"},
		{Type: "Domain", Value: "host.example.org", Target: "Removed"},
		{Type: "Domain", Value: "bad,REJECT", Target: "DIRECT"},
	}})
	expected := []string{"DOMAIN-SUFFIX,example.org,Group", "PROCESS-NAME,org.mozilla.firefox,Node", "MATCH,DIRECT"}
	if !reflect.DeepEqual(cfg.Rule, expected) {
		t.Fatalf("rules = %v, want %v", cfg.Rule, expected)
	}
	if cfg.FindProcessMode != processMode.FindProcessStrict {
		t.Fatal("package name resolution was not enabled")
	}
}

func TestCustomForwardSkipsMissingProxy(t *testing.T) {
	cfg := &config.RawConfig{Tunnels: []LC.Tunnel{{Address: "127.0.0.1:80"}}}
	applyCustomRouting(cfg, customRoutingOverride{})
	if len(cfg.Tunnels) != 1 {
		t.Fatal("profile forward was overwritten without an override")
	}
	applyCustomRouting(cfg, customRoutingOverride{Forwards: []LC.Tunnel{
		{Address: "127.0.0.1:80", Proxy: "Removed"},
		{Address: "127.0.0.1:81", Proxy: "DIRECT"},
	}})
	if len(cfg.Tunnels) != 1 || cfg.Tunnels[0].Address != "127.0.0.1:81" {
		t.Fatalf("forwards = %v", cfg.Tunnels)
	}
}
