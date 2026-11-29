package medialibrary

import (
	"context"
	"database/sql"
	"fmt"
	"path"
	"strings"
	"unicode"
)

type ScanFileResult struct {
	SourceFileID string `json:"sourceFileId"`
	Title        string `json:"title"`
	Outcome      string `json:"outcome"`
}

type ScanFileResultPage struct {
	Items      []ScanFileResult `json:"items"`
	NextCursor string           `json:"nextCursor,omitempty"`
	Counts     map[string]int64 `json:"counts"`
}

func migrateScanFileResults(ctx context.Context, tx *sql.Tx) error {
	_, err := tx.ExecContext(ctx, `CREATE TABLE IF NOT EXISTS scan_file_result (
    job_id TEXT NOT NULL REFERENCES job(id),
    library_id TEXT NOT NULL REFERENCES library(id),
    generation INTEGER NOT NULL CHECK(generation>0),
    source_file_id TEXT NOT NULL REFERENCES source_file(id),
    outcome TEXT NOT NULL CHECK(outcome IN ('added','changed','unchanged')),
    PRIMARY KEY(job_id,generation,source_file_id)
) STRICT;
CREATE INDEX IF NOT EXISTS scan_file_result_page ON scan_file_result(job_id,generation,outcome,source_file_id);`)
	return err
}

func recordScanFileResultTx(ctx context.Context, tx *sql.Tx, jobID, libraryID string, generation int64, sourceFileID, outcome string) error {
	_, err := tx.ExecContext(ctx, `INSERT INTO scan_file_result(job_id,library_id,generation,source_file_id,outcome) VALUES (?,?,?,?,?)
ON CONFLICT(job_id,generation,source_file_id) DO UPDATE SET outcome=CASE
WHEN excluded.outcome='added' THEN 'added'
WHEN scan_file_result.outcome='unchanged' THEN excluded.outcome
ELSE scan_file_result.outcome END`, jobID, libraryID, generation, sourceFileID, outcome)
	return err
}

func (store *Store) ListScanFileResults(ctx context.Context, actor uint, jobID string, generation int64, outcome, after string, limit int) (*ScanFileResultPage, error) {
	if generation < 1 || limit < 1 || limit > 100 || len(after) > 200 {
		return nil, ErrInvalid
	}
	switch outcome {
	case "all", "added", "changed", "unchanged":
	default:
		return nil, ErrInvalid
	}
	if _, err := getScan(ctx, store.db, actor, jobID); err != nil {
		return nil, err
	}
	counts := map[string]int64{"added": 0, "changed": 0, "unchanged": 0}
	countRows, err := store.db.QueryContext(ctx, `SELECT outcome,count(*) FROM scan_file_result WHERE job_id=? AND generation=? GROUP BY outcome`, jobID, generation)
	if err != nil {
		return nil, err
	}
	for countRows.Next() {
		var outcome string
		var count int64
		if err := countRows.Scan(&outcome, &count); err != nil {
			_ = countRows.Close()
			return nil, err
		}
		counts[outcome] = count
	}
	if err := countRows.Err(); err != nil {
		_ = countRows.Close()
		return nil, err
	}
	if err := countRows.Close(); err != nil {
		return nil, err
	}
	rows, err := store.db.QueryContext(ctx, `SELECT r.source_file_id,r.outcome,sf.locator,
COALESCE((SELECT i.title FROM file_item_mapping m JOIN library_item i ON i.library_id=m.library_id AND i.id=m.item_id
WHERE m.library_id=r.library_id AND m.source_file_id=r.source_file_id AND m.active=1 ORDER BY m.id LIMIT 1),'')
FROM scan_file_result r JOIN source_file sf ON sf.id=r.source_file_id
WHERE r.job_id=? AND r.generation=? AND (?='all' OR r.outcome=?) AND r.source_file_id>?
ORDER BY r.source_file_id LIMIT ?`, jobID, generation, outcome, outcome, after, limit+1)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	page := &ScanFileResultPage{Items: make([]ScanFileResult, 0, limit), Counts: counts}
	for rows.Next() {
		var result ScanFileResult
		var locator []byte
		if err := rows.Scan(&result.SourceFileID, &result.Outcome, &locator, &result.Title); err != nil {
			return nil, err
		}
		if len(page.Items) == limit {
			page.NextCursor = page.Items[len(page.Items)-1].SourceFileID
			break
		}
		if result.Title == "" {
			result.Title = scanResultFilename(locator)
		}
		page.Items = append(page.Items, result)
	}
	return page, rows.Err()
}

func scanResultFilename(locator []byte) string {
	name := path.Base(strings.ReplaceAll(string(locator), `\`, "/"))
	name = strings.Map(func(r rune) rune {
		if unicode.IsControl(r) {
			return -1
		}
		return r
	}, name)
	if name == "" || name == "." || name == "/" {
		return "未命名媒体文件"
	}
	return fmt.Sprintf("%.200s", name)
}
