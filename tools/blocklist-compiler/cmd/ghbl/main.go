// Command ghbl compiles blocklists/lists.yaml into .ghbl files and manifests.
package main

import (
	"context"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"path/filepath"
	"time"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/checkurls"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/compile"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/config"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/fetch"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/safesearch"
)

func main() {
	cfgPath := flag.String("config", "blocklists/lists.yaml", "path to lists.yaml")
	root := flag.String("root", ".", "repo root for relative sources")
	out := flag.String("out", "dist/blocklists", "output directory")
	check := flag.Bool("check-urls", false, "only check that every source URL works")
	at := flag.String("generated-at", "", "RFC 3339 timestamp for the manifest (default: now)")
	ss := flag.String("safesearch", "", "path to safesearch.yaml (default: next to -config)")
	flag.Parse()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()

	lists, err := config.Load(*cfgPath)
	if err != nil {
		fatal(err)
	}

	if *check {
		failed := checkurls.Print(os.Stdout, checkurls.Run(ctx, checkurls.DefaultClient(), lists))
		if failed > 0 {
			fmt.Fprintf(os.Stderr, "%d URL(s) failed\n", failed)
			os.Exit(1)
		}
		return
	}

	opt := compile.Options{
		Out: *out,
		Log: func(f string, a ...any) { fmt.Printf(f+"\n", a...) },
	}
	if *at != "" {
		t, err := time.Parse(time.RFC3339, *at)
		if err != nil {
			fatal(err)
		}
		opt.Now = func() time.Time { return t }
	}
	totals, err := compile.Build(ctx, fetch.New(*root), lists, opt)
	if err != nil {
		fatal(err)
	}
	if *ss == "" {
		*ss = filepath.Join(filepath.Dir(*cfgPath), "safesearch.yaml")
	}
	if err := safesearch.WriteAll(*ss, *out, config.Builds); err != nil {
		fatal(err)
	}
	for _, b := range config.Builds {
		fmt.Printf("build %-4s %8d domains\n", b, totals[b])
	}
}

func fatal(err error) {
	fmt.Fprintln(os.Stderr, "ghbl:", err)
	os.Exit(1)
}
