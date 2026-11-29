package fbhttp

import (
	"bytes"
	"net/http"
	"strings"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
)

func TestUGreenConnectionStoresOnlySealedCredential(t *testing.T) {
	fixture := newMediaScanHTTPFixture(t)
	owner, err := fixture.h.storage.Users.Get(fixture.h.server.Root, fixture.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Perm.Admin = true
	if err := fixture.h.storage.Users.Update(owner, "Perm"); err != nil {
		t.Fatal(err)
	}
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{73}, 32))
	if err != nil {
		t.Fatal(err)
	}
	fixture.h.storage.MediaProviderVault = vault
	path := "/api/media-library/v1/ugreen/connection"
	response := fixture.call(t, fixture.owner.ID, http.MethodPut, path, map[string]any{
		"host": "192.0.2.10", "port": 9443, "username": "reader", "password": "fixture-password", "insecureSkipVerify": true,
	})
	if response.Code != http.StatusOK || strings.Contains(response.Body.String(), "fixture-password") || strings.Contains(response.Body.String(), "passwordCiphertext") {
		t.Fatalf("create leaked credential: %d %s", response.Code, response.Body)
	}
	stored, err := fixture.h.storage.UGreen.Get()
	if err != nil || stored == nil || len(stored.PasswordCiphertext) == 0 || stored.Revision != 1 {
		t.Fatalf("config not stored: %#v %v", stored, err)
	}
	if strings.Contains(string(stored.PasswordCiphertext), "fixture-password") {
		t.Fatal("password stored in plaintext")
	}
	read := fixture.call(t, fixture.owner.ID, http.MethodGet, path, nil)
	if read.Code != http.StatusOK || !strings.Contains(read.Body.String(), `"configured":true`) || strings.Contains(read.Body.String(), "fixture-password") {
		t.Fatalf("read leaked credential: %d %s", read.Code, read.Body)
	}
	forbidden := fixture.call(t, fixture.viewer.ID, http.MethodGet, path, nil)
	if forbidden.Code != http.StatusForbidden {
		t.Fatalf("viewer read config: %d %s", forbidden.Code, forbidden.Body)
	}
}
