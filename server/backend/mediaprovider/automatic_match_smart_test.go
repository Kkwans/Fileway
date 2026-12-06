package mediaprovider

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"
)

func TestAutomaticMatchSmartChineseAliasAndBilingualAndLokiSeasonYear(t *testing.T) {
	jsonResp := func(status int, body string) *http.Response {
		return &http.Response{
			StatusCode: status,
			Header:     http.Header{"Content-Type": []string{"application/json"}},
			Body:       io.NopCloser(strings.NewReader(body)),
		}
	}
	client := fixtureClient(func(r *http.Request) (*http.Response, error) {
		switch {
		case r.URL.Path == "/3/search/movie":
			query := r.URL.Query().Get("query")
			switch {
			case strings.Contains(query, "恶女花魁") || strings.Contains(query, "花魁") || strings.EqualFold(query, "Sakuran"):
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":1,"results":[{"id":15301,"title":"花魁","original_title":"さくらん","release_date":"2006-02-24"}]}`), nil
			default:
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":0,"results":[]}`), nil
			}
		case r.URL.Path == "/3/movie/15301":
			return jsonResp(200, `{
				"id":15301,
				"title":"花魁",
				"original_title":"さくらん",
				"release_date":"2006-02-24",
				"runtime":111,
				"alternative_titles":{"titles":[{"iso_3166_1":"CN","title":"恶女花魁"},{"iso_3166_1":"US","title":"Sakuran"}]}
			}`), nil
		case r.URL.Path == "/3/search/tv":
			query := r.URL.Query().Get("query")
			if strings.Contains(query, "洛基") || strings.EqualFold(query, "Loki") {
				if r.URL.Query().Get("first_air_date_year") == "2023" {
					return jsonResp(200, `{"page":1,"total_pages":1,"total_results":0,"results":[]}`), nil
				}
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":1,"results":[{"id":84958,"name":"洛基","original_name":"Loki","first_air_date":"2021-06-09"}]}`), nil
			}
			return jsonResp(200, `{"page":1,"total_pages":1,"total_results":0,"results":[]}`), nil
		case r.URL.Path == "/3/tv/84958":
			return jsonResp(200, `{"id":84958,"name":"洛基","original_name":"Loki","first_air_date":"2021-06-09","alternative_titles":{"results":[]}}`), nil
		case r.URL.Path == "/3/tv/84958/season/2":
			return jsonResp(200, `{"id":341180,"season_number":2,"name":"第 2 季","air_date":"2023-10-05"}`), nil
		default:
			return jsonResp(404, `{}`), nil
		}
	})
	allow := func(context.Context) error { return nil }

	t.Run("Chinese alternative title matches Sakuran without runtime", func(t *testing.T) {
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Movie,
			Title:           "【4K蓝光】恶女花魁（未删减版）",
			Year:            2006,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoMatched || res.Document.Entity.ID != 15301 {
			t.Fatalf("expected matched 15301, got state=%s reason=%s id=%d", res.State, res.Reason, res.Document.Entity.ID)
		}
	})

	t.Run("Bilingual title splits and matches Sakuran", func(t *testing.T) {
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Movie,
			Title:           "恶女花魁 Sakuran",
			Year:            2006,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoMatched || res.Document.Entity.ID != 15301 {
			t.Fatalf("expected matched 15301, got state=%s reason=%s id=%d", res.State, res.Reason, res.Document.Entity.ID)
		}
	})

	t.Run("Loki S02 with season year 2023 matches 2021 series via verified season air year", func(t *testing.T) {
		season2 := 2
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Series,
			Title:           "洛基 Loki",
			Year:            2023,
			SeasonNumber:    &season2,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoMatched || res.Document.Entity.ID != 84958 {
			t.Fatalf("expected matched 84958, got state=%s reason=%s id=%d", res.State, res.Reason, res.Document.Entity.ID)
		}
	})

	t.Run("Loki S02 with wrong year 2024 stays needs_review", func(t *testing.T) {
		season2 := 2
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Series,
			Title:           "洛基",
			Year:            2024,
			SeasonNumber:    &season2,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoNeedsReview || res.Reason != "title_year_conflict" {
			t.Fatalf("expected needs_review/title_year_conflict, got state=%s reason=%s", res.State, res.Reason)
		}
	})
}
