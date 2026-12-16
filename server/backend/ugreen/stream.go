package ugreen

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
)

func (c *Client) DoStream(ctx context.Context, method, path string, query url.Values, headers http.Header) (*http.Response, error) {
	if err := c.ensureToken(ctx); err != nil {
		return nil, err
	}
	c.mu.Lock()
	token := c.token
	c.mu.Unlock()
	response, err := c.streamOnce(ctx, method, path, query, headers, token)
	if err == errTokenExpired {
		if err := c.Login(ctx); err != nil {
			return nil, err
		}
		c.mu.Lock()
		token = c.token
		c.mu.Unlock()
		return c.streamOnce(ctx, method, path, query, headers, token)
	}
	return response, err
}

func (c *Client) streamOnce(ctx context.Context, method, path string, query url.Values, headers http.Header, token string) (*http.Response, error) {
	endpoint, err := c.endpoint(path, query, token)
	if err != nil {
		return nil, err
	}
	request, err := http.NewRequestWithContext(ctx, method, endpoint, nil)
	if err != nil {
		return nil, &APIError{Code: 400, Op: path}
	}
	for key, values := range headers {
		request.Header[key] = append([]string(nil), values...)
	}
	client := c.http
	if path == "v1/video/details/downloadOriginalFile" {
		// Client.Timeout also covers reading the body. A film can outlive it.
		// Keep the transport's connect, TLS and response-header deadlines,
		// then let the downstream request context own the stream lifetime.
		stream := *client
		stream.Timeout = 0
		client = &stream
	}
	response, err := client.Do(request)
	if err != nil {
		return nil, &APIError{Code: 503, Op: path}
	}
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		_ = response.Body.Close()
		return nil, &APIError{Code: response.StatusCode, Op: path}
	}
	contentType := response.Header.Get("Content-Type")
	if !strings.Contains(contentType, "application/json") {
		return response, nil
	}
	raw, err := io.ReadAll(io.LimitReader(response.Body, 64<<10))
	_ = response.Body.Close()
	if err != nil {
		return nil, &APIError{Code: 502, Op: path}
	}
	var envelope struct {
		Code int `json:"code"`
	}
	if json.Unmarshal(raw, &envelope) != nil {
		return nil, &APIError{Code: 502, Op: path}
	}
	if envelope.Code == 1024 {
		return nil, errTokenExpired
	}
	if envelope.Code != 200 && envelope.Code != 0 {
		return nil, &APIError{Code: envelope.Code, Op: path}
	}
	if path == "v1/video/details/downloadOriginalFile" {
		// A JSON receipt may contain private upstream URLs. It is not media.
		return nil, &APIError{Code: http.StatusBadGateway, Op: path}
	}
	response.Body = io.NopCloser(bytes.NewReader(raw))
	return response, nil
}

func (c *Client) OriginalFile(ctx context.Context, path string, videoID, libraryID int64, rangeHeader string) (*http.Response, error) {
	if strings.TrimSpace(path) == "" || videoID <= 0 || libraryID <= 0 {
		return nil, &APIError{Code: 422, Op: "downloadOriginalFile"}
	}
	query := url.Values{"paths": {path}, "id": {strconv.FormatInt(videoID, 10)}, "media_lib_set_id": {strconv.FormatInt(libraryID, 10)}}
	headers := http.Header{}
	if rangeHeader != "" {
		headers.Set("Range", rangeHeader)
	}
	return c.DoStream(ctx, http.MethodGet, "v1/video/details/downloadOriginalFile", query, headers)
}

func (c *Client) Image(ctx context.Context, imagePath string, videoID int64, size int) (*http.Response, error) {
	if strings.TrimSpace(imagePath) == "" || len(imagePath) > 2048 || videoID < 0 || size < 1 || size > 4 {
		return nil, &APIError{Code: 422, Op: "getImaStream"}
	}
	query := url.Values{"app_name": {"web"}, "name": {imagePath}, "size": {strconv.Itoa(size)}}
	if videoID > 0 {
		query.Set("id", strconv.FormatInt(videoID, 10))
	}
	return c.DoStream(ctx, http.MethodGet, "v2/video/getImaStream", query, nil)
}
