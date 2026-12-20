//go:build windows

package files

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"unsafe"

	"github.com/spf13/afero"
	"golang.org/x/sys/windows"
)

// Compare to the original three-name walk. Neither check can rely on a
// verdict from an earlier call, even for exactly the same public spelling.
func checkPrivatePathParity(t *testing.T, fs afero.Fs, name string, private bool) {
	t.Helper()
	general := IsUploadPartPath(name) || isPrivateMediaResourcePath(fs, name) || resolvedPrivateResourcePath(fs, name)
	if got := IsPrivateResourcePath(fs, name); got != general || got != private {
		t.Fatalf("private=%v general=%v want=%v for %q", got, general, private, name)
	}
}

func TestCanonicalPrivatePathRechecksReplacementAndFallbacks(t *testing.T) {
	root := t.TempDir()
	catalog := filepath.Join(root, MediaLibraryDirectory)
	if err := os.Mkdir(catalog, 0700); err != nil {
		t.Fatal(err)
	}
	database := filepath.Join(catalog, "catalog.db")
	release, err := ProtectMediaLibraryDatabase(database)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = release() }()
	fs := afero.NewBasePathFs(afero.NewOsFs(), root)
	leaf := filepath.Join(root, "movie.mp4")
	if err := os.WriteFile(leaf, []byte("ordinary"), 0600); err != nil {
		t.Fatal(err)
	}
	checkPrivatePathParity(t, fs, "/movie.mp4", false)
	checkPrivatePathParity(t, NewDriveFs(), WindowsPathToVirtual(leaf), false)
	checkPrivatePathParity(t, afero.NewOsFs(), leaf, false)
	for _, suffix := range []string{"", "-wal", "-shm", "-journal"} {
		if err := os.WriteFile(database+suffix, []byte("private"), 0600); err != nil {
			t.Fatal(err)
		}
		if err := os.Remove(leaf); err != nil {
			t.Fatal(err)
		}
		if err := os.Link(database+suffix, leaf); err != nil {
			t.Fatal(err)
		}
		checkPrivatePathParity(t, fs, "/movie.mp4", true)
		checkPrivatePathParity(t, NewDriveFs(), WindowsPathToVirtual(leaf), true)
		if err := os.Remove(leaf); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(leaf, []byte("ordinary"), 0600); err != nil {
			t.Fatal(err)
		}
		checkPrivatePathParity(t, fs, "/movie.mp4", false)
	}
	if _, ok := checkCanonicalPrivatePath(fs, "/missing/next"); ok {
		t.Fatal("accepted missing path without ancestor checks")
	}
	checkPrivatePathParity(t, fs, "/missing/next", false)
	part := UploadPartPrefix + strings.Repeat("a", 32) + ".part"
	if err := os.Mkdir(filepath.Join(root, part), 0700); err != nil {
		t.Fatal(err)
	}
	checkPrivatePathParity(t, fs, "/"+part+"/missing", true)
	junction := filepath.Join(root, "jump")
	if err := exec.Command("cmd.exe", "/C", "mklink", "/J", junction, catalog).Run(); err != nil {
		t.Fatal(err)
	}
	defer func() { _ = os.Remove(junction) }()
	if _, ok := checkCanonicalPrivatePath(fs, "/jump/catalog.db"); ok {
		t.Fatal("junction took canonical path")
	}
	checkPrivatePathParity(t, fs, "/jump/catalog.db", true)
	checkPrivatePathParity(t, fs, "/jump/later", true)
	t.Run("symbolic-link", func(t *testing.T) {
		alias := filepath.Join(root, "video.mp4")
		if err := os.Symlink(leaf, alias); err != nil {
			t.Skipf("symbolic links unavailable: %v", err)
		}
		if _, ok := checkCanonicalPrivatePath(fs, "/video.mp4"); ok {
			t.Fatal("symlink took canonical path")
		}
		checkPrivatePathParity(t, fs, "/video.mp4", false)
		if err := os.Remove(alias); err != nil {
			t.Fatal(err)
		}
		if err := os.Symlink(database, alias); err != nil {
			t.Fatal(err)
		}
		checkPrivatePathParity(t, fs, "/video.mp4", true)
	})
}

func TestCanonicalPrivatePathCaseSensitiveDirectoryFallsBack(t *testing.T) {
	root := t.TempDir()
	scope := filepath.Join(root, "Case")
	if err := os.Mkdir(scope, 0700); err != nil {
		t.Fatal(err)
	}
	input, err := windows.UTF16PtrFromString(scope)
	if err != nil {
		t.Fatal(err)
	}
	h, err := windows.CreateFile(input, windows.GENERIC_READ|windows.GENERIC_WRITE|windows.DELETE,
		subtitleWindowsShare, nil, windows.OPEN_EXISTING, windows.FILE_FLAG_BACKUP_SEMANTICS, 0)
	if err != nil {
		t.Fatal(err)
	}
	flags := uint32(windows.FILE_CS_FLAG_CASE_SENSITIVE_DIR)
	err = windows.SetFileInformationByHandle(h, windows.FileCaseSensitiveInfo, (*byte)(unsafe.Pointer(&flags)), uint32(unsafe.Sizeof(flags)))
	_ = windows.CloseHandle(h)
	if err != nil {
		t.Skipf("per-directory case sensitivity unavailable on test volume: %v", err)
	}
	catalog := filepath.Join(root, MediaLibraryDirectory)
	if err := os.Mkdir(catalog, 0700); err != nil {
		t.Fatal(err)
	}
	db := filepath.Join(catalog, "catalog.db")
	if err := os.WriteFile(db, []byte("private"), 0600); err != nil {
		t.Fatal(err)
	}
	release, err := ProtectMediaLibraryDatabase(db)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = release() }()
	if err := os.WriteFile(filepath.Join(scope, "clip"), []byte("public"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Link(db, filepath.Join(scope, "CLIP")); err != nil {
		t.Fatal(err)
	}
	fs := afero.NewBasePathFs(afero.NewOsFs(), root)
	for _, name := range []string{"/Case/clip", "/Case/CLIP"} {
		if _, ok := checkCanonicalPrivatePath(fs, name); ok {
			t.Fatal("unexpected case-sensitive shortcut")
		}
		checkPrivatePathParity(t, fs, name, name == "/Case/CLIP")
	}
}

func BenchmarkWindowsPrivatePathCheck(b *testing.B) {
	root := b.TempDir()
	dir := filepath.Join(root, "library", "films", "series", "season", "episodes")
	catalog := filepath.Join(root, MediaLibraryDirectory)
	for _, p := range []string{dir, catalog} {
		if err := os.MkdirAll(p, 0700); err != nil {
			b.Fatal(err)
		}
	}
	db := filepath.Join(catalog, "catalog.db")
	if err := os.WriteFile(db, []byte("private"), 0600); err != nil {
		b.Fatal(err)
	}
	release, err := ProtectMediaLibraryDatabase(db)
	if err != nil {
		b.Fatal(err)
	}
	defer func() { _ = release() }()
	if err := os.WriteFile(filepath.Join(dir, "sample.mkv"), []byte("movie"), 0600); err != nil {
		b.Fatal(err)
	}
	fs := afero.NewBasePathFs(afero.NewOsFs(), dir)
	const name = "/sample.mkv"
	if private, ok := checkCanonicalPrivatePath(fs, name); !ok || private {
		b.Skip("ordinary path unavailable on this test volume")
	}
	b.Run("original", func(b *testing.B) {
		for b.Loop() {
			if IsUploadPartPath(name) || isPrivateMediaResourcePath(fs, name) || resolvedPrivateResourcePath(fs, name) {
				b.Fatal("ordinary path rejected")
			}
		}
	})
	b.Run("canonical", func(b *testing.B) {
		for b.Loop() {
			if IsPrivateResourcePath(fs, name) {
				b.Fatal("ordinary path rejected")
			}
		}
	})
}
