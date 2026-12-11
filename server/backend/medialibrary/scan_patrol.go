package medialibrary

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

const schemaV28 = `
CREATE TABLE IF NOT EXISTS scan_patrol_checkpoint (
    binding_id TEXT PRIMARY KEY REFERENCES library_source(binding_id) ON DELETE CASCADE,
    binding_revision INTEGER NOT NULL,
    authorization_revision INTEGER NOT NULL,
    rules_revision INTEGER NOT NULL,
    fingerprint BLOB NOT NULL CHECK(length(fingerprint)=32),
    job_id TEXT NOT NULL REFERENCES job(id) ON DELETE CASCADE,
    attempts INTEGER NOT NULL CHECK(attempts BETWEEN 1 AND 3)
) STRICT;
`

// EnqueuePatrolScan records a tree observation and its incremental job in the
// same transaction. An occupied binding leaves the observation unacknowledged;
// the next patrol can retry it even if the service restarts in the meantime.
func (c *ScanCoordinator) EnqueuePatrolScan(ctx context.Context, actor uint, binding SourceBindingRef, rulesRevision int64, fingerprint [32]byte) (bool, error) {
	return coordinatedCall(ctx, c, func(ctx context.Context, store *Store) (bool, error) {
		enqueued := false
		err := store.WithTx(ctx, func(tx *sql.Tx) error {
			current, err := validateSourceBinding(ctx, tx, actor, binding)
			if err != nil {
				return err
			}
			if current.Proof == nil || binding.ProofEpoch < 1 {
				return ErrRevisionConflict
			}
			var status string
			var updatedAt int64
			attempts := 0
			err = tx.QueryRowContext(ctx, `SELECT j.status, j.updated_at, p.attempts
FROM scan_patrol_checkpoint p JOIN job j ON j.id=p.job_id
WHERE p.binding_id=? AND p.binding_revision=? AND p.authorization_revision=? AND p.rules_revision=? AND p.fingerprint=?`,
				binding.BindingID, binding.BindingRevision, binding.AuthorizationRevision, rulesRevision, fingerprint[:]).Scan(&status, &updatedAt, &attempts)
			if err != nil && !errors.Is(err, sql.ErrNoRows) {
				return err
			}
			if err == nil && (status != "failed" || attempts >= 3 || time.Since(time.UnixMilli(updatedAt)) < 5*time.Minute) {
				return nil
			}
			operationID, err := randomID("auto-patrol-")
			if err != nil {
				return err
			}
			job, err := enqueueScanTx(ctx, tx, actor, binding, operationID, rulesRevision, ScanModeIncremental)
			if errors.Is(err, ErrScanActive) {
				return nil
			}
			if err != nil {
				return err
			}
			_, err = tx.ExecContext(ctx, `INSERT INTO scan_patrol_checkpoint
(binding_id,binding_revision,authorization_revision,rules_revision,fingerprint,job_id,attempts) VALUES(?,?,?,?,?,?,?)
ON CONFLICT(binding_id) DO UPDATE SET binding_revision=excluded.binding_revision,
authorization_revision=excluded.authorization_revision,rules_revision=excluded.rules_revision,
fingerprint=excluded.fingerprint,job_id=excluded.job_id,attempts=excluded.attempts`,
				binding.BindingID, binding.BindingRevision, binding.AuthorizationRevision, rulesRevision, fingerprint[:], job.ID, attempts+1)
			enqueued = err == nil
			return err
		})
		return err == nil && enqueued, err
	})
}
