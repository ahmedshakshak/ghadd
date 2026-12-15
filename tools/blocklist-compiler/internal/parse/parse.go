// Package parse extracts raw domain candidates from list files.
package parse

import (
	"bufio"
	"fmt"
	"io"
	"strings"
)

// Parse returns unnormalized entries. Comments and blank lines are skipped.
func Parse(format string, r io.Reader) ([]string, error) {
	var line func(string) []string
	switch format {
	case "domains":
		line = domainsLine
	case "hosts":
		line = hostsLine
	case "adblock":
		line = adblockLine
	default:
		return nil, fmt.Errorf("unknown format %q", format)
	}
	var out []string
	sc := bufio.NewScanner(r)
	sc.Buffer(make([]byte, 0, 64*1024), 1024*1024)
	for sc.Scan() {
		out = append(out, line(strings.TrimSpace(strings.TrimPrefix(sc.Text(), "\xef\xbb\xbf")))...)
	}
	return out, sc.Err()
}

func stripComment(s string) string {
	if i := strings.Index(s, "#"); i >= 0 {
		s = s[:i]
	}
	return strings.TrimSpace(s)
}

func domainsLine(s string) []string {
	f := strings.Fields(stripComment(s))
	if len(f) == 0 {
		return nil
	}
	return f[:1]
}

func hostsLine(s string) []string {
	f := strings.Fields(stripComment(s))
	switch len(f) {
	case 0:
		return nil
	case 1:
		return f
	}
	return f[1:]
}

// adblockLine keeps only plain `||domain^` rules; exceptions, options and paths are skipped.
func adblockLine(s string) []string {
	if !strings.HasPrefix(s, "||") || strings.HasPrefix(s, "@@") {
		return nil
	}
	s = strings.TrimPrefix(s, "||")
	if !strings.HasSuffix(s, "^") {
		return nil
	}
	s = strings.TrimSuffix(s, "^")
	if s == "" || strings.ContainsAny(s, "/$*^|:") {
		return nil
	}
	return []string{s}
}
