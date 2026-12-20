package transport

import (
	"context"
	"os"
	"time"

	"golang.org/x/sys/windows"
)

// An entry with another hard link is not owned solely by the cache. Do not
// expose it during inspection, even though removal would reject it later.
func privateGalleryFile(file *os.File) bool {
	var detail windows.ByHandleFileInformation
	return windows.GetFileInformationByHandle(windows.Handle(file.Fd()), &detail) == nil &&
		detail.NumberOfLinks == 1 &&
		detail.FileAttributes&(windows.FILE_ATTRIBUTE_REPARSE_POINT|windows.FILE_ATTRIBUTE_DIRECTORY) == 0
}

func removeInspectedPreview(ctx context.Context, dir *os.Root, path string, entry *galleryObservation) string {
	info, err := dir.Lstat(entry.name)
	if err != nil || !info.Mode().IsRegular() || !os.SameFile(entry.info, info) {
		return "changed"
	}
	utf16, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return "protected"
	}
	// The directory handles above pin the validated chain. Do not permit
	// concurrent replacement, writes or reparse traversal at the leaf.
	handle, err := windows.CreateFile(utf16, windows.GENERIC_READ|windows.DELETE, windows.FILE_SHARE_READ,
		nil, windows.OPEN_EXISTING, windows.FILE_FLAG_OPEN_REPARSE_POINT, 0)
	if err != nil {
		return "protected"
	}
	file := os.NewFile(uintptr(handle), path)
	defer file.Close()
	if !privateGalleryFile(file) {
		return "protected"
	}
	if !sameInspectedPreview(file, entry) {
		return "changed"
	}
	if ctx.Err() != nil {
		return "canceled"
	}
	if time.Since(entry.issued) >= galleryObservationTTL {
		return "changed"
	}
	remove := byte(1)
	if windows.SetFileInformationByHandle(handle, windows.FileDispositionInfo, &remove, 1) != nil {
		return "protected"
	}
	return "removed"
}
