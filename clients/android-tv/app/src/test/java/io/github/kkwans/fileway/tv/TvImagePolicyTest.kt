package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvImagePolicyTest {
    @Test fun memoryCacheRespectsLowRamAndHeapBounds() {
        val mib = 1024L * 1024L
        assertEquals(16L * mib, tvImageMemoryCacheBytes(lowRam = true, maxHeapBytes = 512L * mib))
        assertEquals(24L * mib, tvImageMemoryCacheBytes(lowRam = false, maxHeapBytes = 128L * mib))
        assertEquals(32L * mib, tvImageMemoryCacheBytes(lowRam = false, maxHeapBytes = 256L * mib))
        assertEquals(48L * mib, tvImageMemoryCacheBytes(lowRam = false, maxHeapBytes = 1024L * mib))
        assertEquals(24L * mib, tvImageMemoryCacheBytes(lowRam = false, maxHeapBytes = 0L))
    }

    @Test fun decodeParallelismCapsConcurrencyToProtectUiAndRenderThreads() {
        assertEquals(1, tvImageDecodeParallelism(lowRam = true, availableProcessors = 8))
        assertEquals(1, tvImageDecodeParallelism(lowRam = false, availableProcessors = 1))
        assertEquals(1, tvImageDecodeParallelism(lowRam = false, availableProcessors = 2))
        assertEquals(2, tvImageDecodeParallelism(lowRam = false, availableProcessors = 4))
        assertEquals(2, tvImageDecodeParallelism(lowRam = false, availableProcessors = 8))
    }

    @Test fun backdropTargetSizeCapsBySurfaceAndMotionMode() {
        assertEquals(960 to 540, tvBackdropTargetSize(1920, 1080, library = true, lite = true))
        assertEquals(1280 to 720, tvBackdropTargetSize(1920, 1080, library = true, lite = false))
        assertEquals(1280 to 720, tvBackdropTargetSize(1920, 1080, library = false, lite = true))
        assertEquals(1920 to 1080, tvBackdropTargetSize(3840, 2160, library = false, lite = false))
        assertEquals(1 to 1, tvBackdropTargetSize(0, -10, library = true, lite = false))
    }

    @Test fun libraryBackdropDwellAndRequestCacheLimitScaleForMotionAndRam() {
        assertEquals(220L, tvLibraryBackdropDwellMs(lite = false))
        assertEquals(320L, tvLibraryBackdropDwellMs(lite = true))
        assertEquals(128, tvCatalogRequestCacheLimit(lowRam = true))
        assertEquals(384, tvCatalogRequestCacheLimit(lowRam = false))
    }
}
