package mediascan

import (
	"bytes"
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/files"
	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediasource"
	"github.com/Kkwans/nas-file-browser/backend/mediatools"
	"github.com/spf13/afero"
)

type observationSink struct {
	observations []Observation
	after        func(Observation)
}

func (*observationSink) LookupRevision(context.Context, []byte) (medialibrary.FileObservationRevision, error) {
	return medialibrary.FileObservationRevision{}, nil
}

func (s *observationSink) Observe(_ context.Context, observation Observation) error {
	s.observations = append(s.observations, observation)
	if s.after != nil {
		s.after(observation)
	}
	return nil
}

type scanFixture struct {
	root    string
	binding *medialibrary.LibrarySource
	mu      sync.Mutex
	allowed bool
	calls   int
}

func newScanFixture(t *testing.T) *scanFixture {
	t.Helper()
	root := t.TempDir()
	if err := os.Mkdir(filepath.Join(root, "media"), 0o700); err != nil {
		t.Fatal(err)
	}
	return &scanFixture{root: root, allowed: true, binding: &medialibrary.LibrarySource{
		ID: "binding", ProofEpoch: 1, LibraryID: "library", Source: medialibrary.LocalSource{ID: "source", OwnerUserID: 7, AuthorizationRevision: 1}, RootLocator: []byte("/media"), Revision: 1,
	}}
}

func (f *scanFixture) resolve(context.Context) (mediasource.LocalAuthority, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.calls++
	return mediasource.LocalAuthority{
		FS: afero.NewBasePathFs(afero.NewOsFs(), f.root), ServerRoot: f.root, WorkspaceScope: []byte("/fixture-owner"), CanRead: f.allowed,
		Check: func(string) bool { return true },
	}, nil
}

func (f *scanFixture) write(t *testing.T, relative string, content string) {
	t.Helper()
	name := filepath.Join(f.root, "media", relative)
	if err := os.MkdirAll(filepath.Dir(name), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(name, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}
}

func TestScanLocalEnumeratesBoundedPagesAndRecordsNFOErrorsPerItem(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "folder/good.mp4", "video")
	f.write(t, "folder/good.nfo", "<movie><title>Local title</title></movie>")
	f.write(t, "folder/bad.MKV", "video")
	f.write(t, "folder/bad.nfo", "<movie><title>")
	f.write(t, "folder/ignored.txt", "no media")
	f.write(t, "folder/external.strm", "https://example.invalid")
	f.write(t, ".fileway-media/internal.mp4", "private namespace")
	for index := range 70 {
		f.write(t, fmt.Sprintf("many/%03d.mkv", index), "video")
	}
	sink := &observationSink{}
	result, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{ReadBatch: 7})
	if err != nil {
		t.Fatal(err)
	}
	if result.Directories != 3 || result.Discovered != 72 || result.Observed != 72 || result.NFOFailed != 1 || len(sink.observations) != 72 {
		t.Fatalf("unexpected counts: %+v", result)
	}
	found := map[string]Observation{}
	for _, observation := range sink.observations {
		found[string(observation.Locator)] = observation
		if observation.OwnerUserID != 7 || observation.Binding.SourceID != "source" || !bytes.Equal(observation.Binding.RootLocator, []byte("/media")) || len(observation.ObjectKey) == 0 || observation.SourceVersion == "" {
			t.Fatalf("incomplete observation: %+v", observation)
		}
	}
	good := found["/media/folder/good.mp4"]
	if good.NFOStatus != NFOParsed || good.NFO == nil || len(good.NFO.Document.Items) != 1 || good.NFO.Document.Items[0].Fields["title"][0] != "Local title" {
		t.Fatalf("good sidecar: %+v", good)
	}
	digest := sha256.Sum256([]byte("<movie><title>Local title</title></movie>"))
	if !bytes.Equal(good.NFO.SourceKey, []byte("/media/folder/good.nfo")) || !bytes.Equal(good.NFO.Digest, digest[:]) || good.NFO.ParserVersion != 1 || good.NFO.AssociationAmbiguous {
		t.Fatalf("sidecar evidence: %+v", good.NFO)
	}
	bad := found["/media/folder/bad.MKV"]
	if bad.NFOStatus != NFOInvalid || bad.NFO != nil {
		t.Fatalf("bad sidecar: %+v", bad)
	}
	if f.calls < result.Observed*2 {
		t.Fatalf("source authority was not resolved for each file: %d", f.calls)
	}
}

type filteredMapSink struct {
	observationSink
	filtered map[string]string
}

func (s *filteredMapSink) LookupFilteredVersions(context.Context, medialibrary.SourceBindingRef) (map[string]string, error) {
	return s.filtered, nil
}

func TestScanLocalIncrementalSkipsUnchangedFilteredTransportStream(t *testing.T) {
	f := newScanFixture(t)
	transport := make([]byte, 4*188)
	for packet := range 4 {
		transport[packet*188] = 0x47
	}
	f.write(t, "source.ts", string(transport))
	f.write(t, "changed.ts", string(transport))
	info, err := os.Stat(filepath.Join(f.root, "media", "source.ts"))
	if err != nil {
		t.Fatal(err)
	}
	sink := &filteredMapSink{filtered: map[string]string{
		"/media/source.ts":  fmt.Sprintf("v1:%d:%d", info.Size(), info.ModTime().UnixNano()),
		"/media/changed.ts": "old-version",
	}}
	result, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{Mode: medialibrary.ScanModeIncremental})
	if err != nil {
		t.Fatal(err)
	}
	if result.Observed != 1 || len(sink.observations) != 1 || string(sink.observations[0].Locator) != "/media/changed.ts" {
		t.Fatalf("filtered source reuse mismatch: result=%+v observations=%+v", result, sink.observations)
	}
}

func TestScanLocalSkipsPromotionalSampleClips(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "movie/film.mkv", "video")
	f.write(t, "movie/【更多无水印蓝光原盘请访问 www.BBQDDQ.com】【更多无水印蓝光原盘请访问 www.BBQDDQ.com】.MP4", "sample")
	f.write(t, "Real.Movie.2020/【更多无水印高清电影请访问 www.HDBTHD.com】【更多无水印高清电影请访问 www.HDBTHD.com】.MP4", "sample")
	sink := &observationSink{}
	result, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{})
	if err != nil {
		t.Fatal(err)
	}
	if result.Observed != 1 || len(sink.observations) != 1 || string(sink.observations[0].Locator) != "/media/movie/film.mkv" {
		t.Fatalf("promotional sample entered the work catalog: result=%+v observations=%+v", result, sink.observations)
	}
}

func TestScanLocalDurationProbeKeepsUnknownEvidenceWithoutFailingScan(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "short.mkv", "video")
	f.write(t, "unknown.mkv", "video")
	sink := &observationSink{}
	calls := 0
	result, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{ProbeMedia: func(_ context.Context, file *os.File) (mediatools.MediaObservation, error) {
		calls++
		if strings.HasSuffix(file.Name(), "short.mkv") {
			return mediatools.MediaObservation{DurationMs: 59*60_000 + 59_999, VideoCodec: "h264", DynamicRange: "sdr"}, nil
		}
		return mediatools.MediaObservation{}, errors.New("probe unavailable")
	}})
	if err != nil {
		t.Fatal(err)
	}
	if calls != 2 || result.ProbeFailed != 1 || len(sink.observations) != 2 {
		t.Fatalf("probe result: calls=%d result=%+v observations=%d", calls, result, len(sink.observations))
	}
	for _, observation := range sink.observations {
		if strings.HasSuffix(string(observation.Locator), "short.mkv") && (observation.DurationMs != 59*60_000+59_999 || observation.Technical == nil || observation.Technical.VideoCodec != "h264") {
			t.Fatalf("short technical evidence lost: %+v", observation)
		}
		if strings.HasSuffix(string(observation.Locator), "unknown.mkv") && (observation.DurationMs != 0 || observation.Technical != nil) {
			t.Fatalf("failed probe fabricated evidence: %+v", observation)
		}
	}
}

func TestScanLocalDistinguishesTypeScriptFromMPEGTransportStreams(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "PinHarness/index.ts", "export const value = 1;\n")
	transport := make([]byte, 4*188)
	for packet := range 4 {
		transport[packet*188] = 0x47
	}
	f.write(t, "movies/film.TS", string(transport))
	sink := &observationSink{}
	result, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{})
	if err != nil {
		t.Fatal(err)
	}
	if result.Observed != 1 || len(sink.observations) != 1 || string(sink.observations[0].Locator) != "/media/movies/film.TS" {
		t.Fatalf("source code entered media catalog: result=%+v observations=%+v", result, sink.observations)
	}
}

func TestScanLocalRetainsParentDirectoryYearEvidence(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "Echo (2020) 1080p/film.mkv", "video")
	sink := &observationSink{}
	if _, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{}); err != nil {
		t.Fatal(err)
	}
	if len(sink.observations) != 1 || sink.observations[0].ParsedName == nil ||
		sink.observations[0].ParsedName.Directory == nil || sink.observations[0].ParsedName.Directory.Year == nil ||
		*sink.observations[0].ParsedName.Directory.Year != 2020 {
		t.Fatalf("directory evidence was not observed: %+v", sink.observations)
	}
}

func TestScanLocalDirectoryNFOUsesConservativeAssociation(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "single/film.mkv", "video")
	f.write(t, "single/movie.nfo", "<movie><title>Single</title></movie>")
	f.write(t, "multiple/a.mkv", "video")
	f.write(t, "multiple/b.mkv", "video")
	f.write(t, "multiple/movie.mp4", "video")
	f.write(t, "multiple/movie.nfo", "<movie><title>Shared</title></movie>")
	f.write(t, "multiple/a.nfo", "<movie><title>Exact</title></movie>")
	sink := &observationSink{}
	if _, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{ReadBatch: 1}); err != nil {
		t.Fatal(err)
	}
	observed := map[string]Observation{}
	for _, item := range sink.observations {
		observed[string(item.Locator)] = item
	}
	for _, tc := range []struct {
		locator, source, title string
		ambiguous              bool
	}{
		{"/media/single/film.mkv", "/media/single/movie.nfo", "Single", false},
		{"/media/multiple/a.mkv", "/media/multiple/a.nfo", "Exact", false},
		{"/media/multiple/b.mkv", "/media/multiple/movie.nfo", "Shared", true},
		{"/media/multiple/movie.mp4", "/media/multiple/movie.nfo", "Shared", true},
	} {
		item := observed[tc.locator]
		if item.NFO == nil || item.NFOStatus != NFOParsed || string(item.NFO.SourceKey) != tc.source || item.NFO.Document.Items[0].Fields["title"][0] != tc.title || item.NFO.AssociationAmbiguous != tc.ambiguous {
			t.Fatalf("%s: %+v", tc.locator, item.NFO)
		}
	}
}

func TestDisplayTitleKeepsFullLongFilename(t *testing.T) {
	name := strings.Repeat("片", 220)
	if got := displayTitle(name + ".mkv"); got != name {
		t.Fatalf("long title truncated: runes=%d", len([]rune(got)))
	}
}

func TestScanLocalCancellationAndRevocationStopBeforeNextObservation(t *testing.T) {
	for _, mode := range []string{"cancel", "revoke"} {
		t.Run(mode, func(t *testing.T) {
			f := newScanFixture(t)
			for index := range 5 {
				f.write(t, fmt.Sprintf("%d.mp4", index), "video")
			}
			ctx, cancel := context.WithCancel(t.Context())
			defer cancel()
			sink := &observationSink{}
			sink.after = func(Observation) {
				if mode == "cancel" {
					cancel()
				} else {
					f.mu.Lock()
					f.allowed = false
					f.mu.Unlock()
				}
			}
			result, err := ScanLocal(ctx, 7, f.binding, f.resolve, sink, Options{ReadBatch: 1})
			want := error(context.Canceled)
			if mode == "revoke" {
				want = fs.ErrPermission
			}
			if !errors.Is(err, want) || result.Observed != 1 || len(sink.observations) != 1 {
				t.Fatalf("result=%+v observations=%d error=%v", result, len(sink.observations), err)
			}
		})
	}
}

func TestScanLocalPreservesNativeIdentityAcrossRepeatAndRejectsReplacementIdentity(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "same.mp4", "original")
	first := &observationSink{}
	if _, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, first, Options{}); err != nil {
		t.Fatal(err)
	}
	second := &observationSink{}
	if _, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, second, Options{}); err != nil {
		t.Fatal(err)
	}
	if len(first.observations) != 1 || len(second.observations) != 1 || !bytes.Equal(first.observations[0].ObjectKey, second.observations[0].ObjectKey) {
		t.Fatal("unchanged source did not retain object evidence")
	}
	if first.observations[0].Identity != IdentityNative {
		t.Skip("fixture filesystem does not expose birth-qualified native identity")
	}
	// Prepare a different object before removing the original, so inode reuse
	// cannot make this test a function of filesystem allocation policy.
	f.write(t, "replacement.tmp", "new bytes")
	if err := os.Remove(filepath.Join(f.root, "media", "same.mp4")); err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(filepath.Join(f.root, "media", "replacement.tmp"), filepath.Join(f.root, "media", "same.mp4")); err != nil {
		t.Fatal(err)
	}
	replaced := &observationSink{}
	if _, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, replaced, Options{}); err != nil {
		t.Fatal(err)
	}
	if len(replaced.observations) != 1 || bytes.Equal(first.observations[0].ObjectKey, replaced.observations[0].ObjectKey) {
		t.Fatal("replacement inherited native identity")
	}
}

func TestScanLocalChangedDirectoryDoesNotComplete(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "one.mp4", "video")
	sink := &observationSink{after: func(Observation) { f.write(t, "late.txt", "changed") }}
	_, err := ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{ReadBatch: 1})
	if !errors.Is(err, ErrDirectoryChanged) {
		t.Fatalf("changed directory should abort: %v", err)
	}
}

func TestScanLocalRejectsWrongOwnerBeforeResolvingAuthority(t *testing.T) {
	f := newScanFixture(t)
	_, err := ScanLocal(t.Context(), 8, f.binding, f.resolve, &observationSink{}, Options{})
	if !errors.Is(err, fs.ErrInvalid) || f.calls != 0 {
		t.Fatalf("owner mismatch: %v, authority calls=%d", err, f.calls)
	}
}

func TestScanLocalRechecksPerFileScope(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, "denied.mp4", "video")
	resolve := func(ctx context.Context) (mediasource.LocalAuthority, error) {
		authority, err := f.resolve(ctx)
		authority.Check = func(locator string) bool { return locator != "/media/denied.mp4" }
		return authority, err
	}
	sink := &observationSink{}
	_, err := ScanLocal(t.Context(), 7, f.binding, resolve, sink, Options{})
	if !errors.Is(err, fs.ErrPermission) || len(sink.observations) != 0 {
		t.Fatalf("denied file entered catalog: observations=%d error=%v", len(sink.observations), err)
	}
}

func TestScanLocalRejectsPrivateCatalogHardLink(t *testing.T) {
	f := newScanFixture(t)
	f.write(t, ".fileway-media/catalog.db", "private")
	database := filepath.Join(f.root, "media", ".fileway-media", "catalog.db")
	release, err := files.ProtectMediaLibraryDatabase(database)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := release(); err != nil {
			t.Error(err)
		}
	})
	if err := os.Link(database, filepath.Join(f.root, "media", "alias.mp4")); err != nil {
		t.Skipf("fixture filesystem cannot create hard link: %v", err)
	}
	sink := &observationSink{}
	_, err = ScanLocal(t.Context(), 7, f.binding, f.resolve, sink, Options{})
	if !errors.Is(err, fs.ErrPermission) || len(sink.observations) != 0 {
		t.Fatalf("private alias entered catalog: observations=%d error=%v", len(sink.observations), err)
	}
}
