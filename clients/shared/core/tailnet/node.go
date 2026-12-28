package tailnet

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"path/filepath"
	"sort"
	"sync"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/envknob"
	"tailscale.com/ipn"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
)

type DerpRegion struct {
	ID     int    `json:"id"`
	Code   string `json:"code"`
	Name   string `json:"name"`
	Custom bool   `json:"custom"`
}

type Connection struct {
	IP            string `json:"ip"`
	Mode          string `json:"mode"`
	DirectKind    string `json:"directKind,omitempty"`
	RelayCode     string `json:"relayCode,omitempty"`
	RelayName     string `json:"relayName,omitempty"`
	RelayRegionID int    `json:"relayRegionId,omitempty"`
	RelayCustom   bool   `json:"relayCustom,omitempty"`
	TxBytes       int64  `json:"txBytes"`
	RxBytes       int64  `json:"rxBytes"`
}
type PeerSpeedResult struct {
	IP            string  `json:"ip"`
	NodeName      string  `json:"nodeName,omitempty"`
	Mode          string  `json:"mode"`
	DirectKind    string  `json:"directKind,omitempty"`
	RelayCode     string  `json:"relayCode,omitempty"`
	RelayName     string  `json:"relayName,omitempty"`
	RelayRegionID int     `json:"relayRegionId,omitempty"`
	RelayCustom   bool    `json:"relayCustom,omitempty"`
	LatencyMs     float64 `json:"latencyMs"`
	Error         string  `json:"error,omitempty"`
}

type DerpSpeedResult struct {
	RegionID  int     `json:"regionId"`
	Code      string  `json:"code"`
	Name      string  `json:"name"`
	Custom    bool    `json:"custom"`
	LatencyMs float64 `json:"latencyMs"`
	Error     string  `json:"error,omitempty"`
}

type SpeedTestResult struct {
	MeasuredAtMs   int64             `json:"measuredAtMs"`
	HomeDerpCode   string            `json:"homeDerpCode,omitempty"`
	HomeDerpName   string            `json:"homeDerpName,omitempty"`
	HomeDerpCustom bool              `json:"homeDerpCustom,omitempty"`
	Peers          []PeerSpeedResult `json:"peers,omitempty"`
	Derps          []DerpSpeedResult `json:"derps,omitempty"`
}

type Status struct {
	State            string       `json:"state"`
	Authenticated    bool         `json:"authenticated"`
	AuthURL          string       `json:"authUrl,omitempty"`
	IPs              []string     `json:"ips,omitempty"`
	AcceptSubnets    bool         `json:"acceptSubnets"`
	Health           []string     `json:"health,omitempty"`
	Connections      []Connection `json:"connections,omitempty"`
	HomeDerpID       int          `json:"homeDerpId,omitempty"`
	HomeDerpCode     string       `json:"homeDerpCode,omitempty"`
	HomeDerpName     string       `json:"homeDerpName,omitempty"`
	HomeDerpCustom   bool         `json:"homeDerpCustom,omitempty"`
	PreferCustomDerp bool         `json:"preferCustomDerp"`
	ForceCustomDerp  bool         `json:"forceCustomDerp"`
	CustomDerps      []DerpRegion `json:"customDerps,omitempty"`
}

type Node struct {
	mu               sync.Mutex
	server           *tsnet.Server
	local            *local.Client
	attempted        bool
	closed           bool
	preferCustomDerp bool
	forceCustomDerp  bool
	appliedDerpID    int
	appliedForceDerp bool
	hasAppliedDerp   bool
	newServer        func() *tsnet.Server
}

func NewNode(dir, hostname string, key []byte) (*Node, error) {
	if !filepath.IsAbs(dir) || hostname == "" {
		return nil, errors.New("invalid embedded node configuration")
	}
	if err := preparePlatformNode(dir); err != nil {
		return nil, err
	}
	store, err := NewEncryptedStore(filepath.Join(dir, "node.state"), key)
	if err != nil {
		return nil, err
	}
	quiet := func(string, ...any) {}
	newServer := func() *tsnet.Server {
		return &tsnet.Server{Dir: dir, Hostname: hostname, Store: store, Logf: quiet, UserLogf: quiet}
	}
	return &Node{server: newServer(), preferCustomDerp: true, newServer: newServer}, nil
}

func (n *Node) Start(ctx context.Context) (Status, error) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.closed {
		return Status{}, errors.New("embedded network is closed")
	}
	if ctx.Err() != nil {
		return Status{}, ctx.Err()
	}
	n.attempted = true
	if err := startEmbeddedServer(n.server); err != nil {
		// tsnet caches init errors with sync.Once. Retrying that instance can
		// never recover; retain the encrypted identity and create a new server.
		// Upstream Close dereferences Sys; an early directory error has no
		// system/resources yet and must not be passed to Close.
		if n.server.Sys() != nil {
			_ = n.server.Close()
		}
		n.server = n.newServer()
		n.attempted = false
		n.hasAppliedDerp = false
		return Status{}, errors.New("cannot start embedded network")
	}
	lc, err := n.server.LocalClient()
	if err != nil {
		return Status{}, errors.New("cannot control embedded network")
	}
	n.local = lc
	if _, err := lc.EditPrefs(ctx, &ipn.MaskedPrefs{Prefs: ipn.Prefs{RouteAll: true, WantRunning: true}, RouteAllSet: true, WantRunningSet: true}); err != nil {
		return Status{}, errors.New("cannot enable approved subnet routes")
	}
	n.hasAppliedDerp = false
	status, err := n.statusLocked(ctx)
	if err != nil {
		return Status{}, err
	}
	// Start is idempotent in tsnet. After an explicit logout, request a new
	// interactive flow rather than relying on the first initialization again.
	if status.State == "NeedsLogin" && status.AuthURL == "" {
		if err := lc.StartLoginInteractive(ctx); err != nil {
			return Status{}, errors.New("cannot open embedded login flow")
		}
		return n.statusLocked(ctx)
	}
	return status, nil
}

func (n *Node) SetPreferCustomDerp(ctx context.Context, prefer bool) (Status, error) {
	n.mu.Lock()
	force := n.forceCustomDerp
	n.mu.Unlock()
	return n.SetDerpPolicy(ctx, prefer, force)
}

func (n *Node) SetDerpPolicy(ctx context.Context, preferCustom, forceCustom bool) (Status, error) {
	n.mu.Lock()
	defer n.mu.Unlock()
	n.preferCustomDerp = preferCustom || forceCustom
	n.forceCustomDerp = forceCustom
	if n.closed {
		return Status{State: "Closed", PreferCustomDerp: n.preferCustomDerp, ForceCustomDerp: n.forceCustomDerp}, nil
	}
	if n.local == nil {
		return Status{State: "Configured", PreferCustomDerp: n.preferCustomDerp, ForceCustomDerp: n.forceCustomDerp}, nil
	}
	n.applyDerpPreferenceLocked(ctx, nil)
	return n.statusLocked(ctx)
}

func customDerpRegions(dm *tailcfg.DERPMap) []DerpRegion {
	if dm == nil || len(dm.Regions) == 0 {
		return nil
	}
	var custom []DerpRegion
	for _, r := range dm.Regions {
		if r == nil || r.RegionID < 900 || r.Avoid || len(r.Nodes) == 0 {
			continue
		}
		name := r.RegionName
		if name == "" {
			name = r.RegionCode
		}
		custom = append(custom, DerpRegion{
			ID:     r.RegionID,
			Code:   r.RegionCode,
			Name:   name,
			Custom: true,
		})
	}
	sort.Slice(custom, func(i, j int) bool { return custom[i].ID < custom[j].ID })
	return custom
}

func findDerpByCode(dm *tailcfg.DERPMap, code string) *tailcfg.DERPRegion {
	if dm == nil || code == "" {
		return nil
	}
	for _, r := range dm.Regions {
		if r != nil && r.RegionCode == code {
			return r
		}
	}
	return nil
}

func (n *Node) applyDerpPreferenceLocked(ctx context.Context, dm *tailcfg.DERPMap) {
	if n.local == nil || n.closed {
		return
	}
	sys := n.server.Sys()
	if sys == nil {
		return
	}
	mc, ok := sys.MagicSock.GetOK()
	if !ok || mc == nil {
		return
	}
	if dm == nil {
		var err error
		dm, err = n.local.CurrentDERPMap(ctx)
		if err != nil {
			return
		}
	}
	custom := customDerpRegions(dm)
	effectiveForce := n.forceCustomDerp && len(custom) > 0
	target := 0
	if (n.preferCustomDerp || effectiveForce) && len(custom) > 0 {
		target = custom[0].ID
	}
	if n.hasAppliedDerp && n.appliedDerpID == target && n.appliedForceDerp == effectiveForce {
		return
	}
	forceChanged := n.hasAppliedDerp && n.appliedForceDerp != effectiveForce
	if effectiveForce {
		envknob.Setenv("TS_DEBUG_NEVER_DIRECT_UDP", "true")
	} else {
		envknob.Setenv("TS_DEBUG_NEVER_DIRECT_UDP", "false")
	}
	mc.DebugForcePreferDERP(target)
	n.appliedDerpID = target
	n.appliedForceDerp = effectiveForce
	n.hasAppliedDerp = true
	if effectiveForce {
		mc.ReSTUN("force-custom-derp")
	} else {
		mc.ReSTUN("custom-derp")
	}
	if forceChanged {
		mc.Rebind()
	}
	if monitor, ok := sys.NetMon.GetOK(); ok && monitor != nil {
		monitor.InjectEvent()
	}
}

func (n *Node) SpeedTest(ctx context.Context) (SpeedTestResult, error) {
	n.mu.Lock()
	if n.closed {
		n.mu.Unlock()
		return SpeedTestResult{}, errors.New("embedded network is closed")
	}
	lc := n.local
	n.mu.Unlock()
	if lc == nil {
		return SpeedTestResult{}, errors.New("embedded network is not running")
	}

	probeCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()

	st, err := lc.Status(probeCtx)
	if err != nil {
		return SpeedTestResult{}, errors.New("cannot read embedded network status")
	}
	if st.BackendState != "Running" {
		return SpeedTestResult{}, errors.New("embedded network is not running")
	}
	dm, _ := lc.CurrentDERPMap(probeCtx)

	res := SpeedTestResult{
		MeasuredAtMs: time.Now().UnixMilli(),
	}
	if st.Self != nil && st.Self.Relay != "" {
		res.HomeDerpCode = st.Self.Relay
		if r := findDerpByCode(dm, st.Self.Relay); r != nil {
			res.HomeDerpName = r.RegionName
			if res.HomeDerpName == "" {
				res.HomeDerpName = r.RegionCode
			}
			res.HomeDerpCustom = r.RegionID >= 900
		}
	}

	type peerTarget struct {
		ip   netip.Addr
		name string
	}
	var activePeers, fallbackPeers []peerTarget
	for _, p := range st.Peer {
		if p == nil || len(p.TailscaleIPs) == 0 {
			continue
		}
		name := p.HostName
		if name == "" {
			name = p.DNSName
		}
		if p.Active {
			activePeers = append(activePeers, peerTarget{ip: p.TailscaleIPs[0], name: name})
		} else if p.Online {
			fallbackPeers = append(fallbackPeers, peerTarget{ip: p.TailscaleIPs[0], name: name})
		}
	}
	sort.Slice(activePeers, func(i, j int) bool { return activePeers[i].ip.String() < activePeers[j].ip.String() })
	sort.Slice(fallbackPeers, func(i, j int) bool { return fallbackPeers[i].ip.String() < fallbackPeers[j].ip.String() })
	var peerTargets []peerTarget
	if len(activePeers) > 0 {
		if len(activePeers) > 4 {
			activePeers = activePeers[:4]
		}
		peerTargets = activePeers
	} else {
		if len(fallbackPeers) > 2 {
			fallbackPeers = fallbackPeers[:2]
		}
		peerTargets = fallbackPeers
	}

	var derpRegions []*tailcfg.DERPRegion
	seenDerp := map[int]bool{}
	if dm != nil {
		for _, r := range dm.Regions {
			if r == nil || r.RegionID < 900 || r.Avoid || len(r.Nodes) == 0 {
				continue
			}
			if !seenDerp[r.RegionID] {
				derpRegions = append(derpRegions, r)
				seenDerp[r.RegionID] = true
			}
		}
		if res.HomeDerpCode != "" {
			if hr := findDerpByCode(dm, res.HomeDerpCode); hr != nil && len(hr.Nodes) > 0 && !seenDerp[hr.RegionID] {
				derpRegions = append(derpRegions, hr)
				seenDerp[hr.RegionID] = true
			}
		}
	}
	sort.Slice(derpRegions, func(i, j int) bool {
		if (derpRegions[i].RegionID >= 900) != (derpRegions[j].RegionID >= 900) {
			return derpRegions[i].RegionID >= 900
		}
		return derpRegions[i].RegionID < derpRegions[j].RegionID
	})

	peersOut := make([]PeerSpeedResult, len(peerTargets))
	derpsOut := make([]DerpSpeedResult, len(derpRegions))
	var wg sync.WaitGroup

	for i, target := range peerTargets {
		wg.Add(1)
		go func(idx int, t peerTarget) {
			defer wg.Done()
			out := PeerSpeedResult{IP: t.ip.String(), NodeName: t.name, Mode: "unknown"}
			pingCtx, pingCancel := context.WithTimeout(probeCtx, 3*time.Second)
			defer pingCancel()
			pr, pingErr := lc.Ping(pingCtx, t.ip, tailcfg.PingDisco)
			if pingErr != nil {
				out.Error = pingErr.Error()
			} else if pr.Err != "" {
				out.Error = pr.Err
			} else {
				out.LatencyMs = pr.LatencySeconds * 1000
				if pr.PeerRelay != "" {
					out.Mode = "peer-relay"
				} else if pr.Endpoint != "" {
					out.Mode = "direct"
					out.DirectKind = classifyDirectEndpoint(pr.Endpoint)
				} else if pr.DERPRegionID != 0 || pr.DERPRegionCode != "" {
					out.Mode = "derp"
					out.RelayRegionID = pr.DERPRegionID
					out.RelayCode = pr.DERPRegionCode
					out.RelayCustom = pr.DERPRegionID >= 900
					if r := findDerpByCode(dm, pr.DERPRegionCode); r != nil {
						out.RelayRegionID = r.RegionID
						out.RelayName = r.RegionName
						if out.RelayName == "" {
							out.RelayName = r.RegionCode
						}
						out.RelayCustom = r.RegionID >= 900
					}
				}
			}
			peersOut[idx] = out
		}(i, target)
	}

	dialer := net.Dialer{Timeout: 3 * time.Second}
	for i, region := range derpRegions {
		wg.Add(1)
		go func(idx int, r *tailcfg.DERPRegion) {
			defer wg.Done()
			name := r.RegionName
			if name == "" {
				name = r.RegionCode
			}
			out := DerpSpeedResult{
				RegionID: r.RegionID,
				Code:     r.RegionCode,
				Name:     name,
				Custom:   r.RegionID >= 900,
			}
			node := r.Nodes[0]
			host := node.HostName
			if host == "" {
				host = node.IPv4
			}
			if host == "" {
				out.Error = "no endpoint"
				derpsOut[idx] = out
				return
			}
			port := "443"
			if node.DERPPort > 0 {
				port = fmt.Sprintf("%d", node.DERPPort)
			}
			start := time.Now()
			conn, dialErr := dialer.DialContext(probeCtx, "tcp", net.JoinHostPort(host, port))
			if dialErr != nil {
				out.Error = dialErr.Error()
			} else {
				out.LatencyMs = float64(time.Since(start).Microseconds()) / 1000.0
				_ = conn.Close()
			}
			derpsOut[idx] = out
		}(i, region)
	}

	wg.Wait()
	res.Peers = peersOut
	res.Derps = derpsOut
	return res, nil
}

// RetryDirect rebinds magicsock, triggers ReSTUN, and sends disco pings to
// active (or online) peers to encourage a P2P direct path upgrade.
func (n *Node) RetryDirect(ctx context.Context) (Status, error) {
	n.mu.Lock()
	if n.closed {
		n.mu.Unlock()
		return Status{}, errors.New("embedded network is closed")
	}
	if n.local == nil {
		n.mu.Unlock()
		return Status{}, errors.New("embedded network is not running")
	}
	if n.forceCustomDerp {
		n.mu.Unlock()
		return Status{}, errors.New("cannot retry direct while force custom DERP is enabled")
	}
	lc := n.local
	sys := n.server.Sys()
	n.mu.Unlock()

	if sys != nil {
		if mc, ok := sys.MagicSock.GetOK(); ok && mc != nil {
			mc.Rebind()
			mc.ReSTUN("retry-direct")
		}
		if monitor, ok := sys.NetMon.GetOK(); ok && monitor != nil {
			monitor.InjectEvent()
		}
	}

	probeCtx, cancel := context.WithTimeout(ctx, 3500*time.Millisecond)
	defer cancel()

	var targets []netip.Addr
	if st, err := lc.Status(probeCtx); err == nil && st.BackendState == "Running" {
		var active, fallback []netip.Addr
		for _, p := range st.Peer {
			if p == nil || len(p.TailscaleIPs) == 0 {
				continue
			}
			if p.Active {
				active = append(active, p.TailscaleIPs[0])
			} else if p.Online {
				fallback = append(fallback, p.TailscaleIPs[0])
			}
		}
		sort.Slice(active, func(i, j int) bool { return active[i].String() < active[j].String() })
		sort.Slice(fallback, func(i, j int) bool { return fallback[i].String() < fallback[j].String() })
		if len(active) > 0 {
			if len(active) > 4 {
				active = active[:4]
			}
			targets = active
		} else {
			if len(fallback) > 2 {
				fallback = fallback[:2]
			}
			targets = fallback
		}
	}

	if len(targets) > 0 {
		var wg sync.WaitGroup
		for _, ip := range targets {
			wg.Add(1)
			go func(addr netip.Addr) {
				defer wg.Done()
				pingCtx, pingCancel := context.WithTimeout(probeCtx, 2500*time.Millisecond)
				defer pingCancel()
				_, _ = lc.Ping(pingCtx, addr, tailcfg.PingDisco)
			}(ip)
		}
		wg.Wait()
	}

	n.mu.Lock()
	defer n.mu.Unlock()
	if n.closed {
		return Status{}, errors.New("embedded network is closed")
	}
	if n.local == nil {
		return Status{}, errors.New("embedded network is not running")
	}
	return n.statusLocked(ctx)
}

// Keep upstream initialization panics recoverable at the node boundary. The
// bridge's outer recovery alone would leave tsnet's initOnce irreversibly set.
func startEmbeddedServer(server *tsnet.Server) (err error) {
	defer func() {
		if recover() != nil {
			err = errors.New("embedded initialization failed")
		}
	}()
	return server.Start()
}

func (n *Node) Status(ctx context.Context) (Status, error) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.closed {
		return Status{State: "Closed", PreferCustomDerp: n.preferCustomDerp, ForceCustomDerp: n.forceCustomDerp}, nil
	}
	if n.local == nil {
		return Status{State: "Configured", PreferCustomDerp: n.preferCustomDerp, ForceCustomDerp: n.forceCustomDerp}, nil
	}
	return n.statusLocked(ctx)
}

func (n *Node) statusLocked(ctx context.Context) (Status, error) {
	ctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	s, err := n.local.Status(ctx)
	if err != nil {
		return Status{}, errors.New("cannot read embedded network status")
	}
	p, err := n.local.GetPrefs(ctx)
	if err != nil {
		return Status{}, errors.New("cannot read subnet preferences")
	}
	result := Status{
		State:            s.BackendState,
		AuthURL:          s.AuthURL,
		AcceptSubnets:    p.RouteAll,
		Health:           s.Health,
		PreferCustomDerp: n.preferCustomDerp,
		ForceCustomDerp:  n.forceCustomDerp,
	}
	result.Authenticated = p.Persist != nil && p.Persist.UserProfile.ID != 0
	if !p.WantRunning {
		result.State = "Stopped"
	}
	if result.State != "NeedsLogin" {
		result.AuthURL = ""
	}
	var dm *tailcfg.DERPMap
	if result.State == "Running" {
		if currentDM, dmErr := n.local.CurrentDERPMap(ctx); dmErr == nil {
			dm = currentDM
			result.CustomDerps = customDerpRegions(dm)
			n.applyDerpPreferenceLocked(ctx, dm)
		}
	}
	if s.Self != nil && s.Self.Relay != "" {
		result.HomeDerpCode = s.Self.Relay
		if r := findDerpByCode(dm, s.Self.Relay); r != nil {
			result.HomeDerpID = r.RegionID
			result.HomeDerpName = r.RegionName
			if result.HomeDerpName == "" {
				result.HomeDerpName = r.RegionCode
			}
			result.HomeDerpCustom = r.RegionID >= 900
		}
	}
	for _, ip := range s.TailscaleIPs {
		result.IPs = append(result.IPs, ip.String())
	}
	for _, peer := range s.Peer {
		if peer.Active && len(peer.TailscaleIPs) > 0 {
			conn := Connection{
				IP:        peer.TailscaleIPs[0].String(),
				Mode:      connectionMode(peer),
				RelayCode: peer.Relay,
				TxBytes:   peer.TxBytes,
				RxBytes:   peer.RxBytes,
			}
			if conn.Mode == "direct" {
				conn.DirectKind = classifyDirectEndpoint(peer.CurAddr)
			}
			if r := findDerpByCode(dm, peer.Relay); r != nil {
				conn.RelayRegionID = r.RegionID
				conn.RelayName = r.RegionName
				if conn.RelayName == "" {
					conn.RelayName = r.RegionCode
				}
				conn.RelayCustom = r.RegionID >= 900
			}
			result.Connections = append(result.Connections, conn)
		}
	}
	return result, nil
}

// PlatformNetworkChanged wakes the userspace monitor after Android's callback.
func (n *Node) PlatformNetworkChanged() {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.closed || n.local == nil {
		return
	}
	if sys := n.server.Sys(); sys != nil {
		if monitor, ok := sys.NetMon.GetOK(); ok {
			monitor.InjectEvent()
		}
	}
}

func connectionMode(peer *ipnstate.PeerStatus) string {
	if peer.PeerRelay != "" {
		return "peer-relay"
	}
	if peer.CurAddr != "" {
		return "direct"
	}
	if peer.Relay != "" {
		return "derp"
	}
	return "unknown"
}

// classifyDirectEndpoint distinguishes LAN P2P, public IPv6 P2P, and IPv4 UDP
// hole-punching from a Tailscale endpoint string (ip:port or [ipv6]:port).
func classifyDirectEndpoint(endpoint string) string {
	if endpoint == "" {
		return ""
	}
	var addr netip.Addr
	if ap, err := netip.ParseAddrPort(endpoint); err == nil {
		addr = ap.Addr()
	} else if host, _, splitErr := net.SplitHostPort(endpoint); splitErr == nil {
		if parsed, parseErr := netip.ParseAddr(host); parseErr == nil {
			addr = parsed
		}
	} else if parsed, parseErr := netip.ParseAddr(endpoint); parseErr == nil {
		addr = parsed
	}
	if !addr.IsValid() {
		return ""
	}
	addr = addr.Unmap()
	if addr.IsPrivate() || addr.IsLinkLocalUnicast() || addr.IsLoopback() {
		return "lan"
	}
	if addr.Is6() && addr.IsGlobalUnicast() {
		return "ipv6"
	}
	if addr.Is4() {
		return "ipv4"
	}
	return ""
}

func (n *Node) Client(ctx context.Context) (*http.Client, error) {
	state, err := n.Status(ctx)
	if err != nil {
		return nil, err
	}
	if state.State != "Running" {
		return nil, errors.New("embedded network needs login or approval")
	}
	n.mu.Lock()
	if n.closed {
		n.mu.Unlock()
		return nil, errors.New("embedded network is closed")
	}
	// Sys and these subsystem APIs are not stable. Their usage is isolated
	// here, locked to tsnet 1.102.5, and must be audited on dependency upgrades.
	sys := n.server.Sys()
	if sys == nil || !sys.IsNetstack() {
		n.mu.Unlock()
		return nil, errors.New("embedded userspace transport unavailable")
	}
	dialer, ok := sys.Dialer.GetOK()
	if !ok || dialer == nil {
		n.mu.Unlock()
		return nil, errors.New("embedded dialer unavailable")
	}
	strict := routeDialer{plan: dialer.UserDialPlan, owned: dialer.UseNetstackForIP, tcp: dialer.NetstackDialTCP}
	n.mu.Unlock()
	return &http.Client{Transport: &http.Transport{
		DialContext: func(ctx context.Context, network, address string) (net.Conn, error) {
			ctx, cancel := context.WithTimeout(ctx, 15*time.Second)
			defer cancel()
			return strict.dial(ctx, network, address)
		},
		DisableCompression: true, ResponseHeaderTimeout: 15 * time.Second, TLSHandshakeTimeout: 10 * time.Second, IdleConnTimeout: 60 * time.Second,
	}, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}, nil
}

func (n *Node) Logout(ctx context.Context) error {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.local == nil {
		return nil
	}
	if err := n.local.Logout(ctx); err != nil {
		return errors.New("cannot log out embedded node")
	}
	return nil
}

func (n *Node) Stop(ctx context.Context) error {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.local == nil {
		return nil
	}
	_, err := n.local.EditPrefs(ctx, &ipn.MaskedPrefs{Prefs: ipn.Prefs{WantRunning: false}, WantRunningSet: true})
	if err != nil {
		return errors.New("cannot stop embedded node")
	}
	return nil
}

func (n *Node) Close() error {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.closed {
		return nil
	}
	n.closed = true
	if n.attempted {
		return n.server.Close()
	}
	return nil
}
