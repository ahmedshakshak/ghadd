package release

import (
	"archive/zip"
	"bytes"
	"os"
	"path/filepath"
	"slices"
	"testing"
)

func build(t *testing.T, out, b string, files map[string]string) {
	t.Helper()
	dir := filepath.Join(out, b)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	for name, data := range files {
		if err := os.WriteFile(filepath.Join(dir, name), []byte(data), 0o644); err != nil {
			t.Fatal(err)
		}
	}
}

func TestPackageWritesZipAndPerFileAssets(t *testing.T) {
	out, dest := t.TempDir(), t.TempDir()
	build(t, out, "play", map[string]string{"manifest.json": "{}", "a.ghbl": "A", "safesearch.json": "S"})
	build(t, out, "apk", map[string]string{"manifest.json": "{}", "b.ghbl": "B"})
	got, err := Package(out, []string{"play", "apk"}, dest)
	if err != nil {
		t.Fatal(err)
	}
	want := []string{"play.zip", "play-a.ghbl", "play-manifest.json", "play-safesearch.json", "apk.zip", "apk-b.ghbl", "apk-manifest.json"}
	if !slices.Equal(got, want) {
		t.Fatalf("assets = %v", got)
	}
	if b, _ := os.ReadFile(filepath.Join(dest, "play-a.ghbl")); string(b) != "A" {
		t.Fatalf("play-a.ghbl = %q", b)
	}
	r, err := zip.OpenReader(filepath.Join(dest, "play.zip"))
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	var names []string
	for _, f := range r.File {
		names = append(names, f.Name)
	}
	if !slices.Equal(names, []string{"a.ghbl", "manifest.json", "safesearch.json"}) {
		t.Fatalf("zip entries = %v (must be flat, decision 0023)", names)
	}
}

func TestPackageRemovesStaleAssets(t *testing.T) {
	out, dest := t.TempDir(), t.TempDir()
	build(t, out, "play", map[string]string{"manifest.json": "{}"})
	stale := filepath.Join(dest, "play-removed-list.ghbl")
	os.WriteFile(stale, []byte("old"), 0o644)
	if _, err := Package(out, []string{"play"}, dest); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(stale); !os.IsNotExist(err) {
		t.Fatal("a stale asset would stay on the release")
	}
}

func TestPackageIsReproducible(t *testing.T) {
	out := t.TempDir()
	build(t, out, "play", map[string]string{"manifest.json": "{}", "a.ghbl": "A"})
	d1, d2 := t.TempDir(), t.TempDir()
	if _, err := Package(out, []string{"play"}, d1); err != nil {
		t.Fatal(err)
	}
	if _, err := Package(out, []string{"play"}, d2); err != nil {
		t.Fatal(err)
	}
	a, _ := os.ReadFile(filepath.Join(d1, "play.zip"))
	b, _ := os.ReadFile(filepath.Join(d2, "play.zip"))
	if !bytes.Equal(a, b) {
		t.Fatal("same input gave different zips")
	}
}

func TestPackageRejectsBadBuilds(t *testing.T) {
	out := t.TempDir()
	build(t, out, "play", map[string]string{"a.ghbl": "A"})
	if _, err := Package(out, []string{"play"}, t.TempDir()); err == nil {
		t.Fatal("want error without manifest.json")
	}
	out = t.TempDir()
	build(t, out, "play", map[string]string{"manifest.json": "{}"})
	os.MkdirAll(filepath.Join(out, "play", "sub"), 0o755)
	if _, err := Package(out, []string{"play"}, t.TempDir()); err == nil {
		t.Fatal("want error for a nested directory")
	}
}
