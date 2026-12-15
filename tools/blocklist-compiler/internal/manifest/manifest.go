// Package manifest builds manifest.json.
package manifest

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"time"
)

type Entry struct {
	ID          string          `json:"id"`
	Category    string          `json:"category"`
	File        string          `json:"file"`
	Count       int             `json:"count"`
	SHA256      string          `json:"sha256"`
	License     string          `json:"license"`
	Attribution string          `json:"attribution"`
	Kind        string          `json:"kind"`
	DefaultOn   map[string]bool `json:"defaultOn"`
	AllowedIn   []string        `json:"allowedIn"`
}

type Manifest struct {
	FormatVersion int     `json:"formatVersion"`
	GeneratedAt   string  `json:"generatedAt"`
	Lists         []Entry `json:"lists"`
}

func New(at time.Time, lists []Entry) Manifest {
	if lists == nil {
		lists = []Entry{}
	}
	return Manifest{FormatVersion: 1, GeneratedAt: at.UTC().Format(time.RFC3339), Lists: lists}
}

func (m Manifest) JSON() ([]byte, error) {
	b, err := json.MarshalIndent(m, "", "  ")
	if err != nil {
		return nil, err
	}
	return append(b, '\n'), nil
}

func SHA256(data []byte) string {
	s := sha256.Sum256(data)
	return hex.EncodeToString(s[:])
}
