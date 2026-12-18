package transport

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// DirectoryListingTimeout bounds the entire native call, including the body.
const DirectoryListingTimeout = 90 * time.Second

type requestOptions struct {
	headers       http.Header
	headerTimeout time.Duration
}

// RequestDirectory allows extra time for the server to enumerate one directory.
// Validate the wire identity once and send the original escaped bytes unchanged.
func (b *Broker) RequestDirectory(ctx context.Context, id, endpoint string) (Response, error) {
	wire, ok := strings.CutPrefix(endpoint, "/api/resources")
	if !ok || strings.Contains(wire, "//") {
		return Response{}, errors.New("invalid directory listing endpoint")
	}
	if wire != "/" {
		wire = strings.TrimSuffix(wire, "/")
	}
	identity, err := searchWireIdentity(wire)
	if err != nil {
		return Response{}, errors.New("invalid directory listing endpoint")
	}
	// The server's recursive handler matches this decoded path prefix.
	if strings.HasPrefix(identity, "/recursive") {
		ctx, cancel := context.WithTimeout(ctx, RequestTimeout(http.MethodGet, endpoint))
		defer cancel()
		return b.Request(ctx, id, http.MethodGet, endpoint, nil)
	}
	return b.request(ctx, id, http.MethodGet, endpoint, nil, requestOptions{headerTimeout: time.Minute})
}

// RequestTimeout keeps ordinary API calls short. A user-requested file digest
// may read a complete movie on the server; it remains cancellable and bounded.
func RequestTimeout(method, endpoint string) time.Duration {
	if method == http.MethodGet {
		parsed, err := url.Parse(endpoint)
		if err == nil && !parsed.IsAbs() && parsed.Host == "" && strings.HasPrefix(parsed.Path, "/api/resources/") {
			switch parsed.Query().Get("checksum") {
			case "md5", "sha1", "sha256", "sha512":
				return 15 * time.Minute
			}
		}
	}
	return 30 * time.Second
}

func (s *Session) requestClient(method, endpoint string, headerTimeout time.Duration) *http.Client {
	if headerTimeout == 0 {
		headerTimeout = RequestTimeout(method, endpoint)
		if headerTimeout <= 30*time.Second {
			return s.client
		}
	}
	// Clone the selected transport, retaining its direct/tsnet dialer and TLS
	// policy. Disable pooling for this isolated long request to avoid orphaned
	// idle connections. Session cancellation still owns the request context.
	transport, ok := s.client.Transport.(*http.Transport)
	if !ok {
		return s.client
	}
	copyClient := *s.client
	copyTransport := transport.Clone()
	copyTransport.ResponseHeaderTimeout = headerTimeout
	copyTransport.DisableKeepAlives = true
	copyClient.Transport = copyTransport
	return &copyClient
}
