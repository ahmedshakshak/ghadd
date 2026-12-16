package compile

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/config"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/ghbl"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/manifest"
)

type fakeSource map[string]string

func (f fakeSource) Fetch(_ context.Context, s string) ([]byte, error) {
	v, ok := f[s]
	if !ok {
		return nil, fmt.Errorf("no source %s", s)
	}
	return []byte(v), nil
}

var testLists = []config.List{
	{ID: "ads", Category: "ads", Kind: "block", Format: "domains", Sources: []string{"ads.txt"},
		License: "GPL-3.0", Attribution: "x", AllowedIn: []string{"apk", "ios"}, DefaultOn: []string{"apk", "play"}},
	{ID: "adult", Category: "adult", Kind: "block", Format: "hosts", Sources: []string{"a1", "a2"},
		License: "MIT", Attribution: "y", AllowedIn: []string{"play", "apk", "ios"}, DefaultOn: []string{"play", "apk", "ios"}},
}

var testSource = fakeSource{
	"ads.txt": "ad.example.com\nlocalhost\n",
	"a1":      "0.0.0.0 B.example.com\n0.0.0.0 a.example.com\n",
	"a2":      "0.0.0.0 a.example.com.\n127.0.0.1 localhost\n",
}

func TestBuildAllowedInRule(t *testing.T) {
	out := t.TempDir()
	totals, err := Build(context.Background(), testSource, testLists, Options{
		Out: out, Now: func() time.Time { return time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC) },
	})
	if err != nil {
		t.Fatal(err)
	}
	if totals["play"] != 2 || totals["apk"] != 3 || totals["ios"] != 3 {
		t.Fatalf("totals = %v", totals)
	}
	if _, err := os.Stat(filepath.Join(out, "play", "ads.ghbl")); !os.IsNotExist(err) {
		t.Fatal("ads.ghbl must not exist for play")
	}
	for _, b := range []string{"apk", "ios"} {
		if _, err := os.Stat(filepath.Join(out, b, "ads.ghbl")); err != nil {
			t.Fatalf("ads.ghbl missing for %s", b)
		}
	}
	for _, b := range config.Builds {
		var m manifest.Manifest
		data, err := os.ReadFile(filepath.Join(out, b, "manifest.json"))
		if err != nil {
			t.Fatal(err)
		}
		if err := json.Unmarshal(data, &m); err != nil {
			t.Fatal(err)
		}
		if m.GeneratedAt != "2026-01-02T03:04:05Z" {
			t.Errorf("generatedAt = %s", m.GeneratedAt)
		}
		for _, e := range m.Lists {
			if !config.Contains(e.AllowedIn, b) {
				t.Errorf("manifest %s lists %s which is not allowed", b, e.ID)
			}
			file, err := os.ReadFile(filepath.Join(out, b, e.File))
			if err != nil {
				t.Fatal(err)
			}
			if manifest.SHA256(file) != e.SHA256 || ghbl.Count(file) != e.Count {
				t.Errorf("%s/%s: sha or count mismatch", b, e.ID)
			}
		}
	}
	data, _ := os.ReadFile(filepath.Join(out, "play", "manifest.json"))
	var m manifest.Manifest
	json.Unmarshal(data, &m)
	if len(m.Lists) != 1 || m.Lists[0].ID != "adult" {
		t.Fatalf("play manifest = %+v", m.Lists)
	}
}

func TestBuildDefaultOnPerBuild(t *testing.T) {
	out := t.TempDir()
	if _, err := Build(context.Background(), testSource, testLists, Options{Out: out}); err != nil {
		t.Fatal(err)
	}
	data, _ := os.ReadFile(filepath.Join(out, "apk", "manifest.json"))
	var m manifest.Manifest
	json.Unmarshal(data, &m)
	got := m.Lists[0].DefaultOn
	if !got["apk"] || got["play"] || got["ios"] {
		t.Fatalf("defaultOn = %v (play is not allowed so it must be false)", got)
	}
}

func TestBuildRemovesStaleFiles(t *testing.T) {
	out := t.TempDir()
	stale := filepath.Join(out, "play", "ads.ghbl")
	os.MkdirAll(filepath.Dir(stale), 0o755)
	os.WriteFile(stale, []byte("old"), 0o644)
	if _, err := Build(context.Background(), testSource, testLists, Options{Out: out}); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(stale); !os.IsNotExist(err) {
		t.Fatal("stale file kept")
	}
}

func TestBuildContentAndDedupe(t *testing.T) {
	out := t.TempDir()
	if _, err := Build(context.Background(), testSource, testLists, Options{Out: out}); err != nil {
		t.Fatal(err)
	}
	got, _ := os.ReadFile(filepath.Join(out, "play", "adult.ghbl"))
	want := ghbl.Encode([]uint64{ghbl.Hash("a.example.com"), ghbl.Hash("b.example.com")})
	if !bytes.Equal(got, want) {
		t.Fatal("adult.ghbl content differs")
	}
}

func TestBuildFailsOnMissingSourceOrEmptyList(t *testing.T) {
	l := []config.List{{ID: "x", Format: "domains", Sources: []string{"nope"}, AllowedIn: config.Builds}}
	if _, err := Build(context.Background(), testSource, l, Options{Out: t.TempDir()}); err == nil {
		t.Fatal("want error for missing source")
	}
	src := fakeSource{"e": "# nothing\n"}
	l = []config.List{{ID: "x", Format: "domains", Sources: []string{"e"}, AllowedIn: config.Builds}}
	if _, err := Build(context.Background(), src, l, Options{Out: t.TempDir()}); err == nil {
		t.Fatal("want error for empty list")
	}
}

func TestBuildWritesObserveKind(t *testing.T) {
	lists := []config.List{{ID: "hints", Category: "ads", Kind: "observe", Format: "domains", Sources: []string{"ads.txt"},
		License: "AGPL-3.0", Attribution: "x", AllowedIn: []string{"play"}, DefaultOn: []string{"play"}}}
	out := t.TempDir()
	if _, err := Build(context.Background(), testSource, lists, Options{Out: out}); err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(filepath.Join(out, "play", "manifest.json"))
	if err != nil {
		t.Fatal(err)
	}
	var m manifest.Manifest
	if err := json.Unmarshal(data, &m); err != nil {
		t.Fatal(err)
	}
	if len(m.Lists) != 1 || m.Lists[0].Kind != "observe" || !m.Lists[0].DefaultOn["play"] {
		t.Fatalf("play manifest = %+v", m.Lists)
	}
	if _, err := os.Stat(filepath.Join(out, "apk", "hints.ghbl")); !os.IsNotExist(err) {
		t.Fatal("hints.ghbl must not exist for apk")
	}
}

// Every entry of the curated never-block list must survive normalization (decision 0032).
func TestRepoNeverBlockListParsesCleanly(t *testing.T) {
	l := config.List{ID: "never-block", Format: "domains", Sources: []string{"blocklists/curated/never-block.txt"}}
	hashes, rejected, err := Hashes(context.Background(), fetchRepo{}, l)
	if err != nil {
		t.Fatal(err)
	}
	if rejected != 0 {
		t.Fatalf("%d entries rejected", rejected)
	}
	want := map[uint64]string{}
	for _, d := range []string{"connectivitycheck.gstatic.com", "pub.3gppnetwork.org", "time.android.com", "play.googleapis.com", "github.com"} {
		want[ghbl.Hash(d)] = d
	}
	for _, h := range hashes {
		delete(want, h)
	}
	if len(want) != 0 {
		t.Fatalf("missing entries: %v", want)
	}
	for _, d := range []string{"google.com", "googleapis.com", "gstatic.com", "googleusercontent.com", "githubusercontent.com"} {
		for _, h := range hashes {
			if h == ghbl.Hash(d) {
				t.Errorf("%s is too broad for an allow list", d)
			}
		}
	}
}

type fetchRepo struct{}

func (fetchRepo) Fetch(_ context.Context, s string) ([]byte, error) {
	return os.ReadFile(filepath.Join("..", "..", "..", "..", filepath.FromSlash(s)))
}

// Decision 0034: extras ship in every build next to the lists, with their sha256 in the manifest.
func TestBuildWritesExtras(t *testing.T) {
	out := t.TempDir()
	extras := []Extra{
		{ID: ExtraSafeSearch, File: "safesearch.json", Data: []byte(`{"version":1,"rules":[]}`)},
		{ID: ExtraAdRules, File: "ad_rules.json", Data: []byte(`{"version":2}`)},
	}
	if _, err := Build(context.Background(), testSource, testLists, Options{Out: out, Extras: extras}); err != nil {
		t.Fatal(err)
	}
	for _, b := range config.Builds {
		var m manifest.Manifest
		data, _ := os.ReadFile(filepath.Join(out, b, "manifest.json"))
		if err := json.Unmarshal(data, &m); err != nil {
			t.Fatal(err)
		}
		if len(m.Extras) != 2 || m.Extras[0].ID != ExtraSafeSearch || m.Extras[1].ID != ExtraAdRules {
			t.Fatalf("%s extras = %+v", b, m.Extras)
		}
		for i, e := range m.Extras {
			file, err := os.ReadFile(filepath.Join(out, b, e.File))
			if err != nil {
				t.Fatal(err)
			}
			if !bytes.Equal(file, extras[i].Data) || manifest.SHA256(file) != e.SHA256 {
				t.Errorf("%s/%s: content or sha256 differs", b, e.File)
			}
		}
	}
}

func TestBuildRejectsBadExtras(t *testing.T) {
	for name, extras := range map[string][]Extra{
		"noid":     {{File: "x.json"}},
		"dupid":    {{ID: "a", File: "x.json"}, {ID: "a", File: "y.json"}},
		"dupfile":  {{ID: "a", File: "x.json"}, {ID: "b", File: "x.json"}},
		"path":     {{ID: "a", File: "sub/x.json"}},
		"dotdot":   {{ID: "a", File: ".."}},
		"manifest": {{ID: "a", File: "manifest.json"}},
		"list":     {{ID: "a", File: "adult.ghbl"}},
		// Review 2026-12-16: reserved names belong to the manifest, the set pointer or their own extra.
		"current":    {{ID: "a", File: "CURRENT"}},
		"safesearch": {{ID: "a", File: "safesearch.json"}},
		"adrules":    {{ID: ExtraSafeSearch, File: "ad_rules.json"}},
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := Build(context.Background(), testSource, testLists, Options{Out: t.TempDir(), Extras: extras}); err == nil {
				t.Fatal("want error")
			}
		})
	}
}
