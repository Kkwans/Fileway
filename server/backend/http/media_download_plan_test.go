package fbhttp

import (
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"testing"
)

func TestMediaDownloadPlanReturnsDefaultVariantsForMovieAndSeries(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	for name, content := range map[string]string{
		"show/tvshow.nfo":               `<tvshow><title>Plan series</title></tvshow>`,
		"show/Season 1/season.nfo":      `<season><seasonnumber>1</seasonnumber></season>`,
		"show/Season 1/Plan.S01E01.mkv": "one",
		"show/Season 1/Plan.S01E01.nfo": `<episodedetails><title>Episode one</title><season>1</season><episode>1</episode></episodedetails>`,
		"show/Season 1/Plan.S01E02.mkv": "two",
		"show/Season 1/Plan.S01E02.nfo": `<episodedetails><title>Episode two</title><season>1</season><episode>2</episode></episodedetails>`,
		"movie.mkv":                     "movie",
		"movie.nfo":                     `<movie><title>Plan movie</title></movie>`,
	} {
		catalogFixtureWrite(t, f, name, content)
	}
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "download-plan-scan")

	catalog := f.call(t, f.owner.ID, http.MethodGet, "/api/media-library/v1/catalog/items?limit=100", nil)
	var page catalogCardPage
	if catalog.Code != http.StatusOK || json.Unmarshal(catalog.Body.Bytes(), &page) != nil {
		t.Fatalf("catalog: %d %s", catalog.Code, catalog.Body)
	}
	var seriesID, movieID string
	for _, item := range page.Items {
		switch item.Title {
		case "Plan series":
			seriesID = item.Ref.ItemID
		case "Plan movie":
			movieID = item.Ref.ItemID
		}
	}
	if seriesID == "" || movieID == "" {
		t.Fatalf("missing plan fixtures: %+v", page.Items)
	}

	seriesPlan := f.call(t, f.owner.ID, http.MethodPost,
		fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/download-plan", library.ID, seriesID),
		map[string]any{})
	if seriesPlan.Code != http.StatusOK {
		t.Fatalf("series plan: %d %s", seriesPlan.Code, seriesPlan.Body)
	}
	var series struct {
		WorkID string `json:"workId"`
		Items  []struct {
			ItemID        string `json:"itemId"`
			EditionID     string `json:"editionId"`
			VariantID     string `json:"variantId"`
			BindingID     string `json:"bindingId"`
			EpisodeNumber int    `json:"episodeNumber"`
			Size          int64  `json:"size"`
			Identity      string `json:"identity"`
			Modified      string `json:"modified"`
		} `json:"items"`
	}
	if err := json.Unmarshal(seriesPlan.Body.Bytes(), &series); err != nil || series.WorkID != seriesID || len(series.Items) != 2 {
		t.Fatalf("series plan body: %d %s", seriesPlan.Code, seriesPlan.Body)
	}
	if series.Items[0].EpisodeNumber != 1 || series.Items[1].EpisodeNumber != 2 {
		t.Fatalf("episode order: %+v", series.Items)
	}
	for _, item := range series.Items {
		if item.ItemID == "" || item.EditionID == "" || item.VariantID == "" || item.BindingID == "" || item.Size <= 0 || item.Identity == "" || item.Modified == "" {
			t.Fatalf("incomplete plan entry: %+v", item)
		}
	}
	if strings.Contains(seriesPlan.Body.String(), "/films/") || strings.Contains(seriesPlan.Body.String(), "configurationRef") {
		t.Fatalf("private source leaked: %s", seriesPlan.Body)
	}

	seasons := f.call(t, f.owner.ID, http.MethodGet,
		fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/seasons", library.ID, seriesID), nil)
	var seasonPage catalogStructurePage[catalogSeason]
	if seasons.Code != http.StatusOK || json.Unmarshal(seasons.Body.Bytes(), &seasonPage) != nil || len(seasonPage.Items) != 1 {
		t.Fatalf("seasons: %d %s", seasons.Code, seasons.Body)
	}
	seasonPlan := f.call(t, f.owner.ID, http.MethodPost,
		fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/download-plan", library.ID, seriesID),
		map[string]any{"seasonId": seasonPage.Items[0].SeasonID})
	if seasonPlan.Code != http.StatusOK || !strings.Contains(seasonPlan.Body.String(), `"episodeNumber":2`) {
		t.Fatalf("season plan: %d %s", seasonPlan.Code, seasonPlan.Body)
	}

	moviePlan := f.call(t, f.owner.ID, http.MethodPost,
		fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/download-plan", library.ID, movieID),
		map[string]any{})
	if moviePlan.Code != http.StatusOK || !strings.Contains(moviePlan.Body.String(), `"itemId":"`+movieID+`"`) {
		t.Fatalf("movie plan: %d %s", moviePlan.Code, moviePlan.Body)
	}
}
