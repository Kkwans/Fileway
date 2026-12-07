package io.github.kkwans.nasfilebrowser.ui.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** Conditional composition cancels the delay immediately when the request finishes. */
@Composable
internal fun PhoneDetailLoading(label: String, modifier: Modifier = Modifier) {
    var visible by remember(label) { mutableStateOf(false) }
    LaunchedEffect(label) { delay(280); visible = true }
    if (visible) Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f),
        )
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
