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
		"path id":  "lists:\n  - {id: ../a, kind: block, format: domains, sources: [x]}\n",
		"upper id": "lists:\n  - {id: Manifest, kind: block, format: domains, sources: [x]}\n",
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

// Decision 0032: the never-block list is an allow list, shipped and on in every build.
func TestRepoNeverBlockListIsOnEverywhere(t *testing.T) {
	data, err := os.ReadFile("../../../../blocklists/lists.yaml")
	if err != nil {
		t.Fatal(err)
	}
	lists, err := Parse(data)
	if err != nil {
		t.Fatal(err)
	}
	for i, l := range lists {
		if l.ID != "never-block" {
			continue
		}
		if l.Kind != "allow" {
			t.Fatalf("kind = %q, want allow", l.Kind)
		}
		if i != 0 {
			t.Errorf("never-block is list %d; keep it first so it is easy to find", i)
		}
		for _, b := range Builds {
			if !Contains(l.AllowedIn, b) || !Contains(l.DefaultOn, b) {
				t.Errorf("never-block must be allowed and on in %s", b)
			}
		}
		return
	}
	t.Fatal("lists.yaml has no never-block list")
}
