package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaIcon as FilewayIcon
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSectionHeader
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSectionHeaderStyle
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSpace
import kotlinx.coroutines.delay

/** Detail roles follow the native media contract while retaining the app's system font. */
internal object PhoneDetailType {
    val title @Composable get() = PhoneMediaType.workTitle
    val section @Composable get() = PhoneMediaType.sectionTitle
    val body @Composable get() = PhoneMediaType.body
    val metadata @Composable get() = PhoneMediaType.secondary
    val item @Composable get() = PhoneMediaType.itemTitle
    val action @Composable get() = PhoneMediaType.action
}

@Composable
internal fun PhoneDetailHeading(title: String, modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}) {
    FilewayMediaSectionHeader(
        title = title,
        modifier = modifier,
        style = FilewayMediaSectionHeaderStyle(
            titleStyle = PhoneDetailType.section,
            titleColor = MaterialTheme.colorScheme.onBackground,
            minHeight = FilewayMediaSpace.Phone.touchTarget,
        ),
        actions = actions,
    )
}

/** Shimmer skeleton placeholder replacing spinning loaders across media pages. */
@Composable
internal fun PhoneDetailLoading(label: String, modifier: Modifier = Modifier) {
    val visible = io.github.kkwans.nasfilebrowser.ui.rememberAntiFlashVisible(
        active = true,
        showDelayMs = 180L,
        minShowMs = 360L,
    )
    if (visible) {
        val shimmer = rememberMediaShimmerBrush()
        val shape = RoundedCornerShape(8.dp)
        Column(
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .semantics { contentDescription = label },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.fillMaxWidth(0.42f).height(14.dp).clip(shape).background(shimmer))
            Box(Modifier.fillMaxWidth().height(12.dp).clip(shape).background(shimmer))
            Box(Modifier.fillMaxWidth(0.76f).height(12.dp).clip(shape).background(shimmer))
        }
    }
}

@Composable
internal fun PhoneDetailAction(label: String, icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    val trailingChevron = icon == io.github.kkwans.fileway.design.R.drawable.fileway_ic_arrow_forward
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(start = 10.dp, end = if (trailingChevron) 4.dp else 10.dp, top = 8.dp, bottom = 8.dp),
        colors = if (trailingChevron) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            else ButtonDefaults.textButtonColors(),
    ) {
        if (trailingChevron) {
            Text(label, style = PhoneMediaType.secondary)
            Spacer(Modifier.width(2.dp))
            FilewayIcon(icon, null, Modifier.size(16.dp))
        } else {
            FilewayIcon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = PhoneDetailType.action)
        }
    }
}

/**
 * Forces a cohesive cinema-grade dark ColorScheme tinted by the artwork-extracted [canvas],
 * ensuring media detail and collection detail screens never leak light-mode surfaces or dark text.
 */
internal fun immersiveCinemaDarkColorScheme(canvas: Color, base: ColorScheme): ColorScheme {
    val surfaceLow = lerp(canvas, Color.White, 0.04f)
    val surface = lerp(canvas, Color.White, 0.06f)
    val surfaceContainer = lerp(canvas, Color.White, 0.09f)
    val surfaceHigh = lerp(canvas, Color.White, 0.12f)
    val surfaceHighest = lerp(canvas, Color.White, 0.16f)
    return base.copy(
        primary = Color(0xFF8DBBFF),
        onPrimary = Color(0xFF0E2954),
        primaryContainer = Color(0xFF203A61),
        onPrimaryContainer = Color(0xFFD6E5FF),
        secondary = Color(0xFFB7C6DD),
        onSecondary = Color(0xFF24344D),
        secondaryContainer = Color(0xFF2C3B52),
        onSecondaryContainer = Color(0xFFDCE6F5),
        tertiary = Color(0xFFCFC3E1),
        onTertiary = Color(0xFF383047),
        tertiaryContainer = Color(0xFF4C415D),
        onTertiaryContainer = Color(0xFFEADFF5),
        background = canvas,
        onBackground = Color(0xFFF3F6FA),
        surface = surface,
        onSurface = Color(0xFFF3F6FA),
        surfaceDim = canvas,
        surfaceBright = surfaceHighest,
        surfaceContainerLowest = lerp(canvas, Color.Black, 0.18f),
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHighest,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = Color(0xFFAAB8CD),
        outline = Color(0xFF8396B1),
        outlineVariant = Color(0xFF36455B),
        inverseSurface = Color(0xFFF3F6FA),
        inverseOnSurface = Color(0xFF14181F),
        inversePrimary = Color(0xFF2D6CE0),
        surfaceTint = Color(0xFF8DBBFF),
        error = Color(0xFFFFB4AA),
        onError = Color(0xFF571D19),
        errorContainer = Color(0xFF4E2926),
        onErrorContainer = Color(0xFFFFDAD3),
        scrim = Color.Black,
    )
}
