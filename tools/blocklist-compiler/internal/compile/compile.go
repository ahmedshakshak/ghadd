// Package compile turns lists.yaml into per-build .ghbl files and manifests.
package compile

import (
	"bytes"
	"context"
	"fmt"
	"os"
	"path/filepath"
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
		js, err := manifest.New(at, entries).JSON()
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
