package io.github.kkwans.nasfilebrowser.download

data class MediaDownloadRequest(
    val libraryId: String,
    val itemId: String,
    val editionId: String,
    val variantId: String,
    val bindingId: String,
    val fileRevision: Long,
    val identityEpoch: Long,
    val workId: String,
    val workTitle: String,
    val posterEndpoint: String? = null,
    val seasonId: String? = null,
    val seasonNumber: Long? = null,
    val episodeNumber: Long? = null,
)
