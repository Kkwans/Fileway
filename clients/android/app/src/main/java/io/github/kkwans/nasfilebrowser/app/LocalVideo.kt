package io.github.kkwans.nasfilebrowser.app

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns

/** Read only metadata and an access handle; the video itself stays in its provider. */
internal fun localVideoMetadata(resolver: ContentResolver, uri: Uri, key: String): ResourceRef {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
    val metadata = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) cursor.getString(nameIndex) else null
            val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else 0L
            name to size.coerceAtLeast(0)
        }
    } catch (denied: SecurityException) { throw denied }
    catch (_: Exception) { null }
    // A document provider may omit metadata; checking the descriptor verifies the
    // user-granted URI before starting playback without copying or scanning files.
    val descriptor = resolver.openAssetFileDescriptor(uri, "r") ?: error("文件不可用")
    descriptor.use { }
    val name = metadata?.first.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        .trim().take(512).ifBlank { "本机视频" }
    return ResourceRef(key, "", name, false, "video", metadata?.second ?: 0)
}
