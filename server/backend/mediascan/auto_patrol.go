package mediascan

import (
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"hash"
	"io"
	"io/fs"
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
	patrolDirsPerBatch        = 128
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
	walk := patrolWalk{pending: []patrolDirectory{{}}, digest: sha256.New()}
	for len(walk.pending) != 0 {
		if err := walk.advance(ctx, source, patrolDirsPerBatch); err != nil {
			return fingerprint, false
		}
		if len(walk.pending) != 0 {
			// Leave capacity for interactive reads and scan workers between batches.
			timer := time.NewTimer(20 * time.Millisecond)
			select {
			case <-ctx.Done():
				timer.Stop()
				return fingerprint, false
			case <-timer.C:
			}
		}
	}
	copy(fingerprint[:], walk.digest.Sum(nil))
	return fingerprint, true
}

type patrolDirectory struct {
	locator string
	depth   int
}

type patrolWalk struct {
	pending []patrolDirectory
	digest  hash.Hash
}

func (walk *patrolWalk) advance(ctx context.Context, source *mediasource.Local, limit int) error {
	for visited := 0; visited < limit && len(walk.pending) > 0; visited++ {
		last := len(walk.pending) - 1
		entry := walk.pending[last]
		walk.pending[last] = patrolDirectory{}
		walk.pending = walk.pending[:last]
		if entry.depth > defaultScanMaxDepth {
			return ErrDepthLimit
		}
		children, err := readPatrolDirectory(ctx, source, entry.locator, walk.digest)
		if err != nil {
			return err
		}
		for i := len(children) - 1; i >= 0; i-- {
			walk.pending = append(walk.pending, patrolDirectory{children[i], entry.depth + 1})
		}
	}
	return nil
}

func readPatrolDirectory(ctx context.Context, source *mediasource.Local, locator string, hasher io.Writer) ([]string, error) {
	dir, err := source.Open(ctx, locator, true)
	if err != nil {
		return nil, err
	}
	defer func() { _ = dir.Close() }()
	info, stamp, err := dir.State()
	if err != nil {
		return nil, err
	}
	if info == nil || files.IsPrivateMediaFile(info) {
		return nil, fs.ErrPermission
	}
	_, _ = fmt.Fprintf(hasher, "D:%q:%d\n", locator, info.ModTime().UnixNano())
	var subdirs []string
	var fileRecords []string
	for {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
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
				fi, infoErr := entry.Info()
				if infoErr != nil {
					return nil, infoErr
				}
				if fi == nil {
					return nil, fs.ErrInvalid
				}
				fileRecords = append(fileRecords, fmt.Sprintf("F:%q:%d:%d", name, fi.Size(), fi.ModTime().UnixNano()))
			}
		}
		if readErr != nil {
			if errors.Is(readErr, io.EOF) {
				break
			}
			return nil, readErr
		}
		if len(entries) == 0 {
			return nil, io.ErrNoProgress
		}
	}
	if _, latestStamp, err := dir.State(); err != nil {
		return nil, err
	} else if latestStamp != stamp {
		return nil, ErrDirectoryChanged
	}
	slices.Sort(fileRecords)
	for _, rec := range fileRecords {
		_, _ = io.WriteString(hasher, rec+"\n")
	}
	slices.Sort(subdirs)
	return subdirs, nil
}
