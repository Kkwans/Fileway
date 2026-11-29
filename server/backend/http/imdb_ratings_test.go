package fbhttp

import (
	"strings"
	"testing"
)

func TestIMDbRatingIndexLookup(t *testing.T) {
	index, err := parseIMDbRatingIndex(strings.NewReader("{\"imdb\":\"tt0111161\",\"rating\":8.8,\"votes\":2900000}\n"))
	if err != nil {
		t.Fatal(err)
	}
	record := index.lookup("tt0111161")
	if record == nil || record.Rating != 8.8 || record.Votes != 2900000 {
		t.Fatalf("record = %+v", record)
	}
	if index.lookup("tt0000000") != nil {
		t.Fatal("unknown IMDb id matched")
	}
}
