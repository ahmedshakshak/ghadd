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

// Extra is a data file shipped next to the lists, such as safesearch.json or ad_rules.json
// (decision 0034). Readers fetch the ids they know and skip the rest.
type Extra struct {
	ID     string `json:"id"`
	File   string `json:"file"`
	SHA256 string `json:"sha256"`
}

type Manifest struct {
	FormatVersion int     `json:"formatVersion"`
	GeneratedAt   string  `json:"generatedAt"`
	Lists         []Entry `json:"lists"`
	// Optional. Absent in manifests written before decision 0034.
	Extras []Extra `json:"extras,omitempty"`
}

func New(at time.Time, lists []Entry, extras []Extra) Manifest {
	if lists == nil {
		lists = []Entry{}
	}
	return Manifest{FormatVersion: 1, GeneratedAt: at.UTC().Format(time.RFC3339), Lists: lists, Extras: extras}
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
