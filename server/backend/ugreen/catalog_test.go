package ugreen

import (
	"context"
	"encoding/json"
	"net/http"
	"testing"
	"time"
)

func TestCatalogMethodsMapGreenLinkResponses(t *testing.T) {
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Query().Get("token") != "catalog-token" {
			t.Errorf("missing token")
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		switch r.URL.Path {
		case "/ugreen/v2/video/media_lib/status":
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{"media_lib_scan_status_arr": []map[string]any{
				{"media_lib_set_id": 7, "media_name": "Movies", "video_count": 2, "scan_status": 4, "could_view": true},
			}}})
		case "/ugreen/v2/video/mediaLibSet/poster-wall":
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{"total_num": 1, "is_last_page": true, "video_arr": []map[string]any{
				{"ug_video_info_id": 99, "category_id": "category", "name": "Example", "year": 2024, "score": 7.5, "type": 1, "poster_path": "https://nas/poster.webp", "backdrop_path": "https://nas/backdrop.webp", "file_path": []string{"/volume1/example.mkv"}, "media_lib_set_id": 7},
			}}})
		case "/ugreen/v1/video/search":
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{
				"movies_list": map[string]any{"total_num": 1, "is_last_page": true, "video_arr": []map[string]any{
					{"video_info": map[string]any{"ug_video_info_id": 99, "category_id": "category", "name": "蓝风筝", "year": 1994, "score": 7.25, "type": 1, "media_lib_set_id": 7}},
				}},
				"tv_list": map[string]any{"total_num": 0, "is_last_page": true, "video_arr": nil},
			}})
		case "/ugreen/v1/video/details/getMovie":
			_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": map[string]any{
				"video_info":       map[string]any{"ug_video_info_id": 99, "name": "Example", "type": 1, "media_lib_set_id": 7, "duration": 7200},
				"file_information": []map[string]any{{"file_id": 3, "name": "Example.mkv", "path": "/volume1/example.mkv", "size": 1234, "duration": 7200}},
				"play_status":      map[string]any{"current_play_time": 120, "progress": 0.01},
			}})
		default:
			http.NotFound(w, r)
		}
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	client.token = "catalog-token"
	client.tokenAt = time.Now()

	libraries, err := client.Libraries(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	if len(libraries) != 1 || libraries[0].ID != 7 || libraries[0].Name != "Movies" {
		t.Fatalf("unexpected libraries: %#v", libraries)
	}

	page, err := client.PosterWall(context.Background(), 7, 1, 20)
	if err != nil {
		t.Fatal(err)
	}
	if page.Total != 1 || !page.IsLastPage || len(page.Videos) != 1 || page.Videos[0].ID != 99 || page.Videos[0].FilePaths[0] != "/volume1/example.mkv" {
		t.Fatalf("unexpected poster wall: %#v", page)
	}

	search, err := client.Search(context.Background(), "蓝风筝", 1, 20)
	if err != nil {
		t.Fatal(err)
	}
	if search.Movies.Total != 1 || len(search.Movies.Videos) != 1 || search.Movies.Videos[0].ID != 99 || search.Movies.Videos[0].Name != "蓝风筝" {
		t.Fatalf("unexpected search result: %#v", search)
	}

	detail, err := client.MovieDetail(context.Background(), 99, 7)
	if err != nil {
		t.Fatal(err)
	}
	if detail.Video.ID != 99 || detail.Video.Duration != 7200 || len(detail.Files) != 1 || detail.Files[0].Size != 1234 || detail.PlayStatus.CurrentPlayTime != 120 {
		t.Fatalf("unexpected detail: %#v", detail)
	}
}
