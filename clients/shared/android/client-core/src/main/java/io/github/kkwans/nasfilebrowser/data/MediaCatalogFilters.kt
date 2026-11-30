package io.github.kkwans.nasfilebrowser.data

data class MediaCatalogFilterOption(val value: String, val label: String)

data class MediaCatalogFacetFilter(
    val genre: String? = null,
    val country: String? = null,
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
) {
    val active: Boolean get() = genre != null || country != null || yearFrom != null || yearTo != null

    fun apply(query: MediaCatalogQuery): MediaCatalogQuery = query.copy(
        genre = genre,
        country = country,
        yearFrom = yearFrom,
        yearTo = yearTo,
    )
}

object MediaCatalogFilterPresets {
    val genres = listOf(
        "剧情", "喜剧", "爱情", "动作", "科幻", "悬疑", "惊悚", "动画",
        "纪录片", "犯罪", "奇幻", "冒险",
    ).map { MediaCatalogFilterOption(it, it) }

    val countries = listOf(
        MediaCatalogFilterOption("CN", "中国大陆"),
        MediaCatalogFilterOption("HK", "中国香港"),
        MediaCatalogFilterOption("TW", "中国台湾"),
        MediaCatalogFilterOption("US", "美国"),
        MediaCatalogFilterOption("GB", "英国"),
        MediaCatalogFilterOption("JP", "日本"),
        MediaCatalogFilterOption("KR", "韩国"),
        MediaCatalogFilterOption("FR", "法国"),
        MediaCatalogFilterOption("DE", "德国"),
        MediaCatalogFilterOption("IN", "印度"),
    )
}
