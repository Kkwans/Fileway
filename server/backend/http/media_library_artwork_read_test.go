package fbhttp

import (
	"bytes"
	"errors"
	"io"
	"io/fs"
	"testing"
)

func TestReadArtworkFileBoundedAndReauthorized(t *testing.T) {
	for _, tc := range []struct {
		name                       string
		have, size, revoke, checks int
		want                       error
	}{
		{"poster", 38000, 38000, 0, 2, nil},
		{"multiple chunks", mediaReadChunk + 1, mediaReadChunk + 1, 0, 3, nil},
		{"short", 100, 101, 0, 2, io.ErrUnexpectedEOF},
		{"grew", 101, 100, 0, 2, fs.ErrInvalid},
		{"over budget", 1, mediaArtworkBytes + 1, 0, 0, fs.ErrInvalid},
		{"revoked between chunks", mediaReadChunk + 1, mediaReadChunk + 1, 2, 2, fs.ErrPermission},
		{"revoked before EOF", 100, 100, 2, 2, fs.ErrPermission},
	} {
		t.Run(tc.name, func(t *testing.T) {
			content := bytes.Repeat([]byte{17}, tc.have)
			checks := 0
			reader := &artworkAuthorizedReader{reader: bytes.NewReader(content), check: func() error {
				checks++
				if checks == tc.revoke {
					return fs.ErrPermission
				}
				return nil
			}}
			result, err := readArtworkFile(reader, int64(tc.size), mediaArtworkBytes)
			if !errors.Is(err, tc.want) || checks != tc.checks || err != nil && result != nil || err == nil && !bytes.Equal(result, content) {
				t.Fatalf("checks=%d length=%d err=%v", checks, len(result), err)
			}
		})
	}
}
