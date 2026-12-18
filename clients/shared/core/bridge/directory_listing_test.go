package bridge

import (
	"encoding/json"
	"net/http"
	"testing"
	"time"
)

type listingDeadlineProbe struct {
	remaining time.Duration
}

func (p *listingDeadlineProbe) RoundTrip(r *http.Request) (*http.Response, error) {
	deadline, _ := r.Context().Deadline()
	p.remaining = time.Until(deadline)
	return &http.Response{StatusCode: http.StatusOK, Header: make(http.Header), Body: http.NoBody}, nil
}

func TestNativeDirectoryListingDeadlineAndBoundary(t *testing.T) {
	e := &Engine{}
	defer e.Call([]byte(`{"op":"shutdown"}`))
	b, err := e.ready()
	if err != nil {
		t.Fatal(err)
	}
	probe := &listingDeadlineProbe{}
	id, err := b.Open("https://example.test", "", &http.Client{Transport: probe})
	if err != nil {
		t.Fatal(err)
	}
	const listing = "directory_listing"
	for _, tc := range []struct {
		scope, method, endpoint string
		timeout                 time.Duration
	}{
		{listing, "GET", "/api/resources/", 90 * time.Second},
		{listing, "GET", "/api/resources/%FF/recursive/%252F", 90 * time.Second},
		{listing, "GET", "/api/resources/recursive", 30 * time.Second},
		{listing, "GET", "/api/resources/%72ecursive/sub", 30 * time.Second},
		{listing, "GET", "/api/resources/recursive-other", 30 * time.Second},
		{"", "GET", "/api/resources/", 30 * time.Second},
		{"", "PUT", "/api/resources/file", 30 * time.Second},
		{"", "GET", "/api/resources/file?checksum=sha256", 15 * time.Minute},
	} {
		probe.remaining = 0
		out := command(t, e, Command{Op: "request", Session: id, Scope: tc.scope, Method: tc.method, Endpoint: tc.endpoint})
		if string(out["ok"]) != "true" || probe.remaining > tc.timeout || probe.remaining < tc.timeout-time.Second {
			t.Errorf("%+v got %v remaining, error %s", tc, probe.remaining, out["error"])
		}
	}

	probe.remaining = 0
	empty := ""
	invalid := []Command{
		{Method: "POST", Endpoint: "/api/resources/name"},
		{Method: "DELETE", Endpoint: "/api/resources/name"},
		{Method: "GET", Endpoint: "/api/resources/", Body: json.RawMessage(`{}`)},
		{Method: "GET", Endpoint: "/api/resources/", BodyBase64: &empty},
		{Method: "GET", Endpoint: "/api/resources/", Query: "checksum=md5"},
	}
	for _, endpoint := range []string{
		"https://example.test/api/resources/foo", "//example.test/api/resources/foo", "/api/login",
		"/api/resources", "/api/resources-extra/", "/api/resources/foo?", "/api/resources/foo#",
		"/api/resources/foo?checksum=md5", "/api/resources/foo#bar", "/api/resources//foo",
		"/api/resources/%2e%2e", "/api/resources/a%2Fb", "/api/resources/%00", "/api/resources/%zz",
	} {
		invalid = append(invalid, Command{Method: "GET", Endpoint: endpoint})
	}
	for _, c := range invalid {
		c.Op, c.Session, c.Scope = "request", id, listing
		if out := command(t, e, c); string(out["ok"]) != "false" || probe.remaining != 0 {
			t.Fatalf("invalid listing reached transport or succeeded: %s %s", c.Method, c.Endpoint)
		}
	}
}
