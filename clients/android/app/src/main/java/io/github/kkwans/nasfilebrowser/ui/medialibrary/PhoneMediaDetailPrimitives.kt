package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    var visible by remember(label) { mutableStateOf(false) }
    LaunchedEffect(label) { delay(180); visible = true }
    if (visible) {
        val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeletonPulse")
        val alpha by pulse.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.72f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(850, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "skeletonAlpha",
        )
        val tone = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = alpha)
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
        Column(
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .semantics { contentDescription = label },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.fillMaxWidth(0.42f).height(14.dp).clip(shape).background(tone))
            Box(Modifier.fillMaxWidth().height(12.dp).clip(shape).background(tone))
            Box(Modifier.fillMaxWidth(0.76f).height(12.dp).clip(shape).background(tone))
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
