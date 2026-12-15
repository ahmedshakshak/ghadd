// Package adrules checks the header of ad_rules.json before it ships over the air (decision 0034).
// The app parses the full file strictly (docs/architecture/ad-rules-format.md); its unit tests
// parse the same file, so this is only a guard against shipping something that is not a rules file.
package adrules

import (
	"encoding/json"
	"fmt"
	"math"
)

// Header is the part of ad_rules.json the compiler reads.
type Header struct {
	Version       int `json:"version"`
	MinAppVersion int `json:"minAppVersion"`
}

// Check returns the header of data, or an error if data is not a JSON object with
// whole-number version and minAppVersion of at least 1.
func Check(data []byte) (Header, error) {
	var raw map[string]json.RawMessage
	if err := json.Unmarshal(data, &raw); err != nil {
		return Header{}, fmt.Errorf("ad rules: %w", err)
	}
	var h Header
	for key, dst := range map[string]*int{"version": &h.Version, "minAppVersion": &h.MinAppVersion} {
		v, ok := raw[key]
		if !ok {
			return Header{}, fmt.Errorf("ad rules: missing %s", key)
		}
		var f float64
		if err := json.Unmarshal(v, &f); err != nil {
			return Header{}, fmt.Errorf("ad rules: %s is not a number", key)
		}
		if f != math.Trunc(f) || f < 1 || f > math.MaxInt32 {
			return Header{}, fmt.Errorf("ad rules: %s must be a whole number from 1", key)
		}
		*dst = int(f)
	}
	return h, nil
}
