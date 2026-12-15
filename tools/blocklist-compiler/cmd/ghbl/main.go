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

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/adrules"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/checkurls"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/compile"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/config"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/fetch"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/release"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/safesearch"
)

func main() {
	cfgPath := flag.String("config", "blocklists/lists.yaml", "path to lists.yaml")
	root := flag.String("root", ".", "repo root for relative sources")
	out := flag.String("out", "dist/blocklists", "output directory")
	check := flag.Bool("check-urls", false, "only check that every source URL works")
	at := flag.String("generated-at", "", "RFC 3339 timestamp for the manifest (default: now)")
	ss := flag.String("safesearch", "", "path to safesearch.yaml (default: next to -config)")
	ad := flag.String("ad-rules", "", "path to ad_rules.json (default: the shield's asset under -root)")
	rel := flag.String("release", "", "also write release assets (zips and per-file assets) into this directory")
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

	if *ss == "" {
		*ss = filepath.Join(filepath.Dir(*cfgPath), "safesearch.yaml")
	}
	if *ad == "" {
		*ad = filepath.Join(*root, "android", "feature", "shield", "src", "main", "assets", "ad_rules.json")
	}
	extras, err := loadExtras(*ss, *ad)
	if err != nil {
		fatal(err)
	}

	opt := compile.Options{
		Out:    *out,
		Log:    func(f string, a ...any) { fmt.Printf(f+"\n", a...) },
		Extras: extras,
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
	for _, b := range config.Builds {
		fmt.Printf("build %-4s %8d domains\n", b, totals[b])
	}
	if *rel != "" {
		assets, err := release.Package(*out, config.Builds, *rel)
		if err != nil {
			fatal(err)
		}
		fmt.Printf("%d release assets in %s\n", len(assets), *rel)
	}
}

// loadExtras reads the files every build ships next to its lists (decision 0034).
func loadExtras(safeSearchYAML, adRulesJSON string) ([]compile.Extra, error) {
	y, err := os.ReadFile(safeSearchYAML)
	if err != nil {
		return nil, err
	}
	ss, err := safesearch.Compile(y)
	if err != nil {
		return nil, err
	}
	ad, err := os.ReadFile(adRulesJSON)
	if err != nil {
		return nil, err
	}
	h, err := adrules.Check(ad)
	if err != nil {
		return nil, err
	}
	fmt.Printf("ad rules version %d (min app version %d)\n", h.Version, h.MinAppVersion)
	return []compile.Extra{
		{ID: compile.ExtraSafeSearch, File: "safesearch.json", Data: ss},
		{ID: compile.ExtraAdRules, File: "ad_rules.json", Data: ad},
	}, nil
}

func fatal(err error) {
	fmt.Fprintln(os.Stderr, "ghbl:", err)
	os.Exit(1)
}
