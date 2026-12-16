// Package config reads blocklists/lists.yaml.
package config

import (
	"fmt"
	"os"

	"gopkg.in/yaml.v3"
)

var Builds = []string{"play", "apk", "ios"}

type List struct {
	ID          string   `yaml:"id"`
	Name        string   `yaml:"name"`
	Category    string   `yaml:"category"`
	Kind        string   `yaml:"kind"`
	Format      string   `yaml:"format"`
	Sources     []string `yaml:"sources"`
	License     string   `yaml:"license"`
	Attribution string   `yaml:"attribution"`
	AllowedIn   []string `yaml:"allowedIn"`
	DefaultOn   []string `yaml:"defaultOn"`
}

type File struct {
	Lists []List `yaml:"lists"`
	Apps  []List `yaml:"apps"`
}

// Load returns lists followed by apps. Apps get their fixed settings.
func Load(path string) ([]List, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	return Parse(data)
}

func Parse(data []byte) ([]List, error) {
	var f File
	if err := yaml.Unmarshal(data, &f); err != nil {
		return nil, fmt.Errorf("parse config: %w", err)
	}
	all := append([]List{}, f.Lists...)
	for _, a := range f.Apps {
		a.Category = "apps"
		a.Kind = "block"
		a.Format = "domains"
		a.AllowedIn = append([]string{}, Builds...)
		a.DefaultOn = nil
		a.License = "AGPL-3.0"
		a.Attribution = "Ghadd curated list"
		all = append(all, a)
	}
	seen := map[string]bool{}
	for _, l := range all {
		if err := validate(l); err != nil {
			return nil, err
		}
		if seen[l.ID] {
			return nil, fmt.Errorf("duplicate list id %q", l.ID)
		}
		seen[l.ID] = true
	}
	return all, nil
}

func validate(l List) error {
	if l.ID == "" {
		return fmt.Errorf("list without id")
	}
	// The id names the list's file, <id>.ghbl, in every build and on the phone.
	for _, c := range l.ID {
		if !(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-') {
			return fmt.Errorf("list %q: id may hold only a-z, 0-9 and -", l.ID)
		}
	}
	switch l.Kind {
	case "block", "allow", "observe":
	default:
		return fmt.Errorf("list %s: kind must be block, allow or observe, got %q", l.ID, l.Kind)
	}
	// Decision 0007: play never blocks ads. It may only observe them (decision 0027).
	if l.Category == "ads" && l.Kind == "block" && Contains(l.AllowedIn, "play") {
		return fmt.Errorf("list %s: an ads block list must not be allowed in play; use kind observe", l.ID)
	}
	switch l.Format {
	case "domains", "hosts", "adblock":
	default:
		return fmt.Errorf("list %s: unknown format %q", l.ID, l.Format)
	}
	if len(l.Sources) == 0 {
		return fmt.Errorf("list %s: no sources", l.ID)
	}
	for _, b := range append(append([]string{}, l.AllowedIn...), l.DefaultOn...) {
		if !IsBuild(b) {
			return fmt.Errorf("list %s: unknown build %q", l.ID, b)
		}
	}
	return nil
}

func IsBuild(b string) bool {
	for _, x := range Builds {
		if x == b {
			return true
		}
	}
	return false
}

func Contains(s []string, v string) bool {
	for _, x := range s {
		if x == v {
			return true
		}
	}
	return false
}
