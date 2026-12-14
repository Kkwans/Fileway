package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayHazeState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.FileOperationWindowMotion
import io.github.kkwans.nasfilebrowser.ui.LocalFileOperationWindowMotion
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.fileway.design.R as Art

/** The media canvas follows the app/system light or dark theme; floating surfaces keep Fileway's glass. */
@Composable
internal fun PhoneMediaTheme(content: @Composable () -> Unit) {
    MediaCanvasTheme(content)
}

@Composable
private fun MediaCanvasTheme(content: @Composable () -> Unit) {
    val inherited = MaterialTheme.colorScheme
    val font = rememberPhoneMediaFont()
    val targetColors = if (inherited.background.luminance() > .5f) inherited.copy(
        background = Color(0xFFF9FAFC), onBackground = Color(0xFF14181F), surface = Color.White, onSurface = Color(0xFF14181F),
        onSurfaceVariant = Color(0xFF6B7280), surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F5F8),
        surfaceContainer = Color(0xFFEDF0F5), surfaceContainerHigh = Color(0xFFE6E9EF), surfaceContainerHighest = Color(0xFFDDE1E9),
        secondaryContainer = Color(0xFFEEF1F6), onSecondaryContainer = Color(0xFF4B5563), outlineVariant = Color(0xFFE2E6ED),
    ) else inherited.copy(
        background = Color(0xFF101115), onBackground = Color(0xFFF2F3F7),
        surface = Color(0xFF191A20), onSurface = Color(0xFFF2F3F7),
        onSurfaceVariant = Color(0xFFB8BAC4),
    )
    CompositionLocalProvider(
        LocalPhoneMediaFont provides font,
        LocalFileOperationWindowMotion provides FileOperationWindowMotion(
            R.style.MediaSheetWindowAnimation, R.style.MediaDialogWindowAnimation),
    ) {
        MaterialTheme(
            colorScheme = targetColors,
            typography = PhoneMediaTypography,
            shapes = MaterialTheme.shapes,
        ) {
            CompositionLocalProvider(LocalContentColor provides targetColors.onBackground, content = content)
        }
    }
}

private data class MediaDestination(val id: String, val label: String, val icon: Int)
private val mediaDestinations = listOf(
    MediaDestination("home", "首页", Art.drawable.fileway_ic_home),
    MediaDestination("libraries", "媒体库", Art.drawable.fileway_ic_library),
    MediaDestination("categories", "分类", Art.drawable.fileway_ic_layout_cover),
    MediaDestination("settings", "我的", R.drawable.ic_person),
)

internal data class MediaLandscapeNavigation(
    val selected: String,
    val onSelect: (String) -> Unit,
    val onExit: () -> Unit,
    val showSourceSwitcher: Boolean,
    val activeSource: PhoneMediaServiceSource,
    val onSelectSource: (PhoneMediaServiceSource) -> Unit,
)

internal val LocalMediaLandscapeNavigation = androidx.compose.runtime.staticCompositionLocalOf<MediaLandscapeNavigation?> { null }

@Composable
internal fun LandscapeMediaBar(nav: MediaLandscapeNavigation, overlay: Boolean, collapse: Float = 0f,
    hazeState: HazeState? = LocalFilewayHazeState.current,
    actions: @Composable RowScope.(Color) -> Unit = {}) {
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val overDarkBackdrop = isDarkTheme || (overlay && collapse < 0.52f)
    val statusIcons = LocalFilewayLightStatusIconsOwner.current
    val owner = remember { Any() }
    SideEffect { statusIcons(owner, overDarkBackdrop) }
    DisposableEffect(owner) { onDispose { statusIcons(owner, null) } }
    val lightInk = Color(0xFF14181F)
    val foreground = when {
        isDarkTheme -> Color.White
        overlay -> lerp(Color.White, lightInk, collapse.coerceIn(0f, 1f))
        else -> lightInk
    }
    val base = if (isDarkTheme) Color(0xFF101218) else Color(0xFFF9FAFC)
    val useGlass = overlay && collapse > 0.08f && hazeState != null
    val barStyle = remember(collapse, isDarkTheme) {
        val targetAlpha = if (isDarkTheme) 0.76f else 0.84f
        val tint = base.copy(alpha = (targetAlpha * collapse).coerceIn(0f, if (isDarkTheme) 0.80f else 0.84f))
        val fallback = base.copy(alpha = (0.94f * collapse).coerceIn(0f, 0.96f))
        HazeBlurStyle {
            blurRadius(28.dp)
            noiseFactor(if (isDarkTheme) 0.03f else 0.02f)
            backgroundColor(fallback)
            colorEffects(listOf(HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(fallback))
        }
    }
    val scrim = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
        Color.Black.copy(alpha = 0.44f * (1f - collapse * 0.6f)),
        Color.Transparent,
    ))
    val barModifier = when {
        !overlay -> Modifier.background(base)
        useGlass -> Modifier.hazeBlur(HazeInput.Sources(hazeState!!), barStyle)
        else -> Modifier.background(
            androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
                base.copy(alpha = 0.78f * collapse),
                base.copy(alpha = 0.88f * collapse),
            ))
        ).background(scrim)
    }
    val dividerColor = if (isDarkTheme) {
        Color.White.copy(alpha = if (overlay) 0.14f * collapse else 0.10f)
    } else {
        Color(0xFF14181F).copy(alpha = if (overlay) 0.10f * collapse else 0.08f)
    }
    Column(Modifier.fillMaxWidth().then(barModifier)) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 24.dp).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (nav.showSourceSwitcher) {
                PhoneMediaServiceSourceCapsule(nav.activeSource, nav.onSelectSource, onDarkBackdrop = overDarkBackdrop, compact = true)
                Spacer(Modifier.width(24.dp))
            }
            Row(Modifier.weight(1f).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                mediaDestinations.forEach { destination ->
                    val selected = nav.selected == destination.id
                    val tint = androidx.compose.animation.animateColorAsState(
                        if (selected) foreground else foreground.copy(alpha = .72f), label = "mediaTab").value
                    Column(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .selectable(selected, role = Role.Tab, onClick = { nav.onSelect(destination.id) })
                        .padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(destination.label, style = phoneMediaTextStyle(16, 22, if (selected) FontWeight.Bold else FontWeight.Medium),
                            color = tint, maxLines = 1)
                        Spacer(Modifier.height(5.dp))
                        Box(Modifier.width(18.dp).height(3.dp).background(if (selected) foreground else Color.Transparent,
                            RoundedCornerShape(2.dp)))
                    }
                }
            }
            actions(foreground)
            IconButton(nav.onExit) { FilewayIcon(Art.drawable.fileway_ic_close, "退出影视中心", Modifier.size(20.dp), foreground) }
        }
        if (!overlay || collapse > 0.08f) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = dividerColor,
            )
        }
    }
}

@Composable
private fun PhoneMediaTopNavigation(
    selected: String,
    onSelect: (String) -> Unit,
    onExit: () -> Unit,
    showSourceSwitcher: Boolean,
    activeSource: PhoneMediaServiceSource,
    onSelectSource: (PhoneMediaServiceSource) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val window = LocalFilewayWindowLayout.current
    val showIcons = !window.isMedium && LocalDensity.current.fontScale <= 1.3f
    val statusIcons = LocalFilewayLightStatusIconsOwner.current
    val statusOwner = remember { Any() }
    SideEffect { statusIcons(statusOwner, colors.surface.luminance() < 0.5f) }
    DisposableEffect(statusIcons, statusOwner) { onDispose { statusIcons(statusOwner, null) } }
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = PhoneMediaSpace.gutterTablet, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showSourceSwitcher) {
                PhoneMediaServiceSourceCapsule(activeSource, onSelectSource, modifier = Modifier.heightIn(min = 48.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    mediaDestinations.forEach { destination ->
                        val isSelected = destination.id == selected
                        val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
                                .selectable(isSelected, role = Role.Tab, onClick = { onSelect(destination.id) })
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showIcons) FilewayIcon(destination.icon, null, Modifier.size(18.dp), tint)
                            Text(
                                destination.label,
                                style = PhoneMediaType.action.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium),
                                color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onExit, modifier = Modifier.size(48.dp)) {
                FilewayIcon(Art.drawable.fileway_ic_close, "退出影视中心", Modifier.size(21.dp), colors.onSurfaceVariant)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
    }
}

/** One navigation region per workspace, with a full-width canvas on larger windows. */
@Composable
internal fun PhoneMediaNavigationLayout(
    selected: String,
    onSelect: (String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    showSourceSwitcher: Boolean = false,
    activeSource: PhoneMediaServiceSource = PhoneMediaServiceSource.FILEWAY,
    onSelectSource: (PhoneMediaServiceSource) -> Unit = {},
    showChrome: Boolean = true,
    content: @Composable (Modifier) -> Unit,
) {
    val window = LocalFilewayWindowLayout.current
    val colors = MaterialTheme.colorScheme
    val windowStatusIcons = LocalFilewayLightStatusIconsOwner.current
    val topNavigation = showChrome && !window.isCompact
    val landscape = topNavigation && window.widthDp >= 840 && window.widthDp > window.heightDp
    val navigation = if (landscape) MediaLandscapeNavigation(selected, onSelect, onExit, showSourceSwitcher, activeSource, onSelectSource) else null
    val integrated = navigation != null && activeSource == PhoneMediaServiceSource.FILEWAY && selected != "settings"
    Column(modifier.fillMaxSize().background(colors.background)) {
        if (navigation != null && !integrated) {
            LandscapeMediaBar(navigation, overlay = false)
        } else if (topNavigation && !integrated) {
            PhoneMediaTopNavigation(selected, onSelect, onExit, showSourceSwitcher, activeSource, onSelectSource)
        }
        val bodyInsets = when {
            integrated -> Modifier.navigationBarsPadding()
            topNavigation -> Modifier.consumeWindowInsets(WindowInsets.statusBars).navigationBarsPadding()
            !showChrome -> Modifier.navigationBarsPadding()
            else -> Modifier
        }
        // Keep one composition slot when opening an embedded detail or rotating.
        // GreenLink owns its selection and scroll state below this slot.
        Box(Modifier.weight(1f).fillMaxWidth().then(bodyInsets)) {
            val bodyStatusIcons: (Any, Boolean?) -> Unit = if (topNavigation && !integrated) suppressBodyStatusIcons else windowStatusIcons
            CompositionLocalProvider(LocalFilewayLightStatusIconsOwner provides bodyStatusIcons,
                LocalMediaLandscapeNavigation provides navigation.takeIf { integrated }) {
                content(Modifier.fillMaxSize())
            }
        }
        if (showChrome && window.isCompact) PhoneMediaBottomNavigation(selected, onSelect)
    }
}

private val suppressBodyStatusIcons: (Any, Boolean?) -> Unit = { _, _ -> }

@Composable
private fun PhoneMediaBottomNavigation(selected: String, onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isLight = colors.background.luminance() > 0.5f
    val barSurface = if (isLight) colors.surface else Color(0xFF14161C)
    val topHairline = if (isLight) colors.outlineVariant.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.08f)
    Surface(
        color = barSurface,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = topHairline)
            Row(
                modifier = Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                mediaDestinations.forEach { destination ->
                    val isSelected = destination.id == selected
                    val tint = animateColorAsState(
                        targetValue = if (isSelected) colors.primary else colors.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "bottomNavTint",
                    ).value
                    val pillBg = animateColorAsState(
                        targetValue = if (isSelected) colors.primary.copy(alpha = if (isLight) 0.11f else 0.16f) else Color.Transparent,
                        animationSpec = tween(180),
                        label = "bottomNavPill",
                    ).value
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics { this.selected = isSelected }
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(destination.id) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(PhoneMediaRadius.pill))
                                .background(pillBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            FilewayIcon(
                                if (isSelected) phoneMediaSelectedNavigationIcon(destination.icon) else destination.icon,
                                null,
                                Modifier.size(20.dp),
                                tint = tint,
                            )
                        }
                        Text(
                            text = destination.label,
                            style = PhoneMediaType.badge.copy(
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
