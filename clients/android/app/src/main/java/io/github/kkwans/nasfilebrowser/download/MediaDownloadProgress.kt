package io.github.kkwans.nasfilebrowser.download

import io.github.kkwans.nasfilebrowser.data.NasSession
import io.github.kkwans.nasfilebrowser.data.PlaybackHistory
import io.github.kkwans.nasfilebrowser.data.PlaybackSnapshot
import io.github.kkwans.nasfilebrowser.data.ProgressSync
import io.github.kkwans.nasfilebrowser.data.RemotePlayback
import org.json.JSONObject
import java.net.URLEncoder

internal object MediaDownloadProgress {
    private fun endpoint(record: DownloadRecord): String = buildString {
        append("/api/media-library/v1/libraries/").append(URLEncoder.encode(record.mediaLibraryId, "UTF-8"))
        append("/items/").append(URLEncoder.encode(record.mediaItemId, "UTF-8"))
        append("/download-progress?editionId=").append(URLEncoder.encode(record.mediaEditionId, "UTF-8"))
        append("&variantId=").append(URLEncoder.encode(record.mediaVariantId, "UTF-8"))
        append("&bindingId=").append(URLEncoder.encode(record.mediaBindingId, "UTF-8"))
    }

    suspend fun remote(api: NasSession, record: DownloadRecord): RemotePlayback {
        val row = api.request("GET", endpoint(record))
        val identity = row.getString("identity")
        val position = row.getLong("positionMs")
        val duration = row.getLong("durationMs")
        require(identity.isNotBlank() && position in 0..Long.MAX_VALUE && duration in 0..Long.MAX_VALUE)
        return RemotePlayback(identity, position, duration, row.optLong("updatedAt"), row.optBoolean("exists"))
    }

    suspend fun synchronize(
        api: NasSession,
        history: PlaybackHistory,
        record: DownloadRecord,
        snapshot: PlaybackSnapshot,
    ): PlaybackSnapshot {
        require(snapshot.accountKey == "${api.profile.id}/${api.profile.sourceRevision}/${api.identity.id}") { "播放来源账号不匹配" }
        val current = remote(api, record)
        if (current.identity != snapshot.identity) return history.mark(snapshot, ProgressSync.IDENTITY_CHANGED)
        if (!PlaybackHistory.shouldUpload(snapshot.updatedAt, current)) return history.mark(snapshot, ProgressSync.SYNCED)
        val result = api.request("PUT", endpoint(record), JSONObject()
            .put("identity", snapshot.identity)
            .put("positionMs", snapshot.positionMs)
            .put("durationMs", snapshot.durationMs))
        val identity = result.getString("identity")
        val position = result.getLong("positionMs")
        val duration = result.getLong("durationMs")
        require(identity.isNotBlank() && position >= 0 && duration >= 0)
        if (identity != snapshot.identity) return history.mark(snapshot, ProgressSync.IDENTITY_CHANGED)
        return history.mark(snapshot, ProgressSync.SYNCED)
    }
}
