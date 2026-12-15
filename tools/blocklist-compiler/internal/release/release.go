// Package release turns the compiled builds into GitHub release assets (decisions 0023, 0034):
// one <build>.zip per build for older apps, and every file of a build as its own asset
// <build>-<file>, so the app downloads only the lists it uses.
package release

import (
	"archive/zip"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"slices"
	"time"
)

// zipTime keeps zips identical when their content is identical. 1980 is the earliest zip date.
var zipTime = time.Date(1980, 1, 1, 0, 0, 0, 0, time.UTC)

// AssetName is the release asset name of file in build.
func AssetName(build, file string) string { return build + "-" + file }

// Package empties dest, then writes, for each build in builds, <dest>/<build>.zip and
// <dest>/<build>-<file> for every file in <out>/<build>. It returns the asset names it wrote,
// in a stable order. The workflow deletes release assets that are not in dest, so dest must
// hold nothing else.
func Package(out string, builds []string, dest string) ([]string, error) {
	if err := os.RemoveAll(dest); err != nil {
		return nil, err
	}
	if err := os.MkdirAll(dest, 0o755); err != nil {
		return nil, err
	}
	var written []string
	for _, b := range builds {
		dir := filepath.Join(out, b)
		entries, err := os.ReadDir(dir)
		if err != nil {
			return nil, err
		}
		var files []string
		for _, e := range entries {
			if !e.Type().IsRegular() {
				return nil, fmt.Errorf("build %s: %s is not a regular file; builds must be flat", b, e.Name())
			}
			files = append(files, e.Name())
		}
		slices.Sort(files)
		if !slices.Contains(files, "manifest.json") {
			return nil, fmt.Errorf("build %s: no manifest.json", b)
		}
		zipName := b + ".zip"
		if err := writeZip(filepath.Join(dest, zipName), dir, files); err != nil {
			return nil, err
		}
		written = append(written, zipName)
		for _, f := range files {
			name := AssetName(b, f)
			if err := copyFile(filepath.Join(dir, f), filepath.Join(dest, name)); err != nil {
				return nil, err
			}
			written = append(written, name)
		}
	}
	return written, nil
}

func writeZip(path, dir string, files []string) error {
	f, err := os.Create(path)
	if err != nil {
		return err
	}
	w := zip.NewWriter(f)
	for _, name := range files {
		h := &zip.FileHeader{Name: name, Method: zip.Deflate, Modified: zipTime}
		dst, err := w.CreateHeader(h)
		if err != nil {
			f.Close()
			return err
		}
		src, err := os.Open(filepath.Join(dir, name))
		if err != nil {
			f.Close()
			return err
		}
		_, err = io.Copy(dst, src)
		src.Close()
		if err != nil {
			f.Close()
			return err
		}
	}
	if err := w.Close(); err != nil {
		f.Close()
		return err
	}
	return f.Close()
}

func copyFile(src, dst string) error {
	data, err := os.ReadFile(src)
	if err != nil {
		return err
	}
	return os.WriteFile(dst, data, 0o644)
}
