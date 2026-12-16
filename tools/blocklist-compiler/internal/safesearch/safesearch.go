// Package safesearch compiles blocklists/safesearch.yaml into safesearch.json.
package safesearch

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"

	"gopkg.in/yaml.v3"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/normalize"
)

type source struct {
	Rules []struct {
		ID           string   `yaml:"id"`
		Target       string   `yaml:"target"`
		StrictTarget string   `yaml:"strict_target"`
		Hosts        []string `yaml:"hosts"`
		HostsFrom    string   `yaml:"hosts_from"`
	} `yaml:"rules"`
	GoogleDomains []string `yaml:"google-domains"`
}

type Rule struct {
	ID           string   `json:"id"`
	Target       string   `json:"target"`
	StrictTarget string   `json:"strictTarget,omitempty"`
	Hosts        []string `json:"hosts"`
}

type File struct {
	Version int    `json:"version"`
	Rules   []Rule `json:"rules"`
}

// Compile expands the yaml into the JSON bytes.
func Compile(data []byte) ([]byte, error) {
	var s source
	if err := yaml.Unmarshal(data, &s); err != nil {
		return nil, fmt.Errorf("parse safesearch: %w", err)
	}
	out := File{Version: 1, Rules: []Rule{}}
	for _, r := range s.Rules {
		raw := slices.Clone(r.Hosts)
		switch r.HostsFrom {
		case "":
		case "google-domains":
			for _, d := range s.GoogleDomains {
				raw = append(raw, "www."+d, d)
			}
		default:
			return nil, fmt.Errorf("rule %s: unknown hosts_from %q", r.ID, r.HostsFrom)
		}
		var hosts []string
		for _, h := range raw {
			n, err := normalize.Domain(h)
			if err != nil {
				return nil, fmt.Errorf("rule %s: bad host %q", r.ID, h)
			}
			hosts = append(hosts, n)
		}
		slices.Sort(hosts)
		hosts = slices.Compact(hosts)
		if r.ID == "" || r.Target == "" || len(hosts) == 0 {
			return nil, fmt.Errorf("rule %q: id, target and hosts are required", r.ID)
		}
		// The app puts targets into DNS answers; a bad one breaks every lookup of the hosts.
		for _, t := range []string{r.Target, r.StrictTarget} {
			if t != "" && !hostName(t) {
				return nil, fmt.Errorf("rule %s: target %q is not a host name", r.ID, t)
			}
		}
		out.Rules = append(out.Rules, Rule{ID: r.ID, Target: r.Target, StrictTarget: r.StrictTarget, Hosts: hosts})
	}
	b, err := json.Marshal(out)
	if err != nil {
		return nil, err
	}
	return append(b, '\n'), nil
}

// hostName reports whether s is a host name the app can encode: ASCII letters, digits and
// hyphens, labels of 1 to 63 bytes that do not start or end with a hyphen, at most 253 bytes.
// One trailing dot is allowed. Same rule as the app's SafeSearchRules.
func hostName(s string) bool {
	s = strings.TrimSuffix(s, ".")
	if s == "" || len(s) > 253 {
		return false
	}
	for _, label := range strings.Split(s, ".") {
		if len(label) == 0 || len(label) > 63 || label[0] == '-' || label[len(label)-1] == '-' {
			return false
		}
		for i := 0; i < len(label); i++ {
			c := label[i]
			if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-') {
				return false
			}
		}
	}
	return true
}
