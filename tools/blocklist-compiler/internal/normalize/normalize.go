// Package normalize implements the domain rules of blocklist-format.md.
package normalize

import (
	"errors"
	"net/netip"
	"strings"

	"golang.org/x/net/idna"
)

var ErrRejected = errors.New("rejected entry")

var reserved = map[string]bool{
	"localhost":             true,
	"localhost.localdomain": true,
	"local":                 true,
	"broadcasthost":         true,
	"0.0.0.0":               true,
}

// Domain returns the normalized name, or ErrRejected.
func Domain(raw string) (string, error) {
	s := strings.TrimSpace(raw)
	s = strings.TrimPrefix(s, "||")
	s = strings.TrimSuffix(s, "^")
	s = strings.TrimSpace(s)
	s = strings.TrimPrefix(s, "*.")
	s = strings.TrimSuffix(s, ".")
	s = asciiLower(s)
	if s == "" || strings.ContainsAny(s, " \t") {
		return "", ErrRejected
	}
	if !isASCII(s) {
		p, err := idna.Lookup.ToASCII(s)
		if err != nil {
			return "", ErrRejected
		}
		s = asciiLower(p)
	}
	if s == "" || reserved[s] {
		return "", ErrRejected
	}
	if _, err := netip.ParseAddr(s); err == nil {
		return "", ErrRejected
	}
	return s, nil
}

func asciiLower(s string) string {
	b := []byte(s)
	for i, c := range b {
		if c >= 'A' && c <= 'Z' {
			b[i] = c + 32
		}
	}
	return string(b)
}

func isASCII(s string) bool {
	for i := 0; i < len(s); i++ {
		if s[i] >= 0x80 {
			return false
		}
	}
	return true
}
