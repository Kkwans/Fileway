package mediascan

import (
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"
	"os"
	"slices"
	"strings"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/files"
	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediasource"
)

const (
	DefaultAutoPatrolInterval = 5 * time.Minute
	maxPatrolDirsPerSource    = 512
	maxPatrolDepth            = 32
	patrolReadBatch           = 128
)

// StartAutoPatrol launches a lightweight periodic incremental patrol goroutine
// that watches all active attested library sources for added/removed/renamed
// media files (compatible with NAS / Docker / FUSE volumes where OS inotify
// may not fire) and enqueues ScanModeIncremental scans automatically.
// Calling StartAutoPatrol with interval <= 0 or more than once is a no-op.
func (s *Scheduler) StartAutoPatrol(interval time.Duration) {
	if s == nil || interval <= 0 {
		return
	}
	s.mu.Lock()
	if s.closing || s.patrolStarted {
		s.mu.Unlock()
		return
	}
	s.patrolStarted = true
	s.wg.Add(1)
	s.mu.Unlock()

	go func() {
		defer s.wg.Done()
		_, _ = s.PatrolOnce(s.ctx)
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-s.ctx.Done():
				return
			case <-ticker.C:
				if err := s.Ready(s.ctx); err != nil {
					return
				}
				_, _ = s.PatrolOnce(s.ctx)
			}
		}
	}()
}

// PatrolOnce checks every active library source once using a lightweight
// directory-tree fingerprint (never opening video files or invoking ffprobe).
// New sources and changed observations enqueue an incremental scan; the catalog
// keeps the last accepted observation so downtime cannot hide new files.
func (s *Scheduler) PatrolOnce(ctx context.Context) (int, error) {
	if err := s.Ready(ctx); err != nil {
		return 0, err
	}
	if !s.patrolMu.TryLock() {
		return 0, nil
	}
	defer s.patrolMu.Unlock()
	enqueued := 0
	var firstErr error
	after := ""
	for ctx.Err() == nil {
		page, err := s.coord.ListActiveLibrarySources(ctx, after, 50)
		if err != nil {
			return enqueued, err
		}
		for _, binding := range page.Items {
			if ctx.Err() != nil {
				return enqueued, ctx.Err()
			}
			b := binding
			fp, ok := s.fingerprintSource(ctx, &b)
			if !ok {
				continue
			}
			queued, err := s.coord.EnqueuePatrolScan(ctx, b.Source.OwnerUserID, b.Ref(), LocalRulesRevision, fp)
			if err != nil {
				if firstErr == nil {
					firstErr = err
				}
				continue
			}
			if queued {
				enqueued++
				s.Wake()
			}
		}
		if page.NextCursor == "" {
			break
		}
		after = page.NextCursor
	}
	return enqueued, firstErr
}

func (s *Scheduler) fingerprintSource(ctx context.Context, binding *medialibrary.LibrarySource) ([sha256.Size]byte, bool) {
	var fingerprint [sha256.Size]byte
	resolve := func(reqCtx context.Context) (mediasource.LocalAuthority, error) {
		return s.resolve(reqCtx, binding)
	}
	source, err := mediasource.NewLocal(string(binding.RootLocator), resolve)
	if err != nil {
		return fingerprint, false
	}
	hasher := sha256.New()
	visited := 0
	if err := walkPatrolDir(ctx, source, "", 0, hasher, &visited); err != nil {
		return fingerprint, false
	}
	copy(fingerprint[:], hasher.Sum(nil))
	return fingerprint, true
}

func walkPatrolDir(ctx context.Context, source *mediasource.Local, locator string, depth int, hasher io.Writer, visited *int) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	if depth > maxPatrolDepth || *visited >= maxPatrolDirsPerSource {
		return nil
	}
	*visited++
	dir, err := source.Open(ctx, locator, true)
	if err != nil {
		return err
	}
	defer func() { _ = dir.Close() }()
	info, _, err := dir.State()
	if err != nil || info == nil || files.IsPrivateMediaFile(info) {
		return err
	}
	_, _ = fmt.Fprintf(hasher, "D:%s:%d\n", locator, info.ModTime().UnixNano())
	var subdirs []string
	var fileRecords []string
	for {
		entries, readErr := dir.ReadDir(patrolReadBatch)
		for _, entry := range entries {
			name := entry.Name()
			if invalidEntryName(name) || entry.Type()&os.ModeSymlink != 0 {
				continue
			}
			if entry.IsDir() {
				if strings.EqualFold(name, files.MediaLibraryDirectory) {
					continue
				}
				subdirs = append(subdirs, appendLocator(locator, name))
			} else if entry.Type().IsRegular() && (videoName(name) || strings.EqualFold(strings.TrimPrefix(name, "."), "nfo") || strings.HasSuffix(strings.ToLower(name), ".nfo")) {
				if fi, infoErr := entry.Info(); infoErr == nil && fi != nil {
					fileRecords = append(fileRecords, fmt.Sprintf("F:%s:%d:%d", name, fi.Size(), fi.ModTime().UnixNano()))
				} else {
					fileRecords = append(fileRecords, "F:"+name)
				}
			}
		}
		if readErr != nil {
			if errors.Is(readErr, io.EOF) {
				break
			}
			return readErr
		}
	}
	slices.Sort(fileRecords)
	for _, rec := range fileRecords {
		_, _ = io.WriteString(hasher, rec+"\n")
	}
	slices.Sort(subdirs)
	for _, child := range subdirs {
		if err := walkPatrolDir(ctx, source, child, depth+1, hasher, visited); err != nil {
			return err
		}
	}
	return nil
}
