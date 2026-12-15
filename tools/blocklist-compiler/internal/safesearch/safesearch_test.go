package safesearch

import (
	"encoding/json"
	"os"
	"path/filepath"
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

func TestWriteAll(t *testing.T) {
	dir := t.TempDir()
	y := filepath.Join(dir, "s.yaml")
	os.WriteFile(y, []byte(fixture), 0o644)
	for _, b := range []string{"play", "apk"} {
		os.MkdirAll(filepath.Join(dir, b), 0o755)
	}
	if err := WriteAll(y, dir, []string{"play", "apk"}); err != nil {
		t.Fatal(err)
	}
	a, _ := os.ReadFile(filepath.Join(dir, "play", "safesearch.json"))
	c, _ := os.ReadFile(filepath.Join(dir, "apk", "safesearch.json"))
	if len(a) == 0 || string(a) != string(c) {
		t.Fatal("files differ or empty")
	}
}
