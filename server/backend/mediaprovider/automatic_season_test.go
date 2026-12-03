package mediaprovider

import (
	"context"
	"errors"
	"net/http"
	"slices"
	"testing"
)

func TestAutomaticSeriesSeasonEvidenceDoesNotBecomePremiereYear(t *testing.T) {
	season := 2
	for _, tc := range []struct {
		name, seasonBody string
		status           int
		want             AutomaticMatchState
		reason           string
	}{
		{"season matches", `{"id":4202,"season_number":2,"name":"Season 2","air_date":"2023-10-05"}`, 200, AutoMatched, ""},
		{"different season year", `{"id":4202,"season_number":2,"air_date":"2022-10-05"}`, 200, AutoNeedsReview, "season_year_conflict"},
		{"missing season year", `{"id":4202,"season_number":2}`, 200, AutoNeedsReview, "season_year_unknown"},
		{"missing season", `{}`, 404, AutoNeedsReview, "season_not_found"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			var paths []string
			client := fixtureClient(func(request *http.Request) (*http.Response, error) {
				paths = append(paths, request.URL.Path)
				switch request.URL.Path {
				case "/3/search/tv":
					if request.URL.Query().Get("first_air_date_year") != "" {
						t.Fatalf("season year leaked into premiere filter: %s", request.URL)
					}
					return response(200, `{"page":1,"total_pages":1,"total_results":1,"results":[{"id":42,"name":"Loki","first_air_date":"2021-06-09"}]}`), nil
				case "/3/tv/42":
					return response(200, `{"id":42,"name":"Loki","first_air_date":"2021-06-09"}`), nil
				case "/3/tv/42/season/2":
					return response(tc.status, tc.seasonBody), nil
				default:
					t.Fatalf("unexpected request %s", request.URL.Path)
					return nil, nil
				}
			})
			result, err := client.ResolveAutomaticMatch(t.Context(), AutomaticMatchInput{Kind: Series, Title: "Loki", SeasonNumber: &season, SeasonYear: 2023, AllowTitleMatch: true}, "zh-CN", func(context.Context) error { return nil })
			if err != nil || result.State != tc.want || result.Reason != tc.reason || len(paths) != 3 {
				t.Fatalf("result=%+v paths=%v err=%v", result, paths, err)
			}
			if tc.want == AutoMatched && (result.Document.Entity.ID != 42 || !slices.Contains(result.Evidence, "season_year_match")) {
				t.Fatalf("wrong series identity or missing season evidence: %+v", result)
			}
		})
	}
}

func TestAutomaticSeasonKeepsIdentityAndAuthorizationFences(t *testing.T) {
	season := 2
	input := AutomaticMatchInput{Kind: Series, Year: 2020, SeasonNumber: &season, SeasonYear: 2023,
		Identifiers: []WorkIdentifier{{Series, ExternalRef{"tmdb", "42"}}}}
	client := fixtureClient(func(request *http.Request) (*http.Response, error) {
		if request.URL.Path != "/3/tv/42" {
			t.Fatalf("unexpected request %s", request.URL.Path)
		}
		return response(200, `{"id":42,"name":"Loki","first_air_date":"2021-06-09"}`), nil
	})
	result, err := client.ResolveAutomaticMatch(t.Context(), input, "", func(context.Context) error { return nil })
	if err != nil || result.Reason != "year_conflict" {
		t.Fatalf("work year conflict was bypassed: %+v %v", result, err)
	}
	input.Year = 2021
	checks := 0
	denied := errors.New("authority revoked")
	_, err = client.ResolveAutomaticMatch(t.Context(), input, "", func(context.Context) error {
		checks++
		if checks == 2 {
			return denied
		}
		return nil
	})
	if !errors.Is(err, denied) || checks != 2 {
		t.Fatalf("season fetch bypassed authorization: %v checks=%d", err, checks)
	}
}

func TestSeasonEvidenceNeverChoosesBetweenAmbiguousSeries(t *testing.T) {
	season := 2
	var seasonCalls int
	client := fixtureClient(func(request *http.Request) (*http.Response, error) {
		switch request.URL.Path {
		case "/3/search/tv":
			return response(200, `{"page":1,"total_pages":1,"total_results":2,"results":[{"id":42,"name":"Loki","first_air_date":"2021-06-09"},{"id":43,"name":"Loki","first_air_date":"2020-01-01"}]}`), nil
		case "/3/tv/42":
			return response(200, `{"id":42,"name":"Loki","first_air_date":"2021-06-09"}`), nil
		case "/3/tv/43":
			return response(200, `{"id":43,"name":"Loki","first_air_date":"2020-01-01"}`), nil
		default:
			seasonCalls++
			return response(200, `{"id":4202,"season_number":2,"air_date":"2023-10-01"}`), nil
		}
	})
	result, err := client.ResolveAutomaticMatch(t.Context(), AutomaticMatchInput{Kind: Series, Title: "Loki", SeasonNumber: &season,
		SeasonYear: 2023, AllowTitleMatch: true}, "zh-CN", func(context.Context) error { return nil })
	if err != nil || result.State != AutoNeedsReview || result.Reason != "ambiguous_candidates" || seasonCalls != 0 {
		t.Fatalf("season resolved ambiguous series: %+v err=%v seasonCalls=%d", result, err, seasonCalls)
	}
}

func TestWrongSeasonNumberCannotBeAccepted(t *testing.T) {
	season := 2
	client := fixtureClient(func(request *http.Request) (*http.Response, error) {
		if request.URL.Path == "/3/tv/42" {
			return response(200, `{"id":42,"name":"Loki","first_air_date":"2021-06-09"}`), nil
		}
		return response(200, `{"id":4201,"season_number":1,"air_date":"2023-10-05"}`), nil
	})
	_, err := client.ResolveAutomaticMatch(t.Context(), AutomaticMatchInput{Kind: Series, SeasonNumber: &season, SeasonYear: 2023,
		Identifiers: []WorkIdentifier{{Series, ExternalRef{"tmdb", "42"}}}}, "zh-CN", func(context.Context) error { return nil })
	if !providerErrorIs(err, InvalidResponse) {
		t.Fatalf("wrong provider season was accepted: %v", err)
	}
}
