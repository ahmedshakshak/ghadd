package checkurls

import (
	"bytes"
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/config"
)

func TestRunAndPrint(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/ok" {
			w.Write([]byte("a.com\nb.com\n"))
			return
		}
		http.NotFound(w, r)
	}))
	defer srv.Close()
	lists := []config.List{
		{ID: "good", Sources: []string{srv.URL + "/ok", "blocklists/local.txt"}},
		{ID: "bad", Sources: []string{srv.URL + "/gone"}},
	}
	res := Run(context.Background(), srv.Client(), lists)
	if len(res) != 2 {
		t.Fatalf("got %d results, local path must be skipped", len(res))
	}
	var buf bytes.Buffer
	if failed := Print(&buf, res); failed != 1 {
		t.Fatalf("failed = %d", failed)
	}
	out := buf.String()
	if !strings.Contains(out, "lines=2") || !strings.Contains(out, "FAIL") {
		t.Fatalf("table:\n%s", out)
	}
}
