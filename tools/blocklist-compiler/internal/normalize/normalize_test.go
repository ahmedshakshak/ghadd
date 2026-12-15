package normalize

import "testing"

func TestDomain(t *testing.T) {
	tests := []struct {
		name, in, want string
		reject         bool
	}{
		{name: "plain", in: "example.com", want: "example.com"},
		{name: "trim", in: "  example.com\t", want: "example.com"},
		{name: "trailing dot", in: "example.com.", want: "example.com"},
		{name: "only one trailing dot", in: "example.com..", reject: false, want: "example.com."},
		{name: "lowercase", in: "ExAmPle.COM", want: "example.com"},
		{name: "wildcard", in: "*.example.com", want: "example.com"},
		{name: "adblock", in: "||example.com^", want: "example.com"},
		{name: "adblock wildcard", in: "||*.example.com^", want: "example.com"},
		{name: "idn", in: "bücher.example", want: "xn--bcher-kva.example"},
		{name: "idn upper", in: "BÜCHER.example", want: "xn--bcher-kva.example"},
		{name: "arabic idn", in: "مثال.إختبار", want: "xn--mgbh0fb.xn--kgbechtv"},
		{name: "already punycode", in: "xn--mgbh0fb.xn--kgbechtv", want: "xn--mgbh0fb.xn--kgbechtv"},
		{name: "single label", in: "a", want: "a"},
		{name: "underscore kept", in: "_dmarc.example.com", want: "_dmarc.example.com"},
		{name: "empty", in: "", reject: true},
		{name: "blank", in: "   ", reject: true},
		{name: "dot only", in: ".", reject: true},
		{name: "space inside", in: "a b.com", reject: true},
		{name: "ipv4", in: "192.168.1.1", reject: true},
		{name: "ipv6", in: "::1", reject: true},
		{name: "zero ip", in: "0.0.0.0", reject: true},
		{name: "localhost", in: "localhost", reject: true},
		{name: "localhost upper", in: "LOCALHOST", reject: true},
		{name: "localhost.localdomain", in: "localhost.localdomain", reject: true},
		{name: "local", in: "local", reject: true},
		{name: "broadcasthost", in: "broadcasthost", reject: true},
		{name: "invalid idn", in: "xn--.‍.com", reject: true},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got, err := Domain(tt.in)
			if tt.reject {
				if err == nil {
					t.Fatalf("Domain(%q) = %q, want rejection", tt.in, got)
				}
				return
			}
			if err != nil || got != tt.want {
				t.Fatalf("Domain(%q) = %q, %v; want %q", tt.in, got, err, tt.want)
			}
		})
	}
}
