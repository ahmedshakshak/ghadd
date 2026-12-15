package config

import (
	"os"
	"testing"
)

func TestParseAppsDefaults(t *testing.T) {
	lists, err := Parse([]byte(`
lists:
  - {id: a, category: ads, kind: block, format: domains, sources: [x.txt], license: MIT, attribution: z, allowedIn: [apk], defaultOn: [apk]}
apps:
  - {id: app-t, name: T, sources: [t.txt]}
`))
	if err != nil {
		t.Fatal(err)
	}
	if len(lists) != 2 {
		t.Fatalf("got %d lists", len(lists))
	}
	app := lists[1]
	if app.Category != "apps" || app.Kind != "block" || app.License != "AGPL-3.0" ||
		app.Attribution != "Ghadd curated list" || len(app.AllowedIn) != 3 || len(app.DefaultOn) != 0 {
		t.Fatalf("app = %+v", app)
	}
}

func TestParseErrors(t *testing.T) {
	for name, y := range map[string]string{
		"dup":      "lists:\n  - {id: a, kind: block, format: domains, sources: [x]}\n  - {id: a, kind: block, format: domains, sources: [x]}\n",
		"kind":     "lists:\n  - {id: a, kind: nope, format: domains, sources: [x]}\n",
		"adsplay":  "lists:\n  - {id: a, category: ads, kind: block, format: domains, sources: [x], allowedIn: [play, apk]}\n",
		"format":   "lists:\n  - {id: a, kind: block, format: csv, sources: [x]}\n",
		"build":    "lists:\n  - {id: a, kind: block, format: domains, sources: [x], allowedIn: [web]}\n",
		"nosource": "lists:\n  - {id: a, kind: block, format: domains}\n",
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := Parse([]byte(y)); err == nil {
				t.Fatal("want error")
			}
		})
	}
}

func TestRepoListsYAMLIsValid(t *testing.T) {
	data, err := os.ReadFile("../../../../blocklists/lists.yaml")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Parse(data); err != nil {
		t.Fatal(err)
	}
}

func TestParseObserveKind(t *testing.T) {
	lists, err := Parse([]byte(`
lists:
  - {id: hints, category: ads, kind: observe, format: domains, sources: [h.txt], license: AGPL-3.0, attribution: z, allowedIn: [play], defaultOn: [play]}
`))
	if err != nil {
		t.Fatal(err)
	}
	if lists[0].Kind != "observe" {
		t.Fatalf("kind = %q", lists[0].Kind)
	}
}
