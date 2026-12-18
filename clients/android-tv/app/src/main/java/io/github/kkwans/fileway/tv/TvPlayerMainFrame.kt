/*
 * Adapted from JetStreamCompose VideoPlayerMainFrame.
 * Copyright 2024 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kkwans.fileway.tv

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class TvPlayerGeometry(val width: Dp, val edge: Dp, val large: Boolean) {
    val start = (edge - 6.dp).coerceAtLeast(0.dp)
    val transportWidth = minOf(180.dp, (width - start * 2) / 3)
    val gap = if (large) 2.dp else 6.dp
    val wing = minOf(290.dp, ((width - start * 2 - transportWidth) / 2 -
        (if (large) 16.dp else 22.dp)).coerceAtLeast(0.dp))
    val slot = ((wing - gap * 2) / 3).coerceAtLeast(0.dp)
}

/** Wings use equal constraints. None of their labels participate in measuring transport. */
@Composable
internal fun TvPlayerMainFrame(
    geometry: TvPlayerGeometry,
    seeker: @Composable () -> Unit,
    leftActions: @Composable RowScope.() -> Unit,
    transport: @Composable RowScope.() -> Unit,
    rightActions: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        seeker()
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = geometry.start)) {
            val wing = Modifier.width(geometry.wing).fillMaxHeight()
            Row(wing.align(Alignment.CenterStart), Arrangement.spacedBy(geometry.gap),
                Alignment.CenterVertically, leftActions)
            Row(Modifier.width(geometry.transportWidth).align(Alignment.Center), Arrangement.SpaceBetween,
                Alignment.CenterVertically, transport)
            Row(wing.align(Alignment.CenterEnd), Arrangement.spacedBy(geometry.gap),
                Alignment.CenterVertically, rightActions)
        }
    }
}
