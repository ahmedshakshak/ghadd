package adrules

import (
	"os"
	"testing"
)

func TestCheck(t *testing.T) {
	h, err := Check([]byte(`{"version": 3, "minAppVersion": 1, "adScreens": []}`))
	if err != nil || h.Version != 3 || h.MinAppVersion != 1 {
		t.Fatalf("h = %+v, err %v", h, err)
	}
}

func TestCheckErrors(t *testing.T) {
	for name, s := range map[string]string{
		"notjson":   `nope`,
		"array":     `[1]`,
		"noversion": `{"minAppVersion": 1}`,
		"nomin":     `{"version": 1}`,
		"string":    `{"version": "1", "minAppVersion": 1}`,
		"fraction":  `{"version": 1.5, "minAppVersion": 1}`,
		"zero":      `{"version": 0, "minAppVersion": 1}`,
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := Check([]byte(s)); err == nil {
				t.Fatal("want error")
			}
		})
	}
}

func TestRepoAdRules(t *testing.T) {
	data, err := os.ReadFile("../../../../android/feature/shield/src/main/assets/ad_rules.json")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Check(data); err != nil {
		t.Fatal(err)
	}
}
