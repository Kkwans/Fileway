package io.github.kkwans.fileway.tv

internal fun tvImageMemoryCacheBytes(lowRam: Boolean, maxHeapBytes: Long): Long {
    if (lowRam) return 16L * 1024L * 1024L
    return (maxHeapBytes / 8L).coerceIn(24L * 1024L * 1024L, 48L * 1024L * 1024L)
}

internal fun tvImageDecodeParallelism(lowRam: Boolean, availableProcessors: Int): Int =
    if (lowRam || availableProcessors <= 2) 1 else 2

internal fun tvBackdropTargetSize(widthPx: Int, heightPx: Int, library: Boolean, lite: Boolean): Pair<Int, Int> {
    val maxWidth = when {
        library && lite -> 960
        library -> 1280
        lite -> 1280
        else -> 1920
    }
    val maxHeight = when {
        library && lite -> 540
        library -> 720
        lite -> 720
        else -> 1080
    }
    return widthPx.coerceIn(1, maxWidth) to heightPx.coerceIn(1, maxHeight)
}

internal fun tvLibraryBackdropDwellMs(lite: Boolean): Long = if (lite) 320L else 220L

internal fun tvCatalogRequestCacheLimit(lowRam: Boolean): Int = if (lowRam) 128 else 384
