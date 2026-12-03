package fbhttp

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"io"
	"net/http"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
)

func TestMatchPresentationIsBoundedAndPropagatesAuthorization(t *testing.T) {
	var documents []mediaprovider.Document
	var ranked []mediaprovider.MatchCandidate
	for i := int64(1); i <= 8; i++ {
		var fields map[string]json.RawMessage
		if err := json.Unmarshal([]byte(fmt.Sprintf(`{"id":%d,"name":"Work","poster_path":"/p%d.jpg"}`, i, i)), &fields); err != nil {
			t.Fatal(err)
		}
		entity := mediaprovider.EntityRef{Provider: "tmdb", Kind: mediaprovider.Series, ID: i}
		documents = append(documents, mediaprovider.Document{Entity: entity, Fields: fields})
		ranked = append(ranked, mediaprovider.MatchCandidate{Entity: entity, Title: "Work"})
	}
	starts := make(chan time.Time, 30)
	for i := 0; i < cap(starts); i++ {
		starts <- time.Now()
	}
	var requests, active, maxActive atomic.Int32
	client := mediaprovider.NewTMDBClient(&http.Client{Transport: matchTestTransport(func(r *http.Request) (*http.Response, error) {
		requests.Add(1)
		current := active.Add(1)
		for old := maxActive.Load(); current > old && !maxActive.CompareAndSwap(old, current); old = maxActive.Load() {
		}
		defer active.Add(-1)
		var id int
		_, err := fmt.Sscanf(r.URL.Path, "/3/tv/%d", &id)
		if err != nil {
			t.Error(err)
		}
		body := fmt.Sprintf(`{"id":%d,"name":"Work","aggregate_credits":{"cast":[{"id":9,"name":"Actor"}]}}`, id)
		if strings.Contains(r.URL.Path, "/season/") {
			body = `{"id":999,"season_number":2,"name":"Season 2","air_date":"2023-10-01"}`
		}
		return &http.Response{StatusCode: 200, Header: make(http.Header), Body: io.NopCloser(strings.NewReader(body))}, nil
	})}, func(context.Context) (string, error) { return "fixture-token", nil })
	season := 2
	values, err := projectMatchCandidates(t.Context(), client, documents, ranked, &season, "zh-CN", starts, func(context.Context) error { return nil })
	if err != nil || requests.Load() != 12 || maxActive.Load() > 2 || len(values) != 8 {
		t.Fatalf("requests=%d concurrent=%d rows=%d err=%v", requests.Load(), maxActive.Load(), len(values), err)
	}
	if len(values[0].Cast) != 1 || values[0].Cast[0] != "Actor" || values[0].Season == nil || values[0].Season.Year != 2023 ||
		values[7].Season != nil || values[7].PosterPath != "/p8.jpg" {
		t.Fatalf("unexpected presentation: first=%+v last=%+v", values[0], values[7])
	}
	denied := errors.New("revoked")
	_, err = projectMatchCandidates(t.Context(), client, documents, ranked[:1], nil, "zh-CN", starts, func(context.Context) error { return denied })
	if !errors.Is(err, denied) {
		t.Fatalf("authorization failure swallowed: %v", err)
	}
}

func TestCandidatePosterRequiresTicketAndCurrentPolicy(t *testing.T) {
	f, library, _, itemID := userStateFixture(t)
	owner := f.owner.ID
	conn, err := medialibrary.ProviderConnectionID(owner, "candidate-artwork")
	if err != nil {
		t.Fatal(err)
	}
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{17}, 32))
	if err != nil {
		t.Fatal(err)
	}
	scope, err := medialibrary.ProviderCredentialContext(conn)
	if err != nil {
		t.Fatal(err)
	}
	sealed, fingerprint, err := vault.Seal(scope, "fixture-token")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.PutProviderConnection(t.Context(), owner, false, conn, "user", "candidate-artwork", 0,
		medialibrary.SealedProviderCredential{Ciphertext: sealed, Fingerprint: fingerprint}); err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.SetLibraryMetadataPolicy(t.Context(), owner, library.ID, "candidate-artwork-policy", 0,
		medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalFirst, ConnectionID: conn}); err != nil {
		t.Fatal(err)
	}
	f.h.storage.MediaProviderVault = vault
	var imageData bytes.Buffer
	img := image.NewRGBA(image.Rect(0, 0, 2, 2))
	img.Set(0, 0, color.RGBA{R: 255, A: 255})
	if err := png.Encode(&imageData, img); err != nil {
		t.Fatal(err)
	}
	f.h.storage.TMDBHTTPClient = &http.Client{Transport: matchTestTransport(func(r *http.Request) (*http.Response, error) {
		body := ""
		switch r.URL.Path {
		case "/3/search/movie":
			body = `{"page":1,"total_pages":1,"total_results":1,"results":[{"id":5,"title":"Fixture work","poster_path":"/p5.png"}]}`
		case "/3/movie/5":
			body = `{"id":5,"title":"Fixture work","credits":{"cast":[{"id":8,"name":"Actor"}]}}`
		case "/t/p/w500/p5.png":
			if r.Header.Get("Authorization") != "" {
				t.Error("credential sent to artwork host")
			}
			return &http.Response{StatusCode: 200, Header: make(http.Header), Body: io.NopCloser(bytes.NewReader(imageData.Bytes()))}, nil
		default:
			t.Errorf("unexpected request %s", r.URL.Path)
		}
		return &http.Response{StatusCode: 200, Header: make(http.Header), Body: io.NopCloser(strings.NewReader(body))}, nil
	})}
	base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + itemID
	identified := f.call(t, owner, http.MethodGet, base+"/identification", nil)
	var item mediaIdentificationResponse
	if identified.Code != http.StatusOK || json.Unmarshal(identified.Body.Bytes(), &item) != nil {
		t.Fatal(identified.Body.String())
	}
	body := matchCandidateSearch{ConnectionID: conn, Title: "Fixture work", Kind: "movie", Page: 1,
		ItemRevision: item.ItemRevision, StructureRevision: item.StructureRevision, IncludePresentation: true}
	res := f.call(t, owner, http.MethodPost, base+"/match-candidates", body)
	var page struct {
		Items []matchCandidateRow `json:"items"`
	}
	if res.Code != http.StatusOK || json.Unmarshal(res.Body.Bytes(), &page) != nil || len(page.Items) != 1 ||
		page.Items[0].PosterEndpoint == "" || len(page.Items[0].Cast) != 1 || strings.Contains(res.Body.String(), "p5.png") {
		t.Fatalf("presentation: %d %s", res.Code, res.Body)
	}
	endpoint := page.Items[0].PosterEndpoint
	imageResponse := f.call(t, owner, http.MethodGet, endpoint, nil)
	if imageResponse.Code != http.StatusOK || imageResponse.Header().Get("Content-Type") != "image/png" {
		t.Fatalf("poster: %d %s", imageResponse.Code, imageResponse.Body)
	}
	if res := f.call(t, owner, http.MethodGet, strings.Replace(endpoint, "/movie/5/", "/movie/6/", 1), nil); res.Code == http.StatusOK {
		t.Fatal("outside candidate poster was exposed")
	}
	if _, err := f.store.SetLibraryMetadataPolicy(t.Context(), owner, library.ID, "candidate-artwork-revoke", 1,
		medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalOnly}); err != nil {
		t.Fatal(err)
	}
	if res := f.call(t, owner, http.MethodGet, endpoint, nil); res.Code == http.StatusOK {
		t.Fatal("poster remained available after policy change")
	}
}
