package ugreen

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	defaultPort      = 9443
	tokenLifetime    = 20 * time.Minute
	maxResponseBytes = 8 << 20
)

var errTokenExpired = errors.New("ugreen token expired")

type Config struct {
	Host               string
	Port               int
	Username           string
	Password           string
	InsecureSkipVerify bool
	Timeout            time.Duration
}

type APIError struct {
	Code int
	Op   string
}

func (e *APIError) Error() string {
	return fmt.Sprintf("ugreen %s failed (code %d)", e.Op, e.Code)
}

type Client struct {
	baseURL  string
	http     *http.Client
	username string
	password string
	mu       sync.Mutex
	token    string
	tokenAt  time.Time
	now      func() time.Time
}

func New(cfg Config) (*Client, error) {
	host := strings.TrimSpace(cfg.Host)
	if host == "" || strings.ContainsAny(host, "/\\@") || strings.Contains(host, "://") {
		return nil, errors.New("invalid ugreen host")
	}
	if cfg.Username == "" || cfg.Password == "" {
		return nil, errors.New("ugreen credentials are required")
	}
	port := cfg.Port
	if port == 0 {
		port = defaultPort
	}
	if port < 1 || port > 65535 {
		return nil, errors.New("invalid ugreen port")
	}
	timeout := cfg.Timeout
	if timeout <= 0 {
		timeout = 30 * time.Second
	}
	transport := &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		DialContext:           (&net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
		TLSHandshakeTimeout:   10 * time.Second,
		ResponseHeaderTimeout: timeout,
		TLSClientConfig:       &tls.Config{InsecureSkipVerify: cfg.InsecureSkipVerify},
	}
	return &Client{
		baseURL:  "https://" + net.JoinHostPort(host, strconv.Itoa(port)),
		http:     &http.Client{Transport: transport, Timeout: timeout},
		username: cfg.Username,
		password: cfg.Password,
		now:      time.Now,
	}, nil
}

func (c *Client) Login(ctx context.Context) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.loginLocked(ctx)
}

func (c *Client) loginLocked(ctx context.Context) error {
	checkBody, _ := json.Marshal(map[string]any{"username": c.username})
	checkReq, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+"/ugreen/v1/verify/check", bytes.NewReader(checkBody))
	if err != nil {
		return errors.New("ugreen verify/check request failed")
	}
	checkReq.Header.Set("Content-Type", "application/json")
	checkResp, err := c.http.Do(checkReq)
	if err != nil {
		return errors.New("ugreen verify/check network failed")
	}
	publicKey := checkResp.Header.Get("x-rsa-token")
	_ = checkResp.Body.Close()
	if checkResp.StatusCode < 200 || checkResp.StatusCode >= 300 {
		return &APIError{Code: checkResp.StatusCode, Op: "verify/check"}
	}
	if publicKey == "" {
		return errors.New("ugreen verify/check public key missing")
	}
	encrypted, err := decryptPassword(publicKey, c.password)
	if err != nil {
		return err
	}
	loginBody, _ := json.Marshal(map[string]any{"username": c.username, "password": encrypted, "keepalive": true, "otp": false})
	loginReq, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+"/ugreen/v1/verify/login", bytes.NewReader(loginBody))
	if err != nil {
		return errors.New("ugreen verify/login request failed")
	}
	loginReq.Header.Set("Content-Type", "application/json")
	loginResp, err := c.http.Do(loginReq)
	if err != nil {
		return errors.New("ugreen verify/login network failed")
	}
	defer loginResp.Body.Close()
	if loginResp.StatusCode < 200 || loginResp.StatusCode >= 300 {
		return &APIError{Code: loginResp.StatusCode, Op: "verify/login"}
	}
	var envelope struct {
		Code int `json:"code"`
		Data struct {
			Token string `json:"token"`
		} `json:"data"`
	}
	if err := json.NewDecoder(io.LimitReader(loginResp.Body, maxResponseBytes+1)).Decode(&envelope); err != nil {
		return errors.New("ugreen verify/login response invalid")
	}
	if envelope.Code != 200 || envelope.Data.Token == "" {
		return &APIError{Code: envelope.Code, Op: "verify/login"}
	}
	c.token = envelope.Data.Token
	c.tokenAt = c.now()
	return nil
}

func (c *Client) DoJSON(ctx context.Context, method, path string, query url.Values, body any, out any) error {
	if err := c.ensureToken(ctx); err != nil {
		return err
	}
	c.mu.Lock()
	token := c.token
	c.mu.Unlock()
	err := c.doJSONOnce(ctx, method, path, query, body, token, out)
	if !errors.Is(err, errTokenExpired) {
		return err
	}
	if err := c.Login(ctx); err != nil {
		return err
	}
	c.mu.Lock()
	token = c.token
	c.mu.Unlock()
	return c.doJSONOnce(ctx, method, path, query, body, token, out)
}

func (c *Client) ensureToken(ctx context.Context) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.token != "" && c.now().Sub(c.tokenAt) < tokenLifetime {
		return nil
	}
	return c.loginLocked(ctx)
}

func (c *Client) doJSONOnce(ctx context.Context, method, path string, query url.Values, body any, token string, out any) error {
	endpoint, err := c.endpoint(path, query, token)
	if err != nil {
		return err
	}
	var reader io.Reader
	if body != nil {
		encoded, err := json.Marshal(body)
		if err != nil {
			return errors.New("ugreen request encoding failed")
		}
		reader = bytes.NewReader(encoded)
	}
	req, err := http.NewRequestWithContext(ctx, method, endpoint, reader)
	if err != nil {
		return errors.New("ugreen request creation failed")
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	client := c.http
	if method == http.MethodPost {
		// Do not let a redirect resend a mutation (including its private path).
		noRedirect := *client
		noRedirect.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
		client = &noRedirect
	}
	resp, err := client.Do(req)
	if err != nil {
		return errors.New("ugreen network request failed")
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return &APIError{Code: resp.StatusCode, Op: path}
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxResponseBytes+1))
	if err != nil {
		return errors.New("ugreen response read failed")
	}
	if len(raw) > maxResponseBytes {
		return errors.New("ugreen response too large")
	}
	var envelope struct {
		Code *int            `json:"code"`
		Data json.RawMessage `json:"data"`
	}
	if err := json.Unmarshal(raw, &envelope); err != nil {
		return errors.New("ugreen response format invalid")
	}
	if envelope.Code == nil && method == http.MethodPost {
		return errors.New("ugreen response code missing")
	}
	if envelope.Code != nil && *envelope.Code == 1024 {
		return errTokenExpired
	}
	if envelope.Code != nil && *envelope.Code != 200 && *envelope.Code != 0 {
		return &APIError{Code: *envelope.Code, Op: path}
	}
	if out == nil {
		return nil
	}
	if len(envelope.Data) == 0 || string(envelope.Data) == "null" {
		return errors.New("ugreen response data missing")
	}
	if err := json.Unmarshal(envelope.Data, out); err != nil {
		return errors.New("ugreen response data invalid")
	}
	return nil
}

func (c *Client) endpoint(path string, query url.Values, token string) (string, error) {
	path = strings.TrimSpace(strings.TrimPrefix(path, "/"))
	if path == "" || strings.HasPrefix(path, "ugreen/") || strings.Contains(path, "://") || strings.Contains(path, "..") || strings.ContainsAny(path, "\\\r\n") {
		return "", errors.New("invalid ugreen api path")
	}
	values := url.Values{}
	for key, entries := range query {
		values[key] = append([]string(nil), entries...)
	}
	if token != "" {
		values.Set("token", token)
	}
	prefix := "/ugreen/v1/"
	if strings.HasPrefix(path, "v1/") || strings.HasPrefix(path, "v2/") {
		prefix = "/ugreen/"
	}
	return c.baseURL + prefix + path + "?" + values.Encode(), nil
}

func decryptPassword(publicKeyHeader, password string) (string, error) {
	encoded, err := base64.StdEncoding.DecodeString(publicKeyHeader)
	if err != nil {
		return "", errors.New("ugreen public key invalid")
	}
	der := encoded
	if block, _ := pem.Decode(encoded); block != nil {
		der = block.Bytes
	}
	parsed, err := x509.ParsePKIXPublicKey(der)
	var key *rsa.PublicKey
	if err == nil {
		key, _ = parsed.(*rsa.PublicKey)
	} else {
		key, err = x509.ParsePKCS1PublicKey(der)
	}
	if err != nil || key == nil {
		return "", errors.New("ugreen public key invalid")
	}
	encrypted, err := rsa.EncryptPKCS1v15(rand.Reader, key, []byte(password))
	if err != nil {
		return "", errors.New("ugreen password encryption failed")
	}
	return base64.StdEncoding.EncodeToString(encrypted), nil
}
