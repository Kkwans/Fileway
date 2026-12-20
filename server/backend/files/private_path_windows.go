//go:build windows

package files

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"unsafe"

	"github.com/spf13/afero"
	"golang.org/x/sys/windows"
)

// Only collapse the three name checks when the original, expanded and
// handle-resolved paths are identical. Missing components, redirects, aliases
// and unfamiliar providers retain the full general-purpose checks below.
// Nothing from this walk is retained for another check, even in one request.
func checkCanonicalPrivatePath(filesystem afero.Fs, name string) (private, checked bool) {
	if isMediaLibraryNamespace(name) {
		return true, true
	}
	var native string
	var err error
	switch fs := filesystem.(type) {
	case *afero.BasePathFs:
		native, err = fs.RealPath(name)
		if err != nil || native != afero.FullBaseFsPath(fs, name) {
			return false, false
		}
		if _, supported, statErr := fs.LstatIfPossible(name); !supported || statErr != nil {
			return false, false
		}
	case *DriveFs:
		native, err = fs.RealPath(name)
	case *afero.OsFs:
		native, err = filepath.Abs(name)
	default:
		return false, false
	}
	if err != nil || len(native) < 3 || native[1:3] != ":\\" || !IsDriveSegment(native[:1]) ||
		filepath.Clean(native) != native || isMediaLibraryNamespace(native) || IsUploadPartPath(native) {
		return false, false
	}
	extended := `\\?\` + native
	input, err := windows.UTF16PtrFromString(extended)
	if err != nil {
		return false, false
	}
	var expanded [512]uint16
	n, err := windows.GetLongPathName(input, &expanded[0], uint32(len(expanded)))
	if err != nil || n == 0 || n >= uint32(len(expanded)) || windows.UTF16ToString(expanded[:n]) != extended {
		return false, false
	}
	leaf, err := os.Stat(native)
	if err != nil || !leaf.IsDir() && !leaf.Mode().IsRegular() {
		return false, false
	}
	root, err := windows.UTF16PtrFromString(native[:3])
	if err != nil {
		return false, false
	}
	const traverse = windows.FILE_TRAVERSE | windows.FILE_READ_ATTRIBUTES | windows.SYNCHRONIZE
	handle, err := windows.CreateFile(root, traverse, subtitleWindowsShare, nil, windows.OPEN_EXISTING,
		windows.FILE_FLAG_BACKUP_SEMANTICS|windows.FILE_FLAG_OPEN_REPARSE_POINT, 0)
	if err != nil {
		return false, false
	}
	file := os.NewFile(uintptr(handle), native[:3])
	defer func() { _ = file.Close() }()
	if !subtitleWindowsVolume(handle, native) {
		return false, false
	}
	// Open each child relative to its checked parent without following
	// reparse points. File.Stat supplies the identity from that handle, not a
	// later reopen by path. This also checks a renamed private directory.
	privateMediaDirectories.RLock()
	defer privateMediaDirectories.RUnlock()
	rest := native[3:]
	for {
		info, statErr := file.Stat()
		if statErr != nil {
			return false, false
		}
		attr, ok := info.Sys().(*syscall.Win32FileAttributeData)
		if !ok || attr.FileAttributes&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 {
			return false, false
		}
		if info.IsDir() {
			// The relative opener uses OBJ_CASE_INSENSITIVE. Never select
			// between case-distinct siblings on behalf of this check.
			var flags uint32
			if windows.GetFileInformationByHandleEx(handle, windows.FileCaseSensitiveInfo,
				(*byte)(unsafe.Pointer(&flags)), uint32(unsafe.Sizeof(flags))) != nil || flags != 0 {
				return false, false
			}
		}
		if isPrivateMediaFileLocked(info) {
			return true, true
		}
		if rest == "" {
			final, finalErr := subtitleWindowsFinalPath(handle)
			return false, finalErr == nil && final == extended && os.SameFile(info, leaf)
		}
		part, next, _ := strings.Cut(rest, `\`)
		if !scopedWindowsValidSegment(part) {
			return false, false
		}
		dir := next != "" || leaf.IsDir()
		access := uint32(windows.FILE_READ_ATTRIBUTES | windows.SYNCHRONIZE)
		if dir {
			access = traverse
		}
		child, openErr := openSubtitleWindowsChild(handle, part, access, dir)
		if openErr != nil {
			return false, false
		}
		_ = file.Close()
		handle, file, rest = child, os.NewFile(uintptr(child), part), next
	}
}

func resolvedPrivateResourcePath(filesystem afero.Fs, name string) bool {
	var native string
	switch fs := filesystem.(type) {
	case *afero.BasePathFs:
		var err error
		native, err = fs.RealPath(name)
		if err != nil {
			return true
		}
		// MemMapFs and other virtual filesystems have no native short aliases.
		_, supported, statErr := fs.LstatIfPossible(name)
		if !supported {
			return false
		}
		if statErr != nil && !os.IsNotExist(statErr) {
			return true
		}
	case *DriveFs:
		var err error
		native, err = fs.RealPath(name)
		if errors.Is(err, errVirtualRoot) {
			return false
		}
		if err != nil {
			return true
		}
	case *afero.OsFs:
		var err error
		native, err = filepath.Abs(name)
		if err != nil {
			return true
		}
	default:
		return false
	}
	// The leaf may not exist yet (POST/PATCH destination). Expand the nearest
	// existing native ancestor, using the current authoritative Fs mapping only.
	for candidate := filepath.Clean(native); ; candidate = filepath.Dir(candidate) {
		extended := candidate
		if !strings.HasPrefix(extended, "\\\\?\\") {
			if strings.HasPrefix(extended, "\\\\") {
				extended = "\\\\?\\UNC\\" + strings.TrimPrefix(extended, "\\\\")
			} else {
				extended = "\\\\?\\" + extended
			}
		}
		input, err := windows.UTF16PtrFromString(extended)
		if err != nil {
			return true
		}
		count, err := windows.GetLongPathName(input, nil, 0)
		if err == nil && count > 0 && count <= 32768 {
			buffer := make([]uint16, count+1)
			written, err := windows.GetLongPathName(input, &buffer[0], uint32(len(buffer)))
			if err != nil || written == 0 || written >= uint32(len(buffer)) {
				return true
			}
			if IsUploadPartPath(windows.UTF16ToString(buffer)) || isPrivateMediaNativePath(windows.UTF16ToString(buffer)) {
				return true
			}
			// A reparse/junction alias can name the same private ancestor without
			// containing either its long or short filename. Inspect metadata only.
			handle, openErr := windows.CreateFile(input, 0, windows.FILE_SHARE_READ|windows.FILE_SHARE_WRITE|windows.FILE_SHARE_DELETE, nil, windows.OPEN_EXISTING, windows.FILE_FLAG_BACKUP_SEMANTICS, 0)
			if openErr != nil {
				return true
			}
			final := make([]uint16, 32768)
			size, finalErr := windows.GetFinalPathNameByHandle(handle, &final[0], uint32(len(final)), 0)
			closeErr := windows.CloseHandle(handle)
			if finalErr != nil || closeErr != nil || size == 0 || size >= uint32(len(final)) {
				return true
			}
			return IsUploadPartPath(windows.UTF16ToString(final)) || isPrivateMediaNativePath(windows.UTF16ToString(final))
		}
		if err == nil {
			return true
		}
		if !errors.Is(err, windows.ERROR_FILE_NOT_FOUND) && !errors.Is(err, windows.ERROR_PATH_NOT_FOUND) {
			return true
		}
		if filepath.Dir(candidate) == candidate {
			return false
		}
	}
}
