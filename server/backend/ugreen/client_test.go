package ugreen

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

const testPassword = "unit-test-password"

func testConfig(t *testing.T, handler http.Handler) Config {
	t.Helper()
	server := httptest.NewTLSServer(handler)
	t.Cleanup(server.Close)
	parsed, err := url.Parse(server.URL)
	if err != nil {
		t.Fatal(err)
	}
	port, err := strconv.Atoi(parsed.Port())
	if err != nil {
		t.Fatal(err)
	}
	return Config{Host: parsed.Hostname(), Port: port, Username: "tester", Password: testPassword, InsecureSkipVerify: true, Timeout: 5 * time.Second}
}

func publicKeyHeader(t *testing.T) string {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 1024)
	if err != nil {
		t.Fatal(err)
	}
	encoded, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		t.Fatal(err)
	}
	return base64.StdEncoding.EncodeToString(encoded)
}

func TestLoginEncryptsPasswordAndStoresToken(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 1024)
	if err != nil {
		t.Fatal(err)
	}
	encoded, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		t.Fatal(err)
	}
	header := base64.StdEncoding.EncodeToString(encoded)
	var logins atomic.Int32
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/ugreen/v1/verify/check":
			w.Header().Set("x-rsa-token", header)
			w.WriteHeader(http.StatusOK)
		case "/ugreen/v1/verify/login":
			var body struct{ Username, Password string }
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
				t.Error(err)
				w.WriteHeader(400)
				return
			}
			encrypted, err := base64.StdEncoding.DecodeString(body.Password)
			if err != nil {
				t.Error(err)
				w.WriteHeader(400)
				return
			}
			plain, err := rsa.DecryptPKCS1v15(rand.Reader, key, encrypted)
			if err != nil || string(plain) != testPassword || body.Username != "tester" {
				t.Errorf("unexpected login payload")
				w.WriteHeader(400)
				return
			}
			logins.Add(1)
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{"token": "signed-token"}})
		default:
			http.NotFound(w, r)
		}
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	if err := client.Login(context.Background()); err != nil {
		t.Fatal(err)
	}
	if client.token != "signed-token" || logins.Load() != 1 {
		t.Fatalf("login did not store token")
	}
}

func TestDoJSONRefreshesExpiredTokenOnce(t *testing.T) {
	header := publicKeyHeader(t)
	var logins atomic.Int32
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/ugreen/v1/verify/check":
			w.Header().Set("x-rsa-token", header)
		case "/ugreen/v1/verify/login":
			logins.Add(1)
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{"token": "fresh-token"}})
		case "/ugreen/v1/probe":
			if r.URL.Query().Get("token") == "signed-token" {
				_ = json.NewEncoder(w).Encode(map[string]any{"code": 1024, "msg": "expired"})
				return
			}
			if r.URL.Query().Get("token") != "fresh-token" || r.URL.Query().Get("page") != "2" {
				t.Errorf("unexpected request query")
				w.WriteHeader(400)
				return
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{"ok": true}})
		default:
			http.NotFound(w, r)
		}
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	client.token = "signed-token"
	client.tokenAt = time.Now()
	var out struct {
		OK bool `json:"ok"`
	}
	if err := client.DoJSON(context.Background(), http.MethodGet, "probe", url.Values{"page": {"2"}}, nil, &out); err != nil {
		t.Fatal(err)
	}
	if !out.OK || logins.Load() != 1 {
		t.Fatalf("expired token was not refreshed")
	}
}

func TestDecryptPasswordAcceptsPKCS1PEM(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 1024)
	if err != nil {
		t.Fatal(err)
	}
	encoded := x509.MarshalPKCS1PublicKey(&key.PublicKey)
	header := base64.StdEncoding.EncodeToString(pem.EncodeToMemory(&pem.Block{Type: "RSA PUBLIC KEY", Bytes: encoded}))
	encrypted, err := decryptPassword(header, testPassword)
	if err != nil {
		t.Fatal(err)
	}
	raw, err := base64.StdEncoding.DecodeString(encrypted)
	if err != nil {
		t.Fatal(err)
	}
	plain, err := rsa.DecryptPKCS1v15(rand.Reader, key, raw)
	if err != nil || string(plain) != testPassword {
		t.Fatalf("password was not encrypted correctly")
	}
}

func TestDoJSONRecoversAfterTransientNetworkFailure(t *testing.T) {
	var calls atomic.Int32
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if calls.Add(1) == 1 {
			panic(http.ErrAbortHandler)
		}
		_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{"ok": true}})
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	client.token = "signed-token"
	client.tokenAt = time.Now()
	var out struct {
		OK bool `json:"ok"`
	}
	if err := client.DoJSON(context.Background(), http.MethodGet, "probe", nil, nil, &out); err == nil {
		t.Fatal("expected transient failure")
	}
	if err := client.DoJSON(context.Background(), http.MethodGet, "probe", nil, nil, &out); err != nil || !out.OK {
		t.Fatalf("retry did not recover: %#v %v", out, err)
	}
}

func TestErrorRedactsPasswordAndToken(t *testing.T) {
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusInternalServerError)
		_, _ = w.Write([]byte(`{"code":500,"msg":"failure signed-token unit-test-password"}`))
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	client.token = "signed-token"
	err = client.DoJSON(context.Background(), http.MethodGet, "probe", nil, nil, nil)
	if err == nil {
		t.Fatal("expected error")
	}
	if strings.Contains(err.Error(), "signed-token") || strings.Contains(err.Error(), testPassword) {
		t.Fatalf("error leaked credentials: %v", err)
	}
}
