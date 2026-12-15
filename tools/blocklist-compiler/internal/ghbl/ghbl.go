// Package ghbl hashes domains and encodes the .ghbl binary format.
package ghbl

import (
	"encoding/binary"
	"slices"
)

const (
	offsetBasis uint64 = 0xcbf29ce484222325
	prime       uint64 = 0x100000001b3
	HeaderSize         = 16
)

// Hash is FNV-1a 64-bit over the bytes of s.
func Hash(s string) uint64 {
	h := offsetBasis
	for i := 0; i < len(s); i++ {
		h ^= uint64(s[i])
		h *= prime
	}
	return h
}

// Encode sorts and dedupes hashes, then writes the v1 file. The input is not modified.
func Encode(hashes []uint64) []byte {
	h := slices.Clone(hashes)
	slices.Sort(h)
	h = slices.Compact(h)
	buf := make([]byte, HeaderSize+8*len(h))
	copy(buf, "GHBL")
	binary.LittleEndian.PutUint16(buf[4:], 1)
	binary.LittleEndian.PutUint16(buf[6:], 0)
	binary.LittleEndian.PutUint64(buf[8:], uint64(len(h)))
	for i, v := range h {
		binary.LittleEndian.PutUint64(buf[HeaderSize+8*i:], v)
	}
	return buf
}

// Count reads N from an encoded file.
func Count(file []byte) int {
	return int(binary.LittleEndian.Uint64(file[8:]))
}
