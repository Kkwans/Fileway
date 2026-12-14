package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.ui.graphics.Color
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.FileCategory
import io.github.kkwans.nasfilebrowser.app.MediaKind
import io.github.kkwans.nasfilebrowser.app.mediaKind
import java.util.Locale

private enum class ArtworkCategory(val icon: Int, val tint: Color) {
    FOLDER(R.drawable.ic_folder, Color(0xFF2563EB)),
    IMAGE(R.drawable.ic_image, Color(0xFF10B981)),
    VIDEO(R.drawable.ic_file_video_clean, Color(0xFF6366F1)),
    AUDIO(R.drawable.ic_audio, Color(0xFF8B5CF6)),
    SUBTITLE(R.drawable.ic_file_subtitle, Color(0xFF0EA5E9)),
    ARCHIVE(R.drawable.ic_file_archive, Color(0xFFD97706)),
    PDF(R.drawable.ic_file_pdf, Color(0xFFEF4444)),
    MARKDOWN(R.drawable.ic_file_markdown, Color(0xFF475569)),
    DOC(R.drawable.ic_file_doc, Color(0xFF2563EB)),
    SHEET(R.drawable.ic_file_sheet, Color(0xFF16A34A)),
    SLIDE(R.drawable.ic_file_slide, Color(0xFFEA580C)),
    CODE(R.drawable.ic_file_code, Color(0xFF0D9488)),
    APK(R.drawable.ic_file_apk, Color(0xFF65A30D)),
    TEXT(R.drawable.ic_text, Color(0xFF64748B)),
    OTHER(R.drawable.ic_file, Color(0xFF64748B)),
}

private val subtitleExtensions = setOf("sup", "srt", "ass", "ssa", "vtt", "sub", "idx", "lrc")
private val archiveExtensions = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "zst", "zstd", "tgz", "tbz", "tbz2", "txz", "tzst", "cab")
private val docExtensions = setOf("doc", "docx", "rtf", "odt", "pages")
private val sheetExtensions = setOf("xls", "xlsx", "csv", "tsv", "numbers", "ods")
private val slideExtensions = setOf("ppt", "pptx", "key", "odp")
private val apkExtensions = setOf("apk", "aab", "exe", "msi", "dmg", "deb", "rpm", "ipa", "appimage")
private val extraVideoExtensions = setOf("rmvb", "rm", "flv", "f4v", "vob", "mpg", "mpeg", "3gp", "ogv", "mts", "m2ts")
private val textExtensions = setOf("txt", "log", "nfo")

private fun classifyArtwork(name: String, directory: Boolean, type: String): ArtworkCategory {
    if (directory) return ArtworkCategory.FOLDER
    when (mediaKind(name, false, type)) {
        MediaKind.IMAGE -> return ArtworkCategory.IMAGE
        MediaKind.VIDEO -> return ArtworkCategory.VIDEO
        MediaKind.AUDIO -> return ArtworkCategory.AUDIO
        null -> Unit
    }
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        ext in extraVideoExtensions -> ArtworkCategory.VIDEO
        ext in subtitleExtensions -> ArtworkCategory.SUBTITLE
        ext in archiveExtensions || FileCategory.ARCHIVE.matches(name, false) -> ArtworkCategory.ARCHIVE
        ext == "pdf" || FileCategory.PDF.matches(name, false) -> ArtworkCategory.PDF
        ext in setOf("md", "markdown", "mdown", "mkd") || FileCategory.MARKDOWN.matches(name, false) -> ArtworkCategory.MARKDOWN
        ext in docExtensions -> ArtworkCategory.DOC
        ext in sheetExtensions -> ArtworkCategory.SHEET
        ext in slideExtensions -> ArtworkCategory.SLIDE
        ext in apkExtensions -> ArtworkCategory.APK
        FileCategory.CODE.matches(name, false) || FileCategory.CONFIG.matches(name, false) -> ArtworkCategory.CODE
        ext in textExtensions || type == "text" -> ArtworkCategory.TEXT
        else -> ArtworkCategory.OTHER
    }
}

/** Display fields suffice; callers must never fabricate resource identities to choose an icon. */
internal fun fileArtworkIcon(name: String, directory: Boolean, type: String = ""): Int =
    classifyArtwork(name, directory, type).icon

/** Restrained, high-distinction category tint for file icons across lists, grids, and task trays. */
internal fun fileArtworkTint(name: String, directory: Boolean, type: String = ""): Color =
    classifyArtwork(name, directory, type).tint
