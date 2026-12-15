// Package safesearch compiles blocklists/safesearch.yaml into safesearch.json.
package safesearch

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"slices"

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
		out.Rules = append(out.Rules, Rule{ID: r.ID, Target: r.Target, StrictTarget: r.StrictTarget, Hosts: hosts})
	}
	b, err := json.Marshal(out)
	if err != nil {
		return nil, err
	}
	return append(b, '\n'), nil
}

// WriteAll writes safesearch.json into <out>/<build> for each build.
func WriteAll(yamlPath, out string, builds []string) error {
	data, err := os.ReadFile(yamlPath)
	if err != nil {
		return err
	}
	js, err := Compile(data)
	if err != nil {
		return err
	}
	for _, b := range builds {
		if err := os.WriteFile(filepath.Join(out, b, "safesearch.json"), js, 0o644); err != nil {
			return err
		}
	}
	return nil
}
