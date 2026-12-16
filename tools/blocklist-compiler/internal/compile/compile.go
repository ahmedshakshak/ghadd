// Package compile turns lists.yaml into per-build .ghbl files and manifests.
package compile

import (
	"bytes"
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/config"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/ghbl"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/manifest"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/normalize"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/parse"
)

type Source interface {
	Fetch(ctx context.Context, src string) ([]byte, error)
}

type Options struct {
	Out string
	Now func() time.Time
	Log func(format string, args ...any)
	// Extras are copied into every build next to the lists and named in its manifest (decision 0034).
	Extras []Extra
}

// Extra ids. The app looks extras up by id.
const (
	ExtraSafeSearch = "safesearch"
	ExtraAdRules    = "ad-rules"
)

// Extra is a data file shipped with every build, such as safesearch.json.
type Extra struct {
	ID   string
	File string
	Data []byte
}

// reservedNames maps each file name the app gives a meaning to its only allowed extra id; ""
// means no extra may use it. The app checks the same names (decision 0041).
var reservedNames = map[string]string{
	"manifest.json":   "",
	"CURRENT":         "",
	"safesearch.json": ExtraSafeSearch,
	"ad_rules.json":   ExtraAdRules,
}

func checkExtras(extras []Extra) error {
	ids := map[string]bool{}
	files := map[string]bool{}
	for _, e := range extras {
		f := e.File
		if e.ID == "" || ids[e.ID] {
			return fmt.Errorf("extra %q: id empty or repeated", e.ID)
		}
		if f == "" || f == "." || f == ".." || strings.ContainsAny(f, "/\\") || files[f] {
			return fmt.Errorf("extra %s: file name %q must be flat and unique", e.ID, f)
		}
		if owner, ok := reservedNames[f]; (ok && owner != e.ID) || strings.HasSuffix(f, ".ghbl") {
			return fmt.Errorf("extra %s: file name %q clashes with the manifest, the set pointer, another extra or a list", e.ID, f)
		}
		ids[e.ID] = true
		files[f] = true
	}
	return nil
}

type compiled struct {
	list config.List
	file []byte
}

// Hashes parses and normalizes sources, returning unique hashes and the number of rejected entries.
func Hashes(ctx context.Context, src Source, l config.List) ([]uint64, int, error) {
	var hashes []uint64
	rejected := 0
	for _, s := range l.Sources {
		data, err := src.Fetch(ctx, s)
		if err != nil {
			return nil, 0, fmt.Errorf("list %s: %w", l.ID, err)
		}
		raw, err := parse.Parse(l.Format, bytes.NewReader(data))
		if err != nil {
			return nil, 0, fmt.Errorf("list %s: %w", l.ID, err)
		}
		for _, r := range raw {
			d, err := normalize.Domain(r)
			if err != nil {
				rejected++
				continue
			}
			hashes = append(hashes, ghbl.Hash(d))
		}
	}
	return hashes, rejected, nil
}

// Build compiles every list and writes the per-build output. It returns domain counts per build.
func Build(ctx context.Context, src Source, lists []config.List, opt Options) (map[string]int, error) {
	if opt.Now == nil {
		opt.Now = time.Now
	}
	if opt.Log == nil {
		opt.Log = func(string, ...any) {}
	}
	if err := checkExtras(opt.Extras); err != nil {
		return nil, err
	}
	var extras []manifest.Extra
	for _, e := range opt.Extras {
		extras = append(extras, manifest.Extra{ID: e.ID, File: e.File, SHA256: manifest.SHA256(e.Data)})
	}
	var done []compiled
	for _, l := range lists {
		hashes, rejected, err := Hashes(ctx, src, l)
		if err != nil {
			return nil, err
		}
		file := ghbl.Encode(hashes)
		if ghbl.Count(file) == 0 {
			return nil, fmt.Errorf("list %s: no domains after parsing", l.ID)
		}
		opt.Log("%-24s %8d domains, %d rejected", l.ID, ghbl.Count(file), rejected)
		done = append(done, compiled{l, file})
	}
	at := opt.Now()
	totals := map[string]int{}
	for _, b := range config.Builds {
		dir := filepath.Join(opt.Out, b)
		if err := os.RemoveAll(dir); err != nil {
			return nil, err
		}
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return nil, err
		}
		var entries []manifest.Entry
		for _, c := range done {
			if !config.Contains(c.list.AllowedIn, b) {
				continue
			}
			name := c.list.ID + ".ghbl"
			if err := os.WriteFile(filepath.Join(dir, name), c.file, 0o644); err != nil {
				return nil, err
			}
			entries = append(entries, entry(c, b, name))
			totals[b] += ghbl.Count(c.file)
		}
		for _, e := range opt.Extras {
			if err := os.WriteFile(filepath.Join(dir, e.File), e.Data, 0o644); err != nil {
				return nil, err
			}
		}
		js, err := manifest.New(at, entries, extras).JSON()
		if err != nil {
			return nil, err
		}
		if err := os.WriteFile(filepath.Join(dir, "manifest.json"), js, 0o644); err != nil {
			return nil, err
		}
	}
	return totals, nil
}

func entry(c compiled, build, file string) manifest.Entry {
	def := map[string]bool{}
	for _, b := range config.Builds {
		def[b] = config.Contains(c.list.AllowedIn, b) && config.Contains(c.list.DefaultOn, b)
	}
	return manifest.Entry{
		ID:          c.list.ID,
		Category:    c.list.Category,
		File:        file,
		Count:       ghbl.Count(c.file),
		SHA256:      manifest.SHA256(c.file),
		License:     c.list.License,
		Attribution: c.list.Attribution,
		Kind:        c.list.Kind,
		DefaultOn:   def,
		AllowedIn:   c.list.AllowedIn,
	}
}
