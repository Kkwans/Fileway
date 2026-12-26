package mediaprovider

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"
)

func TestIncompleteTitlePinyinInitialsAndDiscoverFallback(t *testing.T) {
	jsonResp := func(status int, body string) *http.Response {
		return &http.Response{
			StatusCode: status,
			Header:     http.Header{"Content-Type": []string{"application/json"}},
			Body:       io.NopCloser(strings.NewReader(body)),
		}
	}
	client := fixtureClient(func(r *http.Request) (*http.Response, error) {
		switch r.URL.Path {
		case "/3/search/movie":
			query := r.URL.Query().Get("query")
			if query == "X战" {
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":1,"results":[{"id":49538,"title":"X战警：第一战","original_title":"X-Men: First Class","release_date":"2011-06-03"}]}`), nil
			}
			return jsonResp(200, `{"page":1,"total_pages":1,"total_results":0,"results":[]}`), nil
		case "/3/discover/movie":
			switch r.URL.Query().Get("primary_release_year") {
			case "2005":
				if r.URL.Query().Get("page") == "1" {
					return jsonResp(200, `{"page":1,"total_pages":1,"total_results":3,"results":[
						{"id":999001,"title":"卡利波特与火焰杯","original_title":"Fake","release_date":"2005-11-18"},
						{"id":674,"title":"哈利·波特与火焰杯","original_title":"Harry Potter and the Goblet of Fire","release_date":"2005-11-18"},
						{"id":272,"title":"蝙蝠侠：侠影之谜","original_title":"Batman Begins","release_date":"2005-06-15"}
					]}`), nil
				}
			case "2011":
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":1,"results":[
					{"id":49538,"title":"X战警：第一战","original_title":"X-Men: First Class","release_date":"2011-06-03"}
				]}`), nil
			case "2020":
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":1,"results":[
					{"id":888001,"title":"卡利波特与火焰杯","original_title":"Wrong Initial","release_date":"2020-01-01"}
				]}`), nil
			case "2016":
				return jsonResp(200, `{"page":1,"total_pages":1,"total_results":1,"results":[
					{"id":316029,"title":"长城","original_title":"The Great Wall","release_date":"2016-12-16"}
				]}`), nil
			}
			return jsonResp(200, `{"page":1,"total_pages":1,"total_results":0,"results":[]}`), nil
		case "/3/movie/674":
			return jsonResp(200, `{"id":674,"title":"哈利·波特与火焰杯","original_title":"Harry Potter and the Goblet of Fire","release_date":"2005-11-18","runtime":157,"alternative_titles":{"titles":[]}}`), nil
		case "/3/movie/49538":
			return jsonResp(200, `{"id":49538,"title":"X战警：第一战","original_title":"X-Men: First Class","release_date":"2011-06-03","runtime":132,"alternative_titles":{"titles":[]}}`), nil
		case "/3/movie/999001":
			return jsonResp(200, `{"id":999001,"title":"卡利波特与火焰杯","original_title":"Fake","release_date":"2005-11-18","runtime":157,"alternative_titles":{"titles":[]}}`), nil
		case "/3/movie/888001":
			return jsonResp(200, `{"id":888001,"title":"卡利波特与火焰杯","original_title":"Wrong Initial","release_date":"2020-01-01","runtime":157,"alternative_titles":{"titles":[]}}`), nil
		case "/3/movie/316029":
			return jsonResp(200, `{"id":316029,"title":"长城","original_title":"The Great Wall","release_date":"2016-12-16","runtime":103,"alternative_titles":{"titles":[]}}`), nil
		default:
			return jsonResp(404, `{}`), nil
		}
	})
	allow := func(context.Context) error { return nil }

	t.Run("Harry Potter 4 pinyin masked title matches via discover", func(t *testing.T) {
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Movie,
			Title:           "h利b特y火y杯",
			Year:            2005,
			DurationMs:      9425536,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoMatched || res.Document.Entity.ID != 674 {
			t.Fatalf("expected matched 674, got state=%s reason=%s id=%d", res.State, res.Reason, res.Document.Entity.ID)
		}
	})

	t.Run("X-Men First Class uppercase literal + pinyin masked title matches", func(t *testing.T) {
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Movie,
			Title:           "X战j：d一z",
			Year:            2011,
			DurationMs:      7902944,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoMatched || res.Document.Entity.ID != 49538 {
			t.Fatalf("expected matched 49538, got state=%s reason=%s id=%d", res.State, res.Reason, res.Document.Entity.ID)
		}
	})

	t.Run("Pinyin initial mismatch rejects wrong movie of same length and year", func(t *testing.T) {
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Movie,
			Title:           "h利b特y火y杯",
			Year:            2020,
			DurationMs:      9425536,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State == AutoMatched {
			t.Fatalf("expected non-match for wrong initial, got matched %d", res.Document.Entity.ID)
		}
	})

	t.Run("Polyphone pinyin initial matches Great Wall", func(t *testing.T) {
		res, err := client.ResolveAutomaticMatch(context.Background(), AutomaticMatchInput{
			Kind:            Movie,
			Title:           "c城",
			Year:            2016,
			DurationMs:      103 * 60_000,
			AllowTitleMatch: true,
		}, "zh-CN", allow)
		if err != nil {
			t.Fatalf("resolve: %v", err)
		}
		if res.State != AutoMatched || res.Document.Entity.ID != 316029 {
			t.Fatalf("expected matched 316029, got state=%s reason=%s id=%d", res.State, res.Reason, res.Document.Entity.ID)
		}
	})
}
