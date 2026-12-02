package config

import (
	"testing"

	"github.com/metacubex/mihomo/config"
	"github.com/metacubex/mihomo/tunnel"
)

func TestDefaultModeAndOverrides(t *testing.T) {
	cases := []struct {
		name    string
		persist string
		session string
		want    tunnel.TunnelMode
	}{
		{"default", "{}", "{}", tunnel.Rule},
		{"persisted choice", `{"mode":"direct"}`, "{}", tunnel.Direct},
		{"session choice", `{"mode":"direct"}`, `{"mode":"global"}`, tunnel.Global},
		{"follow profile", "{}", `{"cmfa-follow-profile-mode":true}`, tunnel.Global},
		{"follow persisted override", `{"mode":"direct"}`, `{"cmfa-follow-profile-mode":true}`, tunnel.Direct},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			cfg := &config.RawConfig{Mode: tunnel.Global}
			applyOverrides(cfg, tc.persist, tc.session)
			if cfg.Mode != tc.want {
				t.Fatalf("mode = %s, want %s", cfg.Mode, tc.want)
			}
		})
	}
}
