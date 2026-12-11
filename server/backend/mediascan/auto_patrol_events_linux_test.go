//go:build linux

package mediascan

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestPatrolEventsWaitForMediaCloseAndWatchNewDirectories(t *testing.T) {
	events := newPatrolEvents()
	if events == nil {
		t.Fatal("inotify unavailable")
	}
	defer events.close()
	root := t.TempDir()
	dir, err := os.Open(root)
	if err != nil {
		t.Fatal(err)
	}
	events.begin()
	events.add(dir)
	events.finish()
	if err := dir.Close(); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "incoming.part"), []byte("partial"), 0o600); err != nil {
		t.Fatal(err)
	}
	if events.changed() {
		t.Fatal("partial download triggered a media patrol")
	}
	file, err := os.Create(filepath.Join(root, "Film.mkv"))
	if err != nil {
		t.Fatal(err)
	}
	if events.changed() {
		t.Fatal("open regular file triggered a media patrol")
	}
	if err := file.Close(); err != nil {
		t.Fatal(err)
	}
	await := func() {
		t.Helper()
		deadline := time.Now().Add(time.Second)
		for !events.changed() {
			if time.Now().After(deadline) {
				t.Fatal("media patrol was not notified")
			}
			time.Sleep(10 * time.Millisecond)
		}
	}
	await()
	if err := os.Rename(filepath.Join(root, "incoming.part"), filepath.Join(root, "Second Film.mp4")); err != nil {
		t.Fatal(err)
	}
	await()
	if err := os.Mkdir(filepath.Join(root, "Series"), 0o700); err != nil {
		t.Fatal(err)
	}
	await()
}
