package manifest

import (
	"encoding/json"
	"testing"
	"time"
)

func TestManifestJSON(t *testing.T) {
	at := time.Date(2026, 12, 15, 3, 4, 5, 0, time.FixedZone("x", 3600))
	m := New(at, []Entry{{
		ID: "a", Category: "adult", File: "a.ghbl", Count: 2, SHA256: SHA256([]byte("x")),
		License: "MIT", Attribution: "me", Kind: "block",
		DefaultOn: map[string]bool{"play": true, "apk": false, "ios": false},
		AllowedIn: []string{"play"},
	}})
	b, err := m.JSON()
	if err != nil {
		t.Fatal(err)
	}
	var got map[string]any
	if err := json.Unmarshal(b, &got); err != nil {
		t.Fatal(err)
	}
	if got["formatVersion"].(float64) != 1 {
		t.Error("formatVersion")
	}
	if got["generatedAt"] != "2026-12-15T02:04:05Z" {
		t.Errorf("generatedAt = %v", got["generatedAt"])
	}
	l := got["lists"].([]any)[0].(map[string]any)
	for _, k := range []string{"id", "category", "file", "count", "sha256", "license", "attribution", "kind", "defaultOn", "allowedIn"} {
		if _, ok := l[k]; !ok {
			t.Errorf("missing key %s", k)
		}
	}
	if l["sha256"] != "2d711642b726b04401627ca9fbac32f5c8530fb1903cc4db02258717921a4881" {
		t.Errorf("sha256 = %v", l["sha256"])
	}
}

func TestEmptyListsIsArray(t *testing.T) {
	b, _ := New(time.Unix(0, 0), nil).JSON()
	var got struct{ Lists []Entry }
	if err := json.Unmarshal(b, &got); err != nil || got.Lists == nil {
		t.Fatalf("lists = %v, %v", got.Lists, err)
	}
}
