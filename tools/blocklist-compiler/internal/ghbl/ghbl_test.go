package ghbl

import (
	"encoding/binary"
	"encoding/json"
	"os"
	"strconv"
	"testing"
)

type vectors struct {
	Vectors []struct {
		Domain  string `json:"domain"`
		Fnv1a64 string `json:"fnv1a64"`
		Hex     string `json:"hex"`
	} `json:"vectors"`
}

func TestHashVectors(t *testing.T) {
	data, err := os.ReadFile("../../../../docs/architecture/blocklist-test-vectors.json")
	if err != nil {
		t.Fatal(err)
	}
	var v vectors
	if err := json.Unmarshal(data, &v); err != nil {
		t.Fatal(err)
	}
	if len(v.Vectors) != 7 {
		t.Fatalf("got %d vectors, want 7", len(v.Vectors))
	}
	for _, tc := range v.Vectors {
		want, err := strconv.ParseUint(tc.Fnv1a64, 10, 64)
		if err != nil {
			t.Fatal(err)
		}
		if got := Hash(tc.Domain); got != want {
			t.Errorf("Hash(%q) = %d, want %d", tc.Domain, got, want)
		}
		if got := strconv.FormatUint(Hash(tc.Domain), 16); len(got) == 16 && got != tc.Hex {
			t.Errorf("Hash(%q) hex = %s, want %s", tc.Domain, got, tc.Hex)
		}
	}
}

func TestEncodeHeader(t *testing.T) {
	b := Encode([]uint64{3, 1, 2})
	if string(b[:4]) != "GHBL" {
		t.Fatalf("magic = %q", b[:4])
	}
	if v := binary.LittleEndian.Uint16(b[4:]); v != 1 {
		t.Errorf("version = %d", v)
	}
	if f := binary.LittleEndian.Uint16(b[6:]); f != 0 {
		t.Errorf("flags = %d", f)
	}
	if n := binary.LittleEndian.Uint64(b[8:]); n != 3 {
		t.Errorf("count = %d", n)
	}
	if len(b) != 16+8*3 {
		t.Errorf("len = %d", len(b))
	}
}

func TestEncodeSortsAndDedupes(t *testing.T) {
	in := []uint64{0xff00000000000001, 5, 5, 1, 0xff00000000000001, 9}
	b := Encode(in)
	want := []uint64{1, 5, 9, 0xff00000000000001}
	if Count(b) != len(want) {
		t.Fatalf("count = %d", Count(b))
	}
	for i, w := range want {
		if got := binary.LittleEndian.Uint64(b[HeaderSize+8*i:]); got != w {
			t.Errorf("hash %d = %x, want %x", i, got, w)
		}
	}
	if in[0] != 0xff00000000000001 || in[1] != 5 {
		t.Error("input was modified")
	}
}

func TestEncodeLittleEndian(t *testing.T) {
	b := Encode([]uint64{0x0102030405060708})
	want := []byte{8, 7, 6, 5, 4, 3, 2, 1}
	for i, w := range want {
		if b[16+i] != w {
			t.Fatalf("byte %d = %d, want %d", i, b[16+i], w)
		}
	}
}

func TestEncodeEmpty(t *testing.T) {
	if b := Encode(nil); len(b) != 16 || Count(b) != 0 {
		t.Fatalf("empty encode = %v", b)
	}
}
