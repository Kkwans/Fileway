package tailnet

import (
	"bytes"
	"context"
	"os"
	"path/filepath"
	"testing"

	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tailcfg"
)

func TestConfigurationDoesNotEnrollOrDial(t *testing.T) {
	n, err := NewNode(t.TempDir(), "nfb-test", bytes.Repeat([]byte{1}, 32))
	if err != nil {
		t.Fatal(err)
	}
	defer n.Close()
	s, err := n.Status(context.Background())
	if err != nil || s.State != "Configured" || s.AuthURL != "" || len(s.IPs) != 0 {
		t.Fatal(s, err)
	}
	if _, err := n.Client(context.Background()); err == nil {
		t.Fatal("client silently used system sockets before embedded login")
	}
}

func TestFailedInitializationCanRetryWithoutReplacingEncryptedIdentity(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "node")
	n, err := NewNode(dir, "nfb-test", bytes.Repeat([]byte{1}, 32))
	if err != nil {
		t.Fatal(err)
	}
	defer n.Close()
	// Fail before networking starts. A file cannot serve as a state directory.
	if err := os.WriteFile(dir, []byte("directory blocked"), 0600); err != nil {
		t.Fatal(err)
	}
	store := n.server.Store
	for i := 0; i < 2; i++ {
		previous := n.server
		if _, err := n.Start(context.Background()); err == nil {
			t.Fatal("accepted invalid state directory")
		}
		if n.server == previous || n.server.Store != store || n.local != nil || n.attempted {
			t.Fatal("failed startup retained sticky tsnet error or replaced identity")
		}
		if status, err := n.Status(context.Background()); err != nil || status.State != "Configured" || status.Authenticated {
			t.Fatal(status, err)
		}
	}
}

func TestPeerModeDoesNotMislabelRelayAsDirect(t *testing.T) {
	for _, c := range []struct {
		peer ipnstate.PeerStatus
		want string
	}{
		{ipnstate.PeerStatus{CurAddr: "peer.test:123"}, "direct"},
		{ipnstate.PeerStatus{PeerRelay: "relay.test:123:vni:1", CurAddr: "peer.test:123"}, "peer-relay"},
		{ipnstate.PeerStatus{Relay: "region"}, "derp"},
		{ipnstate.PeerStatus{}, "unknown"},
	} {
		if got := connectionMode(&c.peer); got != c.want {
			t.Fatal(got, c.want)
		}
	}
}

func TestCustomDerpRegionsAndPreferenceToggle(t *testing.T) {
	node := &tailcfg.DERPNode{Name: "1", RegionID: 901, HostName: "derp.example.com"}
	dm := &tailcfg.DERPMap{
		Regions: map[int]*tailcfg.DERPRegion{
			1:   {RegionID: 1, RegionCode: "nyc", RegionName: "New York City", Nodes: []*tailcfg.DERPNode{node}},
			20:  {RegionID: 20, RegionCode: "hkg", RegionName: "Hong Kong", Nodes: []*tailcfg.DERPNode{node}},
			905: {RegionID: 905, RegionCode: "bj", RegionName: "Beijing Self-Hosted", Nodes: []*tailcfg.DERPNode{node}},
			901: {RegionID: 901, RegionCode: "gz", RegionName: "", Nodes: []*tailcfg.DERPNode{node}},
			902: {RegionID: 902, RegionCode: "empty", RegionName: "No Nodes"},
			903: {RegionID: 903, RegionCode: "avoided", RegionName: "Avoided", Avoid: true, Nodes: []*tailcfg.DERPNode{node}},
		},
	}
	regions := customDerpRegions(dm)
	if len(regions) != 2 {
		t.Fatalf("expected 2 custom DERP regions, got %d: %+v", len(regions), regions)
	}
	if regions[0].ID != 901 || regions[0].Code != "gz" || regions[0].Name != "gz" || !regions[0].Custom {
		t.Fatalf("unexpected first custom region: %+v", regions[0])
	}
	if regions[1].ID != 905 || regions[1].Name != "Beijing Self-Hosted" || !regions[1].Custom {
		t.Fatalf("unexpected second custom region: %+v", regions[1])
	}
	if r := findDerpByCode(dm, "hkg"); r == nil || r.RegionID != 20 {
		t.Fatalf("expected lookup for hkg, got %+v", r)
	}
	if r := findDerpByCode(dm, "missing"); r != nil {
		t.Fatalf("expected nil for missing DERP code, got %+v", r)
	}

	n, err := NewNode(t.TempDir(), "nfb-test", bytes.Repeat([]byte{2}, 32))
	if err != nil {
		t.Fatal(err)
	}
	defer n.Close()
	s, err := n.Status(context.Background())
	if err != nil || !s.PreferCustomDerp {
		t.Fatalf("expected preferCustomDerp default true, got %+v (err=%v)", s, err)
	}
	s, err = n.SetPreferCustomDerp(context.Background(), false)
	if err != nil || s.PreferCustomDerp || s.ForceCustomDerp {
		t.Fatalf("expected preferCustomDerp false after toggle, got %+v (err=%v)", s, err)
	}
	s, err = n.SetDerpPolicy(context.Background(), false, true)
	if err != nil || !s.ForceCustomDerp || !s.PreferCustomDerp {
		t.Fatalf("expected forceCustomDerp true to imply preferCustomDerp true, got %+v (err=%v)", s, err)
	}
	s, err = n.SetDerpPolicy(context.Background(), true, false)
	if err != nil || s.ForceCustomDerp || !s.PreferCustomDerp {
		t.Fatalf("expected smart custom policy after reset, got %+v (err=%v)", s, err)
	}
}

func TestRetryDirectGuards(t *testing.T) {
	n, err := NewNode(t.TempDir(), "nfb-test", bytes.Repeat([]byte{3}, 32))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := n.RetryDirect(context.Background()); err == nil || err.Error() != "embedded network is not running" {
		t.Fatalf("expected not running error, got %v", err)
	}
	if _, err := n.SetDerpPolicy(context.Background(), true, true); err != nil {
		t.Fatal(err)
	}
	// Simulate local client present while forceCustomDerp is enabled.
	n.forceCustomDerp = true
	if _, err := n.RetryDirect(context.Background()); err == nil {
		t.Fatal("expected error when calling RetryDirect before start with forceCustomDerp")
	}
	if err := n.Close(); err != nil {
		t.Fatal(err)
	}
	if _, err := n.RetryDirect(context.Background()); err == nil || err.Error() != "embedded network is closed" {
		t.Fatalf("expected closed error, got %v", err)
	}
}
