package parse

import (
	"os"
	"reflect"
	"strings"
	"testing"
)

func TestParseFixtures(t *testing.T) {
	tests := []struct {
		format, file string
		want         []string
	}{
		{"domains", "domains.txt", []string{"example.com", "Ads.Example.org", "spaced.net", "bom.com"}},
		{"hosts", "hosts.txt", []string{"localhost", "ads.example.com", "a.example.net", "b.example.net", "ip6-localhost", "tab.example.com"}},
		{"adblock", "adblock.txt", []string{"ads.example.com", "Upper.Example.NET"}},
	}
	for _, tt := range tests {
		t.Run(tt.format, func(t *testing.T) {
			f, err := os.Open("../../testdata/" + tt.file)
			if err != nil {
				t.Fatal(err)
			}
			defer f.Close()
			got, err := Parse(tt.format, f)
			if err != nil {
				t.Fatal(err)
			}
			if !reflect.DeepEqual(got, tt.want) {
				t.Fatalf("got %q\nwant %q", got, tt.want)
			}
		})
	}
}

func TestParseUnknownFormat(t *testing.T) {
	if _, err := Parse("csv", strings.NewReader("a")); err == nil {
		t.Fatal("want error")
	}
}

func TestParseHostsSingleField(t *testing.T) {
	got, _ := Parse("hosts", strings.NewReader("lonely.example.com\n"))
	if !reflect.DeepEqual(got, []string{"lonely.example.com"}) {
		t.Fatalf("got %q", got)
	}
}
