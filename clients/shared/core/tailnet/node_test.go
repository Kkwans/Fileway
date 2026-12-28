package tailnet

import "testing"

func TestClassifyDirectEndpoint(t *testing.T) {
	cases := []struct {
		endpoint string
		want     string
	}{
		{"192.168.5.110:41641", "lan"},
		{"10.0.0.5:41641", "lan"},
		{"172.16.10.2:41641", "lan"},
		{"127.0.0.1:41641", "lan"},
		{"[fd00::1]:41641", "lan"},
		{"[fe80::1%eth0]:41641", "lan"},
		{"[240e:390:1234::1]:41641", "ipv6"},
		{"[::ffff:192.168.1.10]:41641", "lan"},
		{"[::ffff:1.2.3.4]:41641", "ipv4"},
		{"1.2.3.4:41641", "ipv4"},
		{"100.64.1.2:41641", "ipv4"},
		{"", ""},
		{"not-an-endpoint", ""},
	}
	for _, tc := range cases {
		if got := classifyDirectEndpoint(tc.endpoint); got != tc.want {
			t.Errorf("classifyDirectEndpoint(%q) = %q, want %q", tc.endpoint, got, tc.want)
		}
	}
}
