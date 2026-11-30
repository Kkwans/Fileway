package io.github.kkwans.nasfilebrowser.download

import io.github.kkwans.nasfilebrowser.data.PlaybackHistory
import io.github.kkwans.nasfilebrowser.data.PlaybackSnapshot
import io.github.kkwans.nasfilebrowser.data.ProgressSync
import io.github.kkwans.nasfilebrowser.data.RemotePlayback
import java.time.Instant
import java.time.format.DateTimeParseException

internal object DownloadPlaybackProgress {
    fun sourceIdentity(record: DownloadRecord): String =
        sourceIdentity(record.expectedSize, record.modified, record.progressIdentity)

    fun sourceIdentity(size: Long, modified: String, fallback: String = ""): String {
        if (size < 0 || modified.isBlank()) return fallback
        return try {
            val instant = Instant.parse(modified)
            val nanos = Math.addExact(Math.multiplyExact(instant.epochSecond, 1_000_000_000L), instant.nano.toLong())
            "v1:$size:$nanos"
        } catch (_: DateTimeParseException) {
            fallback
        } catch (_: ArithmeticException) {
            fallback
        }
    }

    fun snapshot(record: DownloadRecord, identity: String): PlaybackSnapshot? {
        if (identity.isBlank() || record.positionMs <= 0) return null
        if (record.progressIdentity.isNotBlank() && record.progressIdentity != identity) return null
        return PlaybackSnapshot(
            record.accountKey,
            record.mediaProgressKey.ifBlank { record.wirePath.ifEmpty { record.path } },
            identity,
            record.path,
            record.wirePath,
            record.name,
            record.positionMs,
            record.durationMs,
            record.progressUpdatedAt,
            ProgressSync.PENDING
        )
    }

    fun resume(
        local: PlaybackSnapshot?,
        remote: RemotePlayback?,
        legacyPosition: Long,
        legacyUpdatedAt: Long,
        sourceIdentity: String = local?.identity.orEmpty()
    ): Long {
        if (remote != null && sourceIdentity.isNotBlank() && sourceIdentity != remote.identity) {
            return local?.positionMs ?: legacyPosition.coerceAtLeast(0)
        }
        if (local != null) {
            return if (remote != null) PlaybackHistory.resume(local, remote) else local.positionMs
        }
        if (remote != null) {
            if (legacyPosition > 0 && legacyUpdatedAt > remote.updatedAt) return legacyPosition
            return if (remote.exists) remote.positionMs else 0
        }
        return legacyPosition.coerceAtLeast(0)
    }
}
