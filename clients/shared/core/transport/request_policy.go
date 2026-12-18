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
	catalog       bool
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

// Match the wire paths before URL decoding. Only the favorites row shares
// the cold-read budget with home and catalog items.
func isCatalogRead(method, endpoint string, body []byte) bool {
	if method != http.MethodGet || len(body) != 0 {
		return false
	}
	path, query, hasQuery := strings.Cut(endpoint, "?")
	if strings.ContainsAny(query, "# \r\n\t") {
		return false
	}
	switch path {
	case "/api/media-library/v1/catalog/items":
		_, err := url.ParseQuery(query)
		return err == nil
	case "/api/media-library/v1/home":
		return !hasQuery
	case "/api/media-library/v1/home/rows/favorites":
		if !hasQuery {
			return true
		}
		raw, ok := strings.CutPrefix(query, "cursor=")
		if !ok || strings.ContainsAny(raw, "&;") {
			return false
		}
		cursor, err := url.QueryUnescape(raw)
		return err == nil && len(cursor) > 0 && len(cursor) <= 4096
	default:
		return false
	}
}

func (s *Session) requestClient(method, endpoint string, options requestOptions) *http.Client {
	headerTimeout := options.headerTimeout
	if headerTimeout == 0 {
		headerTimeout = RequestTimeout(method, endpoint)
		if !options.catalog && headerTimeout <= 30*time.Second {
			return s.client
		}
	}
	transport, ok := s.client.Transport.(*http.Transport)
	if !ok {
		return s.client
	}
	// Cold catalog pages can use the entire existing request budget before
	// headers arrive. Share one pool across pages without changing other APIs.
	if options.catalog {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.ctx.Err() != nil {
			return nil
		}
		if transport.ResponseHeaderTimeout == 0 || transport.ResponseHeaderTimeout >= headerTimeout {
			return s.client
		}
		if s.catalogClient == nil {
			client := *s.client
			pool := transport.Clone()
			pool.ResponseHeaderTimeout = headerTimeout
			client.Transport = pool
			s.catalogClient = &client
		}
		return s.catalogClient
	}
	// Isolated directory and checksum requests do not retain idle connections.
	copyClient := *s.client
	copyTransport := transport.Clone()
	copyTransport.ResponseHeaderTimeout = headerTimeout
	copyTransport.DisableKeepAlives = true
	copyClient.Transport = copyTransport
	return &copyClient
}
