package io.github.kkwans.nasfilebrowser.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.os.Build
import android.view.Gravity
import android.view.SurfaceView
import android.view.SurfaceControl
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.window.SurfaceSyncGroup
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.text.Cue
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.CaptionStyleCompat
import io.github.kkwans.nasfilebrowser.data.TextSubtitleAppearance
import io.github.kkwans.nasfilebrowser.data.TextSubtitleArea
import io.github.kkwans.nasfilebrowser.data.SubtitleFontCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlin.math.roundToInt
import kotlin.math.max

/** Apply only the remaining obstruction after the user's own positioning.
 * Keep the top edge visible even for a tall, authored bitmap or ASS composition. */
internal fun subtitleHudTranslation(manual: Float, minimum: Float, maximum: Float, inset: Int): Float {
    if (inset <= 0) return manual
    return minOf(manual, maxOf(minimum, maximum - inset))
}

/** Coordinates in viewport pixels for a transient panel that covers only part of a line. */
data class SubtitleObstruction(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    /** Use the wider free lane only for ordinary dialogue that actually overlaps a menu. */
    internal fun textShift(
        start: Int, end: Int, upper: Int, lower: Int, base: Float, viewport: Int,
    ): Int {
        if (viewport <= 0 || end <= start || start >= right || end <= left ||
            upper + base >= bottom || lower + base <= top) return 0
        val margin = viewport / 20
        val useLeft = left >= viewport - right
        val laneStart = if (useLeft) margin else right
        val laneEnd = if (useLeft) left else viewport - margin
        if (end - start > laneEnd - laneStart) return 0
        return laneStart + (laneEnd - laneStart - (end - start)) / 2 - start
    }

    internal fun avoid(
        start: Int, end: Int, upper: Int, lower: Int, base: Float, minimum: Float,
    ): Float {
        if (start >= right || end <= left || upper + base >= bottom || lower + base <= top) return base
        return minOf(base, maxOf(minimum, (top - lower).toFloat()))
    }
}

/** Stable native video Surface plus independent text/ASS layers; HUD changes cannot resize them. */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerViewport(context: Context, synchronizeComposeSurface: Boolean = false) : FrameLayout(context) {
    var onPictureBoundsChanged: ((Rect) -> Unit)? = null
    private var lastPictureBounds = Rect()
    private val content = AspectRatioFrameLayout(context).apply { setAspectRatio(16f / 9f) }
    private val pictureSubtitles = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
    val video: SurfaceView = if (synchronizeComposeSurface && Build.VERSION.SDK_INT == 34) {
        ComposeSurfaceViewV34(context)
    } else SurfaceView(context)
    val sdrTexture = TextureView(context).apply { visibility = View.GONE }
    val text = SubtitleView(context)
    val stageText = SubtitleView(context)
    private var subtitles: MediaSubtitleLayer? = null
    private var cues: List<Cue> = emptyList()
    private var appearance = TextSubtitleAppearance()
    private var fontUpdates: Job? = null
    private var authoredBounds: Rect? = null
    private var pictureCues: List<Cue> = emptyList()
    private var stageCues: List<Cue> = emptyList()
    fun textAppearance(value: TextSubtitleAppearance) {
        appearance = value
        if (value.fontKey != "subtitle-default" && value.fontKey != "system-default") SubtitleFontCatalog.request()
        val style = CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT,
            Color.argb((value.backgroundOpacity * 255).roundToInt(), 0, 0, 0),
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, SubtitleFontCatalog.state.value.resolve(value.fontKey).typeface)
        for (view in listOf(text, stageText)) {
            view.setApplyEmbeddedFontSizes(false)
            view.setStyle(style)
        }
        updateTextSize()
        updateSubtitleOffset()
        showCues(cues)
    }
    fun showCues(value: List<Cue>) {
        cues = value
        val words = value.filter { it.bitmap == null }.map { cue ->
            // Override only font family/background; preserve TTML/SAMI colours,
            // bold/italic and other spans. Bitmaps never enter this path.
            val original = checkNotNull(cue.text) // A non-bitmap Cue contains text.
            val words = if (original !is Spanned) original else SpannableString(original).apply {
                getSpans(0, length, BackgroundColorSpan::class.java).forEach(::removeSpan)
                getSpans(0, length, TypefaceSpan::class.java).forEach(::removeSpan)
            }
            cue.buildUpon().setText(words).clearWindowColor()
                .setLine(1f - appearance.bottomPadding, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(Cue.ANCHOR_TYPE_END).build()
        }
        val bitmaps = value.filter { it.bitmap != null }
        pictureCues = if (appearance.area == TextSubtitleArea.PICTURE) bitmaps + words else bitmaps
        stageCues = if (appearance.area == TextSubtitleArea.STAGE) words else emptyList()
        text.setCues(pictureCues)
        stageText.setCues(stageCues)
        updateSubtitleOffset()
    }
    init {
        // Subtitles may cross the picture's letterbox edge, never the player's
        // edge (AndroidView parents need not clip translated children).
        clipChildren = true
        clipToPadding = true
        addView(content, LayoutParams(-1, -1, Gravity.CENTER))
        content.addView(video, LayoutParams(-1, -1))
        content.addView(sdrTexture, LayoutParams(-1, -1))
        addView(pictureSubtitles, LayoutParams(-1, -1))
        pictureSubtitles.addView(text, LayoutParams(-1, -1))
        addView(stageText, LayoutParams(-1, -1))
        textAppearance(appearance)
    }
    private fun updateTextSize() {
        // The same glyph size is used inside the picture and over its black bars.
        val pixels = content.height * SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * appearance.scale
        if (pixels > 0f) for (view in listOf(text, stageText)) view.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, pixels)
    }
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val picture = Rect(content.left, content.top, content.right, content.bottom)
        pictureSubtitles.measure(MeasureSpec.makeMeasureSpec(picture.width(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(picture.height(), MeasureSpec.EXACTLY))
        pictureSubtitles.layout(picture.left, picture.top, picture.right, picture.bottom)
        updateSubtitleOffset()
        if (picture != lastPictureBounds) {
            lastPictureBounds = picture
            onPictureBoundsChanged?.invoke(Rect(picture))
        }
        updateStageSafeArea(rootWindowInsets)
        updateTextSize()
    }
    private var bottomInset = 0
    private var floatingPanel: SubtitleObstruction? = null

    /** In viewport pixels. A zero inset restores the exact authored and user positioning. */
    fun subtitleBottomInset(pixels: Int, panel: SubtitleObstruction? = null) {
        val next = pixels.coerceAtLeast(0)
        if (bottomInset == next && floatingPanel == panel) return
        floatingPanel = panel
        bottomInset = next
        updateSubtitleOffset()
    }

    private fun updateSubtitleOffset() {
        clipBounds = Rect(0, 0, width, height)
        val pixels = content.height * SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * appearance.scale
        val panel = floatingPanel
        fun centeredText(cues: List<Cue>) = panel != null && cues.isNotEmpty() && cues.all { cue ->
            cue.bitmap == null && cue.position == Cue.DIMEN_UNSET && cue.verticalType == Cue.TYPE_UNSET &&
                cue.shearDegrees == 0f && cue.multiRowAlignment == null &&
                (cue.textAlignment == null || cue.textAlignment == android.text.Layout.Alignment.ALIGN_CENTER)
        }
        val canShiftText = authoredBounds == null && centeredText(pictureCues)
        val canShiftStage = centeredText(stageCues)
        val pictureBounds = subtitleCueBounds(pictureCues, text, pixels, appearance.fontKey, canShiftText)
        authoredBounds?.let { if (pictureBounds == null) Unit else pictureBounds.union(it) }
        val combined = pictureBounds ?: authoredBounds
        fun place(layer: View, bounds: Rect?, origin: Int, originX: Int, shiftText: Boolean) {
            if (bounds == null || height <= 0) {
                layer.translationX = 0f
                layer.translationY = 0f
                return
            }
            val minimum = -(bounds.top + origin).toFloat()
            val maximum = (height - bounds.bottom - origin).toFloat()
            val manual = if (appearance.verticalOffset < 0f) -appearance.verticalOffset * minimum
                else appearance.verticalOffset * maximum
            val base = subtitleHudTranslation(manual, minimum, maximum, bottomInset)
            val shift = if (shiftText && panel != null) panel.textShift(bounds.left + originX, bounds.right + originX,
                bounds.top + origin, bounds.bottom + origin, base, width) else 0
            layer.translationX = shift.toFloat()
            layer.translationY = panel?.avoid(bounds.left + originX + shift, bounds.right + originX + shift,
                bounds.top + origin, bounds.bottom + origin, base, minimum) ?: base
        }
        place(pictureSubtitles, combined, content.top, content.left, canShiftText)
        place(stageText, subtitleCueBounds(stageCues, stageText, pixels, appearance.fontKey, canShiftStage),
            0, 0, canShiftStage)
    }
    private fun updateStageSafeArea(insets: WindowInsets?) {
        val cutout = insets?.displayCutout
        val origin = IntArray(2).also(rootView::getLocationOnScreen)
        val position = IntArray(2).also(::getLocationOnScreen)
        val left = max(0, origin[0] + (cutout?.safeInsetLeft ?: 0) - position[0])
        val top = max(0, origin[1] + (cutout?.safeInsetTop ?: 0) - position[1])
        val right = max(0, position[0] + width - (origin[0] + rootView.width - (cutout?.safeInsetRight ?: 0)))
        val bottom = max(0, position[1] + height - (origin[1] + rootView.height - (cutout?.safeInsetBottom ?: 0)))
        if (stageText.paddingLeft != left || stageText.paddingTop != top || stageText.paddingRight != right || stageText.paddingBottom != bottom)
            stageText.setPadding(left, top, right, bottom)
    }
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        updateStageSafeArea(insets)
        return super.onApplyWindowInsets(insets)
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        fontUpdates = CoroutineScope(Dispatchers.Main.immediate).launch {
            SubtitleFontCatalog.state.collect { textAppearance(appearance) }
        }
    }
    override fun onDetachedFromWindow() {
        fontUpdates?.cancel(); fontUpdates = null
        super.onDetachedFromWindow()
    }
    fun subtitles(layer: MediaSubtitleLayer?) {
        subtitles?.let { it.onVisibleBounds = null; (it.parent as? android.view.ViewGroup)?.removeView(it) }
        authoredBounds = null
        subtitles = layer
        layer?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            pictureSubtitles.addView(it, LayoutParams(-1, -1))
            it.showText = ::showCues
            it.onVisibleBounds = { bounds -> authoredBounds = bounds; updateSubtitleOffset() }
        }
        showCues(emptyList())
    }
    fun setUseTextureSurface(useTexture: Boolean) {
        video.visibility = if (useTexture) View.GONE else View.VISIBLE
        sdrTexture.visibility = if (useTexture) View.VISIBLE else View.GONE
    }

    internal fun synchronizeVideoSurface() {
        if (Build.VERSION.SDK_INT == 34) (video as? ComposeSurfaceViewV34)?.synchronizeNextDraw()
    }
    fun resizeMode(mode: Int) {
        require(mode in listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_FILL, AspectRatioFrameLayout.RESIZE_MODE_ZOOM))
        content.resizeMode = mode
    }
    fun videoSize(width: Int, height: Int, pixelRatio: Float) {
        if (width > 0 && height > 0) content.setAspectRatio(width * pixelRatio / height)
        subtitles?.let { it.storageWidth = width; it.storageHeight = height }
    }
}

/** Android 14 can commit a resized video buffer separately from its Compose view.
 * Keep the SurfaceView for HDR and finish the sync when the native view draws. */
@RequiresApi(34)
private class ComposeSurfaceViewV34(context: Context) : SurfaceView(context) {
    private var pending: SurfaceSyncGroup? = null
    private val sync = Runnable {
        if (!isAttachedToWindow || visibility != View.VISIBLE) return@Runnable
        val control = rootSurfaceControl ?: return@Runnable
        finishSync()
        val group = SurfaceSyncGroup("fileway-player-layout")
        if (!group.add(control) {}) {
            group.markSyncReady()
            return@Runnable
        }
        pending = group
        invalidate()
        val transaction = SurfaceControl.Transaction()
        if (!control.applyTransactionOnDraw(transaction)) {
            transaction.close()
            finishSync()
        }
    }

    fun synchronizeNextDraw() {
        removeCallbacks(sync)
        post(sync)
    }

    private fun finishSync() {
        pending?.markSyncReady()
        pending = null
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        finishSync()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(sync)
        finishSync()
        super.onDetachedFromWindow()
    }
}
