package safesearch

import (
	"encoding/json"
	"os"
	"strings"
	"testing"
)

const fixture = `
rules:
  - id: google
    target: forcesafesearch.google.com
    hosts_from: google-domains
  - id: youtube
    target: restrictmoderate.youtube.com
    strict_target: restrict.youtube.com
    hosts: [www.youtube.com, M.YouTube.com, www.youtube.com]
  - id: bing
    target: strict.bing.com
    hosts: [www.bing.com]
google-domains: [google.com, google.co.uk, google.com]
`

func TestCompile(t *testing.T) {
	b, err := Compile([]byte(fixture))
	if err != nil {
		t.Fatal(err)
	}
	want := `{"version":1,"rules":[` +
		`{"id":"google","target":"forcesafesearch.google.com","hosts":["google.co.uk","google.com","www.google.co.uk","www.google.com"]},` +
		`{"id":"youtube","target":"restrictmoderate.youtube.com","strictTarget":"restrict.youtube.com","hosts":["m.youtube.com","www.youtube.com"]},` +
		`{"id":"bing","target":"strict.bing.com","hosts":["www.bing.com"]}]}` + "\n"
	if string(b) != want {
		t.Fatalf("got\n%s\nwant\n%s", b, want)
	}
}

func TestCompileErrors(t *testing.T) {
	for name, y := range map[string]string{
		"unknown from": "rules:\n  - {id: a, target: t, hosts_from: nope}\n",
		"no hosts":     "rules:\n  - {id: a, target: t}\n",
		"bad host":     "rules:\n  - {id: a, target: t, hosts: ['a b']}\n",
		// The app encodes targets into answers; a bad one crashed it (review 2026-12-16).
		"empty label":  "rules:\n  - {id: a, target: 'forcesafesearch..google.com', hosts: [a.com]}\n",
		"bad strict":   "rules:\n  - {id: a, target: t.com, strict_target: 'a b.com', hosts: [a.com]}\n",
		"long label":   "rules:\n  - {id: a, target: '" + strings.Repeat("x", 64) + ".com', hosts: [a.com]}\n",
		"not ascii":    "rules:\n  - {id: a, target: 'bücher.de', hosts: [a.com]}\n",
		"hyphen start": "rules:\n  - {id: a, target: '-t.com', hosts: [a.com]}\n",
		"long name":    "rules:\n  - {id: a, target: '" + strings.Repeat("abcdefghi.", 26) + "com', hosts: [a.com]}\n",
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := Compile([]byte(y)); err == nil {
				t.Fatal("want error")
			}
		})
	}
}

func TestRepoSafesearch(t *testing.T) {
	data, err := os.ReadFile("../../../../blocklists/safesearch.yaml")
	if err != nil {
		t.Fatal(err)
	}
	b, err := Compile(data)
	if err != nil {
		t.Fatal(err)
	}
	var f File
	if err := json.Unmarshal(b, &f); err != nil || len(f.Rules) != 4 || len(f.Rules[0].Hosts) < 300 {
		t.Fatalf("rules = %d, err %v", len(f.Rules), err)
	}
}
