package fetch

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sync/atomic"
	"testing"
)

func TestFetchHTTP(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/ok":
			w.Write([]byte("a.com\n"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	f := New(t.TempDir())
	got, err := f.Fetch(context.Background(), srv.URL+"/ok")
	if err != nil || string(got) != "a.com\n" {
		t.Fatalf("got %q, %v", got, err)
	}
	if _, err := f.Fetch(context.Background(), srv.URL+"/missing"); err == nil {
		t.Fatal("want error for 404")
	}
}

func TestFetchRetriesServerError(t *testing.T) {
	var n atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if n.Add(1) == 1 {
			http.Error(w, "boom", http.StatusBadGateway)
			return
		}
		w.Write([]byte("x.com\n"))
	}))
	defer srv.Close()
	got, err := New(t.TempDir()).Fetch(context.Background(), srv.URL)
	if err != nil || string(got) != "x.com\n" || n.Load() != 2 {
		t.Fatalf("got %q, %v, calls %d", got, err, n.Load())
	}
}

func TestFetchNoRetryOn404(t *testing.T) {
	var n atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n.Add(1)
		http.NotFound(w, r)
	}))
	defer srv.Close()
	New(t.TempDir()).Fetch(context.Background(), srv.URL)
	if n.Load() != 1 {
		t.Fatalf("calls = %d", n.Load())
	}
}

func TestFetchRelativePath(t *testing.T) {
	root := t.TempDir()
	os.MkdirAll(filepath.Join(root, "blocklists"), 0o755)
	os.WriteFile(filepath.Join(root, "blocklists", "x.txt"), []byte("hi"), 0o644)
	got, err := New(root).Fetch(context.Background(), "blocklists/x.txt")
	if err != nil || string(got) != "hi" {
		t.Fatalf("got %q, %v", got, err)
	}
}
