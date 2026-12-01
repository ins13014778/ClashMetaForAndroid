package config

import (
	"encoding/json"
	"regexp"
	"strings"

	processMode "github.com/metacubex/mihomo/component/process"
	"github.com/metacubex/mihomo/config"
	LC "github.com/metacubex/mihomo/listener/config"
)

var appName = regexp.MustCompile(`^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$`)
var domainName = regexp.MustCompile(`^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*$`)

type customRule struct {
	Type   string
	Value  string
	Target string
}

type customRoutingOverride struct {
	Rules    []customRule `json:"cmfa-custom-routing"`
	Forwards []LC.Tunnel  `json:"cmfa-port-forwards"`
}

func patchCustomRouting(cfg *config.RawConfig, _ string) error {
	var overrides customRoutingOverride
	_ = json.Unmarshal([]byte(ReadOverride(OverrideSlotPersist)), &overrides)
	_ = json.Unmarshal([]byte(ReadOverride(OverrideSlotSession)), &overrides)
	applyCustomRouting(cfg, overrides)
	return nil
}

func applyCustomRouting(cfg *config.RawConfig, overrides customRoutingOverride) {
	if len(overrides.Rules) == 0 && overrides.Forwards == nil {
		return
	}

	targets := map[string]bool{"DIRECT": true, "REJECT": true, "GLOBAL": true}
	for _, mapping := range append(append([]map[string]any{}, cfg.Proxy...), cfg.ProxyGroup...) {
		if name, ok := mapping["name"].(string); ok {
			targets[name] = true
		}
	}

	if overrides.Forwards != nil {
		cfg.Tunnels = []LC.Tunnel{}
		for _, forward := range overrides.Forwards {
			if forward.Proxy == "" || targets[forward.Proxy] {
				cfg.Tunnels = append(cfg.Tunnels, forward)
			}
		}
	}

	rules := make([]string, 0, len(overrides.Rules)+len(cfg.Rule))
	for _, rule := range overrides.Rules {
		if !targets[rule.Target] || strings.ContainsAny(rule.Target, ",\r\n") {
			continue
		}
		switch rule.Type {
		case "App":
			if appName.MatchString(rule.Value) {
				rules = append(rules, "PROCESS-NAME,"+rule.Value+","+rule.Target)
				if cfg.FindProcessMode == processMode.FindProcessOff {
					cfg.FindProcessMode = processMode.FindProcessStrict
				}
			}
		case "Domain", "DomainSuffix":
			value := strings.ToLower(rule.Value)
			if len(value) > 253 || !domainName.MatchString(value) {
				continue
			}
			kind := "DOMAIN"
			if rule.Type == "DomainSuffix" {
				kind = "DOMAIN-SUFFIX"
			}
			rules = append(rules, kind+","+value+","+rule.Target)
		}
	}
	cfg.Rule = append(rules, cfg.Rule...)
}
