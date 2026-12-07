package files

import (
	"context"
	"crypto/md5"
	"crypto/sha1"
	"crypto/sha256"
	"crypto/sha512"
	"encoding/hex"
	"encoding/json"
	"errors"
	"hash"
	"image"
	"io"
	"io/fs"
	"log"
	"mime"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/spf13/afero"
	"golang.org/x/text/encoding/simplifiedchinese"

	fberrors "github.com/Kkwans/nas-file-browser/backend/errors"
	"github.com/Kkwans/nas-file-browser/backend/risk"
	"github.com/Kkwans/nas-file-browser/backend/rules"
)

var (
	reSubDirs = regexp.MustCompile("(?i)^sub(s|titles)$")
	reSubExts = regexp.MustCompile("(?i)(.vtt|.srt|.ass|.ssa)$")
)

// FileInfo describes a file.
type FileInfo struct {
	*Listing
	Fs        afero.Fs  `json:"-"`
	Path      string    `json:"path"`
	Name      string    `json:"name"`
	Size      int64     `json:"size"`
	Extension string    `json:"extension"`
	ModTime   time.Time `json:"modified"`
	// Created is the filesystem birth time when the underlying OS exposes a
	// reliable value. It remains nil for filesystems/platforms without btime;
	// callers must hide the field instead of presenting ctime as creation time.
	Created    *time.Time        `json:"created,omitempty"`
	Mode       os.FileMode       `json:"mode"`
	IsDir      bool              `json:"isDir"`
	IsSymlink  bool              `json:"isSymlink"`
	Type       string            `json:"type"`
	RiskLevel  risk.Level        `json:"riskLevel"`
	Subtitles  []string          `json:"subtitles,omitempty"`
	Content    string            `json:"content,omitempty"`
	Checksums  map[string]string `json:"checksums,omitempty"`
	Token      string            `json:"token,omitempty"`
	currentDir []os.FileInfo     `json:"-"`
	Resolution *ImageResolution  `json:"resolution,omitempty"`
}

// MarshalJSON keeps the filesystem path byte-for-byte intact internally while
// exposing a display-safe name and a percent-encoded path to the browser.
// Linux permits filenames that are not valid UTF-8 (for example legacy GBK
// names). encoding/json otherwise replaces those bytes with U+FFFD, which
// makes the item impossible to address again from the UI.
func (i *FileInfo) MarshalJSON() ([]byte, error) {
	type fileInfoAlias FileInfo
	return json.Marshal(&struct {
		*fileInfoAlias
		Path          string `json:"path"`
		Name          string `json:"name"`
		WirePath      string `json:"wirePath"`
		SourceVersion string `json:"sourceVersion,omitempty"`
	}{
		fileInfoAlias: (*fileInfoAlias)(i),
		Path:          displayPath(i.Path),
		Name:          displayName(i.Name),
		WirePath:      encodeWirePath(i.Path),
		SourceVersion: i.SourceVersion(),
	})
}

// SourceVersion is an opaque observation of the current file identity. It is
// deliberately derived from size and modification time only; it is not a
// content hash and must never be presented as one. Clients use it as a
// conditional-read fence when the server advertises that capability.
func (i *FileInfo) SourceVersion() string {
	if i == nil || i.IsDir {
		return ""
	}
	payload := "fileway-source-v1:" + strconv.FormatInt(i.Size, 10) + ":" + strconv.FormatInt(i.ModTime.UTC().UnixNano(), 10)
	digest := sha256.Sum256([]byte(payload))
	return "v1-" + hex.EncodeToString(digest[:16])
}

func displayName(value string) string {
	if utf8.ValidString(value) {
		return value
	}

	decoded, err := simplifiedchinese.GB18030.NewDecoder().Bytes([]byte(value))
	if err == nil {
		return string(decoded)
	}
	return strings.ToValidUTF8(string(decoded), "�")
}

func displayPath(value string) string {
	parts := strings.Split(value, "/")
	for index, part := range parts {
		parts[index] = displayName(part)
	}
	return strings.Join(parts, "/")
}

// encodeWirePath preserves path separators and escapes the original bytes of
// every filename segment. The browser can send this URL back to the API even
// when the underlying filename is not valid UTF-8.
func encodeWirePath(value string) string {
	const hexDigits = "0123456789ABCDEF"
	var builder strings.Builder
	for index := 0; index < len(value); index++ {
		byteValue := value[index]
		if byteValue == '/' ||
			(byteValue >= 'a' && byteValue <= 'z') ||
			(byteValue >= 'A' && byteValue <= 'Z') ||
			(byteValue >= '0' && byteValue <= '9') ||
			byteValue == '-' || byteValue == '.' || byteValue == '_' || byteValue == '~' {
			builder.WriteByte(byteValue)
			continue
		}
		builder.WriteByte('%')
		builder.WriteByte(hexDigits[byteValue>>4])
		builder.WriteByte(hexDigits[byteValue&0x0f])
	}
	return builder.String()
}

// FileOptions are the options when getting a file info.
type FileOptions struct {
	Fs            afero.Fs
	Path          string
	Modify        bool
	Expand        bool
	SkipSubtitles bool
	ReadHeader    bool
	CalcImgRes    bool
	Token         string
	Checker       rules.Checker
	Content       bool
}

type ImageResolution struct {
	Width  int `json:"width"`
	Height int `json:"height"`
}

// NewFileInfo creates a File object from a path and a given user. This File
// object will be automatically filled depending on if it is a directory
// or a file. If it's a video file, it will also detect any subtitles.
func NewFileInfo(opts *FileOptions) (*FileInfo, error) {
	if !opts.Checker.Check(opts.Path) {
		return nil, os.ErrPermission
	}

	file, err := stat(opts)
	if err != nil {
		return nil, err
	}

	// Do not expose the name of root directory.
	if file.Path == "/" {
		file.Name = ""
	}

	if opts.Expand {
		if file.IsDir {
			if err := file.readListing(opts.Checker, opts.ReadHeader, opts.CalcImgRes); err != nil {
				return nil, err
			}
			return file, nil
		}

		err = file.detectType(opts.Modify, opts.Content, true, opts.CalcImgRes, opts.SkipSubtitles)
		if err != nil {
			return nil, err
		}
	}

	return file, err
}

func stat(opts *FileOptions) (*FileInfo, error) {
	var file *FileInfo

	if lstaterFs, ok := opts.Fs.(afero.Lstater); ok {
		info, _, err := lstaterFs.LstatIfPossible(opts.Path)
		if err != nil {
			return nil, err
		}
		file = &FileInfo{
			Fs:        opts.Fs,
			Path:      opts.Path,
			Name:      info.Name(),
			ModTime:   info.ModTime(),
			Mode:      info.Mode(),
			IsDir:     info.IsDir(),
			IsSymlink: IsSymlink(info.Mode()),
			Size:      info.Size(),
			Extension: filepath.Ext(info.Name()),
			RiskLevel: risk.Classify(opts.Path),
			Token:     opts.Token,
		}
		setCreatedTime(file)
	}

	// regular file
	if file != nil && !file.IsSymlink {
		return file, nil
	}

	// fs doesn't support afero.Lstater interface or the file is a symlink
	info, err := opts.Fs.Stat(opts.Path)
	if err != nil {
		// can't follow symlink
		if file != nil && file.IsSymlink {
			return file, nil
		}
		return nil, err
	}

	// set correct file size in case of symlink
	if file != nil && file.IsSymlink {
		file.Size = info.Size()
		file.IsDir = info.IsDir()
		return file, nil
	}

	file = &FileInfo{
		Fs:        opts.Fs,
		Path:      opts.Path,
		Name:      info.Name(),
		ModTime:   info.ModTime(),
		Mode:      info.Mode(),
		IsDir:     info.IsDir(),
		Size:      info.Size(),
		Extension: filepath.Ext(info.Name()),
		RiskLevel: risk.Classify(opts.Path),
		Token:     opts.Token,
	}
	setCreatedTime(file)

	return file, nil
}

// Checksum checksums a given File for a given User, using a specific
// algorithm. The checksums data is saved on File object.
func (i *FileInfo) Checksum(algo string) (err error) {
	return i.ChecksumContext(context.Background(), algo)
}

// ChecksumContext computes only an explicitly requested digest and never
// publishes a result for an interrupted read or a changed source.
func (i *FileInfo) ChecksumContext(ctx context.Context, algo string) (err error) {
	if err := ctx.Err(); err != nil {
		return err
	}
	if i.IsDir {
		return fberrors.ErrIsDirectory
	}

	if i.Checksums == nil {
		i.Checksums = map[string]string{}
	}

	reader, err := OpenPublicResource(i.Fs, i.Path)
	if err != nil {
		return err
	}
	defer func() {
		if closeErr := reader.Close(); err == nil {
			err = closeErr
		}
	}()
	before, err := reader.Stat()
	if err != nil {
		return err
	}
	if before.Size() != i.Size || !before.ModTime().Equal(i.ModTime) {
		return ErrChecksumSourceChanged
	}
	beforeSize, beforeModified := before.Size(), before.ModTime()

	var h hash.Hash

	switch algo {
	case "md5":
		h = md5.New()
	case "sha1":
		h = sha1.New()
	case "sha256":
		h = sha256.New()
	case "sha512":
		h = sha512.New()
	default:
		return fberrors.ErrInvalidOption
	}

	count, err := io.Copy(h, checksumReader{ctx: ctx, reader: reader})
	if err != nil {
		return err
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	after, err := reader.Stat()
	if err != nil {
		return err
	}
	current, err := i.Fs.Stat(i.Path)
	if err != nil {
		return ErrChecksumSourceChanged
	}
	if count != beforeSize || after.Size() != beforeSize || !after.ModTime().Equal(beforeModified) ||
		current.Size() != beforeSize || !current.ModTime().Equal(beforeModified) ||
		(before.Sys() != nil && current.Sys() != nil && !os.SameFile(before, current)) {
		return ErrChecksumSourceChanged
	}

	i.Checksums[algo] = hex.EncodeToString(h.Sum(nil))
	return nil
}

func (i *FileInfo) RealPath() string {
	if realPathFs, ok := i.Fs.(interface {
		RealPath(name string) (fPath string, err error)
	}); ok {
		realPath, err := realPathFs.RealPath(i.Path)
		if err == nil {
			return realPath
		}
	}

	return i.Path
}

func (i *FileInfo) detectType(modify, saveContent, readHeader bool, calcImgRes bool, skipSubtitles bool) error {
	if IsNamedPipe(i.Mode) {
		i.Type = "blob"
		return nil
	}
	// failing to detect the type should not return error.
	// imagine the situation where a file in a dir with thousands
	// of files couldn't be opened: we'd have immediately
	// a 500 even though it doesn't matter. So we just log it.

	mimetype := mime.TypeByExtension(i.Extension)

	var buffer []byte
	if readHeader {
		buffer = i.readFirstBytes()

		if mimetype == "" {
			mimetype = http.DetectContentType(buffer)
		}
	}

	switch {
	case strings.HasPrefix(mimetype, "video"):
		i.Type = "video"
		if !skipSubtitles {
			i.detectSubtitles()
		}
		return nil
	case strings.HasPrefix(mimetype, "audio"):
		i.Type = "audio"
		return nil
	case strings.HasPrefix(mimetype, "image"):
		i.Type = "image"
		if calcImgRes {
			resolution, err := calculateImageResolution(i.Fs, i.Path)
			if err != nil {
				log.Printf("Error calculating image resolution: %v", err)
			} else {
				i.Resolution = resolution
			}
		}
		return nil
	case strings.HasSuffix(mimetype, "pdf"):
		i.Type = "pdf"
		return nil
	case (strings.HasPrefix(mimetype, "text") || !isBinary(buffer)) && i.Size <= 10*1024*1024: // 10 MB
		i.Type = "text"

		if !modify {
			i.Type = "textImmutable"
		}

		if saveContent {
			reader, err := OpenPublicResource(i.Fs, i.Path)
			if err != nil {
				return err
			}
			defer func() { _ = reader.Close() }()
			content, err := io.ReadAll(reader)
			if err != nil {
				return err
			}

			i.Content = string(content)
		}
		return nil
	default:
		i.Type = "blob"
	}

	return nil
}

func calculateImageResolution(fSys afero.Fs, filePath string) (*ImageResolution, error) {
	file, err := OpenPublicResource(fSys, filePath)
	if err != nil {
		return nil, err
	}
	defer func() {
		if cErr := file.Close(); cErr != nil {
			log.Printf("Failed to close file: %v", cErr)
		}
	}()

	config, _, err := image.DecodeConfig(file)
	if err != nil {
		return nil, err
	}

	return &ImageResolution{
		Width:  config.Width,
		Height: config.Height,
	}, nil
}

func (i *FileInfo) readFirstBytes() []byte {
	reader, err := OpenPublicResource(i.Fs, i.Path)
	if err != nil {
		log.Print(err)
		i.Type = "blob"
		return nil
	}
	defer func() { _ = reader.Close() }()

	buffer := make([]byte, 512)
	n, err := reader.Read(buffer)
	if err != nil && !errors.Is(err, io.EOF) {
		log.Print(err)
		i.Type = "blob"
		return nil
	}

	return buffer[:n]
}

func (i *FileInfo) detectSubtitles() {
	if i.Type != "video" {
		return
	}

	i.Subtitles = []string{}
	ext := filepath.Ext(i.Path)

	// detect multiple languages. Base*.vtt
	parentDir := strings.TrimRight(i.Path, i.Name)
	var dir []os.FileInfo
	if len(i.currentDir) > 0 {
		dir = i.currentDir
	} else {
		var err error
		dir, err = afero.ReadDir(i.Fs, parentDir)
		if err != nil {
			return
		}
	}

	base := strings.TrimSuffix(i.Name, ext)
	for _, f := range dir {
		// load all supported subtitles from subs directories
		// should cover all instances of subtitle distributions
		// like tv-shows with multiple episodes in single dir
		if f.IsDir() && reSubDirs.MatchString(f.Name()) {
			subsDir := path.Join(parentDir, f.Name())
			i.loadSubtitles(subsDir, base, true)
		} else if isSubtitleMatch(f, base) {
			i.addSubtitle(path.Join(parentDir, f.Name()))
		}
	}
}

func (i *FileInfo) loadSubtitles(subsPath, baseName string, recursive bool) {
	dir, err := afero.ReadDir(i.Fs, subsPath)
	if err == nil {
		for _, f := range dir {
			if isSubtitleMatch(f, "") {
				i.addSubtitle(path.Join(subsPath, f.Name()))
			} else if f.IsDir() && recursive && strings.HasPrefix(f.Name(), baseName) {
				subsDir := path.Join(subsPath, f.Name())
				i.loadSubtitles(subsDir, baseName, false)
			}
		}
	}
}

func IsSupportedSubtitle(fileName string) bool {
	return reSubExts.MatchString(fileName)
}

func isSubtitleMatch(f fs.FileInfo, baseName string) bool {
	return !f.IsDir() && strings.HasPrefix(f.Name(), baseName) &&
		IsSupportedSubtitle(f.Name())
}

func (i *FileInfo) addSubtitle(fPath string) {
	i.Subtitles = append(i.Subtitles, fPath)
}

func (i *FileInfo) readListing(checker rules.Checker, readHeader bool, calcImgRes bool) error {
	afs := &afero.Afero{Fs: i.Fs}
	dir, err := afs.ReadDir(i.Path)
	if err != nil {
		return err
	}

	listing := &Listing{
		Items:    make([]*FileInfo, 0, len(dir)),
		NumDirs:  0,
		NumFiles: 0,
	}

	for _, f := range dir {
		name := f.Name()
		fPath := path.Join(i.Path, name)

		if !checker.Check(fPath) {
			continue
		}

		isSymlink, isInvalidLink := false, false
		if IsSymlink(f.Mode()) {
			isSymlink = true
			info, err := i.Fs.Stat(fPath)
			if err == nil {
				f = info
			} else {
				isInvalidLink = true
			}
		}

		ext := filepath.Ext(name)
		file := &FileInfo{
			Fs:         i.Fs,
			Name:       name,
			Size:       f.Size(),
			ModTime:    f.ModTime(),
			Mode:       f.Mode(),
			IsDir:      f.IsDir(),
			IsSymlink:  isSymlink,
			Extension:  ext,
			Path:       fPath,
			RiskLevel:  risk.Classify(fPath),
			currentDir: dir,
		}

		if file.IsDir {
			if file.RiskLevel != risk.High {
				file.ModTime = latestSubtreeModTime(i.Fs, fPath, file.ModTime, 2, 64)
			}
			listing.NumDirs++
		} else {
			listing.NumFiles++

			if isInvalidLink {
				file.Type = "invalid_link"
			} else {
				// Use extension-only type detection for directory listing.
				// Header-based detection is deferred to individual file preview.
				// This avoids opening every file just to list the directory.
				file.DetectTypeFromExt()
			}
		}

		listing.Items = append(listing.Items, file)
	}

	i.Listing = listing
	return nil
}

// latestSubtreeModTime computes the most recent modification time within a directory
// up to maxDepth levels and maxEntries total entries so folder sorting by modified time
// naturally reflects recently updated nested files without unbounded NAS I/O.
func latestSubtreeModTime(fs afero.Fs, dirPath string, base time.Time, maxDepth int, maxEntries int) time.Time {
	latest := base
	if maxDepth <= 0 || maxEntries <= 0 {
		return latest
	}
	budget := maxEntries
	var walk func(p string, depth int)
	walk = func(p string, depth int) {
		if depth <= 0 || budget <= 0 {
			return
		}
		f, err := fs.Open(p)
		if err != nil {
			return
		}
		entries, err := f.Readdir(budget)
		_ = f.Close()
		if err != nil && len(entries) == 0 {
			return
		}
		for _, entry := range entries {
			if budget <= 0 {
				return
			}
			budget--
			name := entry.Name()
			if strings.HasPrefix(name, ".") || strings.HasPrefix(name, "#") || name == "@eaDir" {
				continue
			}
			if mt := entry.ModTime(); mt.After(latest) {
				latest = mt
			}
			if entry.IsDir() && depth > 1 {
				walk(path.Join(p, name), depth-1)
			}
		}
	}
	walk(dirPath, maxDepth)
	return latest
}

// detectTypeFromExt determines file type using only the extension.
// Much faster than detectType which reads file headers.
// Used for directory listings where only basic type info is needed.
func (i *FileInfo) DetectTypeFromExt() {
	mimetype := mime.TypeByExtension(i.Extension)
	switch {
	case strings.HasPrefix(mimetype, "video"):
		i.Type = "video"
	case strings.HasPrefix(mimetype, "audio"):
		i.Type = "audio"
	case strings.HasPrefix(mimetype, "image"):
		i.Type = "image"
	case strings.HasSuffix(mimetype, "pdf"):
		i.Type = "pdf"
	case strings.HasPrefix(mimetype, "text"):
		i.Type = "text"
	default:
		i.Type = "blob"
	}
}
