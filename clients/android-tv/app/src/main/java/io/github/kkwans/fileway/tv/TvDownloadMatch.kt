package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.MediaCatalogVariant
import io.github.kkwans.nasfilebrowser.download.DownloadRecord

internal fun findCompletedCatalogDownload(
    items: List<DownloadRecord>,
    accountKey: String,
    profileId: String,
    sourceRevision: Long,
    variant: MediaCatalogVariant,
    fileExists: (String) -> Boolean,
): DownloadRecord? = findCompletedCatalogDownload(
    items = items,
    accountKey = accountKey,
    profileId = profileId,
    sourceRevision = sourceRevision,
    libraryId = variant.ref.libraryId,
    itemId = variant.ref.itemId,
    editionId = variant.editionId,
    variantId = variant.variantId,
    bindingId = variant.bindingId,
    fileRevision = variant.fileRevision,
    identityEpoch = variant.identityEpoch,
    fileExists = fileExists,
)

internal fun findCompletedCatalogDownload(
    items: List<DownloadRecord>,
    accountKey: String,
    profileId: String,
    sourceRevision: Long,
    libraryId: String,
    itemId: String,
    editionId: String,
    variantId: String,
    bindingId: String,
    fileRevision: Long,
    identityEpoch: Long,
    fileExists: (String) -> Boolean,
): DownloadRecord? {
    val candidates = items.filter {
        it.mediaDownload &&
            it.complete &&
            it.accountKey == accountKey &&
            it.profileId == profileId &&
            it.sourceRevision == sourceRevision &&
            it.mediaLibraryId == libraryId &&
            it.localUri.isNotBlank() &&
            fileExists(it.localUri)
    }
    if (candidates.isEmpty()) return null
    val exact = candidates.firstOrNull {
        it.mediaEditionId == editionId &&
            it.mediaVariantId == variantId &&
            it.mediaBindingId == bindingId &&
            it.mediaFileRevision == fileRevision &&
            it.mediaIdentityEpoch == identityEpoch
    }
    if (exact != null) return exact
    return candidates
        .filter { it.mediaItemId == itemId }
        .maxByOrNull { it.updatedAt }
}

internal fun findCompletedFileDownload(
    items: List<DownloadRecord>,
    accountKey: String,
    profileId: String,
    sourceRevision: Long,
    file: ResourceRef,
    fileExists: (String) -> Boolean,
): DownloadRecord? {
    if (file.directory) return null
    return items.filter {
        it.complete &&
            it.accountKey == accountKey &&
            it.profileId == profileId &&
            it.sourceRevision == sourceRevision &&
            it.localUri.isNotBlank() &&
            fileExists(it.localUri)
    }.firstOrNull {
        (file.downloadId.isNotEmpty() && it.id == file.downloadId) ||
            (file.path.isNotEmpty() && it.path == file.path)
    }
}
