package compile

import (
	"bytes"
	"os"
	"strings"
	"testing"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/ghbl"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/normalize"
)

const goldenDir = "../../../../docs/architecture/"

func TestGoldenFixture(t *testing.T) {
	txt, err := os.ReadFile(goldenDir + "blocklist-golden.txt")
	if err != nil {
		t.Fatal(err)
	}
	var hashes []uint64
	for _, line := range strings.Fields(string(txt)) {
		d, err := normalize.Domain(line)
		if err != nil {
			t.Fatalf("%q: %v", line, err)
		}
		hashes = append(hashes, ghbl.Hash(d))
	}
	got := ghbl.Encode(hashes)
	if os.Getenv("GHBL_UPDATE_GOLDEN") == "1" {
		if err := os.WriteFile(goldenDir+"blocklist-golden.ghbl", got, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	want, err := os.ReadFile(goldenDir + "blocklist-golden.ghbl")
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, want) {
		t.Fatal("golden .ghbl differs from a fresh build")
	}
	if len(want) != 16+8*7 {
		t.Fatalf("golden size = %d", len(want))
	}
}
