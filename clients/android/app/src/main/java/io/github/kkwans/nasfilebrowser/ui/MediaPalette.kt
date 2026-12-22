package io.github.kkwans.nasfilebrowser.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.toBitmap
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.data.PreviewLease
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayPlayerColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PlayerArtworkPalette(val scheme: ColorScheme, val atmosphere: List<Color>)
internal data class MediaAccent(val tertiary: Color, val tertiaryContainer: Color, val atmosphere: List<Color>)
private val fallbackAtmosphere = listOf(Color(0xFF2B292D), Color(0xFF1F1D21), Color(0xFF332F35), Color(0xFF161518))
private val fallbackAccent = Color(0xFFD6C7B2)

/** Smooth temporal damping so rapid cuts and flashes never snap the ambient palette. */
internal fun blendMediaAccent(previous: MediaAccent?, next: MediaAccent, factor: Float = 0.45f): MediaAccent {
    if (previous == null) return next
    val t = factor.coerceIn(0f, 1f)
    fun mix(a: Color, b: Color) = androidx.compose.ui.graphics.lerp(a, b, t)
    val atmosphere = List(maxOf(previous.atmosphere.size, next.atmosphere.size)) { index ->
        mix(
            previous.atmosphere.getOrElse(index) { previous.atmosphere.last() },
            next.atmosphere.getOrElse(index) { next.atmosphere.last() },
        )
    }
    return MediaAccent(
        tertiary = mix(previous.tertiary, next.tertiary),
        tertiaryContainer = mix(previous.tertiaryContainer, next.tertiaryContainer),
        atmosphere = atmosphere,
    )
}

/** Palette owns quantization and scoring; the page only consumes its accent roles. */
private val mediaAccentCache = object : LruCache<String, MediaAccent>(96) {}

@Composable
internal fun rememberPlayerArtwork(
    model: ClientModel,
    file: ResourceRef,
    rendered: Boolean,
    generation: Long,
    active: Boolean,
    playing: Boolean,
    hdrActive: Boolean = false,
    reducedMotion: Boolean = false,
): PlayerArtworkPalette {
    val context = LocalContext.current
    val cacheKey = model.thumbnailKey(file)
    var accent by remember(cacheKey) { mutableStateOf(mediaAccentCache.get(cacheKey)) }

    // Fetch thumbnail palette independently so dark/black opening frames never stay uncolored
    // behind the live frame sampling loop, and HDR playback has a calm static fallback.
    LaunchedEffect(cacheKey, active) {
        if (!active || accent != null || model.isTemporaryContent(file) || file.downloadId.isNotEmpty()) return@LaunchedEffect
        try {
            val loaded = loadMediaAccent(model, file, context, cacheKey)
            if (loaded != null) {
                mediaAccentCache.put(cacheKey, loaded)
                accent = loaded
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The first rendered frame can still supply the palette.
        }
    }

    LaunchedEffect(cacheKey, rendered, generation, active, playing, hdrActive, reducedMotion) {
        if (!active || !rendered || hdrActive || reducedMotion) return@LaunchedEffect
        while (true) {
            try {
                val bitmap = model.player.sampleVideoColors(generation)
                if (bitmap != null) {
                    val sampled = withContext(Dispatchers.Default) { accentFrom(bitmap) }
                    if (sampled != null) accent = blendMediaAccent(accent, sampled)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                // A fullscreen transition may have released this surface.
            }
            if (!playing) break
            kotlinx.coroutines.delay(4500)
        }
    }

    val selected = accent ?: MediaAccent(
        fallbackAccent,
        Color(ColorUtils.blendARGB(FilewayPlayerColors.surfaceContainerHigh.toArgb(), fallbackAccent.toArgb(), .28f)),
        fallbackAtmosphere,
    )
    return remember(selected) {
        PlayerArtworkPalette(FilewayPlayerColors.copy(primary = selected.tertiary, tertiary = selected.tertiary,
            tertiaryContainer = selected.tertiaryContainer), selected.atmosphere)
    }
}

private suspend fun loadMediaAccent(model: ClientModel, file: ResourceRef, context: android.content.Context, cacheKey: String): MediaAccent? =
    withContext(Dispatchers.IO) {
        var lease: PreviewLease? = null
        try {
            val ownedLease = model.thumbnailPreview(file)
            lease = ownedLease
            val request = ImageRequest.Builder(context)
                .data(ownedLease.url)
                .diskCacheKey(cacheKey + "/contain")
                .memoryCacheKey(cacheKey + "/palette")
                .size(160, 160)
                .allowHardware(false)
                .build()
            val result = model.previewImageLoader.execute(request)
            val image = (result as? SuccessResult)?.image ?: return@withContext null
            val bitmap = image.toBitmap(image.width.coerceAtLeast(1), image.height.coerceAtLeast(1))
            withContext(Dispatchers.Default) { accentFrom(bitmap) }
        } finally {
            runCatching { lease?.release() }
        }
    }

private fun accentFrom(bitmap: Bitmap): MediaAccent? {
    val maxDim = maxOf(bitmap.width, bitmap.height)
    val scaled = if (maxDim > 80) {
        val ratio = 80f / maxDim
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        bitmap
    }
    return try {
        extractHueBucketAccent(scaled) ?: paletteFallbackAccent(scaled)
    } finally {
        if (scaled !== bitmap) scaled.recycle()
    }
}

private class HueBucket {
    var weightSum = 0f
    var sinSum = 0.0
    var cosSum = 0.0
    var satSum = 0f
    var count = 0
}

private fun extractHueBucketAccent(bitmap: Bitmap): MediaAccent? {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return null
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

    // Skip outer 8% edges to ignore letterbox/pillarbox black bars.
    val xStart = if (w >= 24) (w * 0.08f).toInt() else 0
    val xEnd = if (w >= 24) (w * 0.92f).toInt() else w
    val yStart = if (h >= 24) (h * 0.08f).toInt() else 0
    val yEnd = if (h >= 24) (h * 0.92f).toInt() else h

    val buckets = Array(24) { HueBucket() }
    val hsl = FloatArray(3)
    var validSamples = 0

    for (y in yStart until yEnd) {
        val rowOffset = y * w
        for (x in xStart until xEnd) {
            val rgb = pixels[rowOffset + x]
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            // Skip black bars, deep shadows, and blown-out highlights.
            if (maxC < 24 || minC > 238) continue
            ColorUtils.RGBToHSL(r, g, b, hsl)
            val hue = hsl[0]
            val sat = hsl[1]
            val light = hsl[2]
            if (light < 0.09f || light > 0.90f) continue
            validSamples++
            // Ignore near-gray / neutral pixels so they never drown out real color.
            if (sat < 0.15f) continue

            val bin = ((hue / 15f).toInt()).coerceIn(0, 23)
            val midtoneBias = (1f - kotlin.math.abs(light - 0.48f) * 0.75f).coerceIn(0.35f, 1f)
            val chromaWeight = sat * kotlin.math.sqrt(sat) * midtoneBias
            val rad = Math.toRadians(hue.toDouble())
            val bucket = buckets[bin]
            bucket.weightSum += chromaWeight
            bucket.sinSum += kotlin.math.sin(rad) * chromaWeight
            bucket.cosSum += kotlin.math.cos(rad) * chromaWeight
            bucket.satSum += sat * chromaWeight
            bucket.count++
        }
    }

    if (validSamples == 0) return null

    val ranked = buckets.filter { it.count > 0 && it.weightSum > 0f }
        .sortedByDescending { it.weightSum }
    if (ranked.isEmpty()) {
        // Truly monochrome / grayscale frame: return neutral charcoal instead of blue.
        return MediaAccent(
            fallbackAccent,
            Color(ColorUtils.blendARGB(FilewayPlayerColors.surfaceContainerHigh.toArgb(), fallbackAccent.toArgb(), .28f)),
            fallbackAtmosphere,
        )
    }

    data class Tone(val hue: Float, val sat: Float)
    fun HueBucket.toTone(): Tone {
        val avgHue = ((Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)) + 360.0) % 360.0).toFloat()
        val avgSat = (satSum / weightSum).coerceIn(0.15f, 0.95f)
        return Tone(avgHue, avgSat)
    }

    val distinct = mutableListOf<Tone>()
    for (bucket in ranked) {
        val tone = bucket.toTone()
        if (distinct.none { existing ->
                val diff = kotlin.math.abs(existing.hue - tone.hue)
                minOf(diff, 360f - diff) < 26f
            }) {
            distinct.add(tone)
            if (distinct.size == 3) break
        }
    }

    val primary = distinct.first()
    val secondary = distinct.getOrElse(1) { Tone((primary.hue + 24f) % 360f, (primary.sat * 0.85f).coerceAtLeast(0.24f)) }
    val tertiary = distinct.getOrElse(2) { Tone((primary.hue + 338f) % 360f, (primary.sat * 0.90f).coerceAtLeast(0.26f)) }

    val atmosphereTones = listOf(primary, secondary, tertiary, primary)
    val atmosphereLights = listOf(0.25f, 0.17f, 0.30f, 0.11f)
    val atmosphere = atmosphereTones.mapIndexed { index, tone ->
        val sat = if (index == 3) (tone.sat * 0.65f).coerceIn(0.14f, 0.38f) else tone.sat.coerceIn(0.26f, 0.62f)
        Color(ColorUtils.HSLToColor(floatArrayOf(tone.hue, sat, atmosphereLights[index])))
    }

    val accent = Color(ColorUtils.HSLToColor(floatArrayOf(primary.hue, primary.sat.coerceIn(0.34f, 0.72f), 0.70f)))
    val container = Color(ColorUtils.blendARGB(FilewayPlayerColors.surfaceContainerHigh.toArgb(), accent.toArgb(), .34f))
    return MediaAccent(accent, container, atmosphere)
}

private fun paletteFallbackAccent(bitmap: Bitmap): MediaAccent? {
    val palette = Palette.from(bitmap).clearFilters().maximumColorCount(16).generate()
    val swatches = listOfNotNull(
        palette.vibrantSwatch, palette.mutedSwatch, palette.dominantSwatch,
        palette.darkMutedSwatch, palette.lightMutedSwatch,
    ) + palette.swatches.sortedByDescending { it.population }
    val useful = swatches.filter { it.hsl[2] in .09f.. .90f && it.hsl[1] >= .14f }.distinctBy { it.rgb }
    if (useful.isEmpty()) return null
    val distinct = mutableListOf<Palette.Swatch>()
    useful.sortedByDescending { it.population * it.hsl[1] * it.hsl[1] }.forEach { candidate ->
        if (distinct.none { existing ->
                val hue = kotlin.math.abs(existing.hsl[0] - candidate.hsl[0])
                minOf(hue, 360f - hue) < 26f
            }) distinct.add(candidate)
    }
    val atmosphere = (0..2).map { index ->
        val hsl = distinct[index % distinct.size].hsl.copyOf()
        hsl[1] = hsl[1].coerceIn(.26f, .62f)
        hsl[2] = listOf(.25f, .17f, .30f)[index]
        Color(ColorUtils.HSLToColor(hsl))
    } + Color(0xFF161518)
    val primary = distinct.first().hsl.copyOf().also { it[1] = it[1].coerceIn(.34f, .72f); it[2] = .70f }
    val accent = Color(ColorUtils.HSLToColor(primary))
    val container = Color(ColorUtils.blendARGB(FilewayPlayerColors.surfaceContainerHigh.toArgb(), accent.toArgb(), .34f))
    return MediaAccent(accent, container, atmosphere)
}
