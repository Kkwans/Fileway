package io.github.kkwans.fileway.tv.medialibrary

import android.icu.text.AlphabeticIndex
import android.icu.text.Transliterator
import android.os.Build
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.fileway.tv.tvDirectoryPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun tvEraseCharacter(value: String): String =
    if (value.isEmpty()) value else value.substring(0, value.offsetByCodePoints(value.length, -1))

internal fun tvSearchTokens(words: String): List<String> {
    val parts = words.lowercase().split(' ', '-', '.', '_', '/').filter { it.isNotBlank() }
    return listOf(parts.joinToString(""), parts.joinToString("") { it.take(1) })
}

@Composable
internal fun rememberTvLocalMatches(source: List<TvMediaCard>, query: String): List<TvMediaCard> {
    // A composition-scoped index only of cards already authorized by the current catalog.
    val titles = remember(source) { source.map { Triple(it.id, it.title, it.originalTitle) } }
    val index by produceState<Map<String, List<String>>>(emptyMap(), titles) {
        value = emptyMap()
        value = withContext(Dispatchers.Default) {
            val romanize: (String) -> String = if (Build.VERSION.SDK_INT >= 29) {
                val transliterator = runCatching { Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower") }.getOrNull()
                val convert: (String) -> String = { title -> transliterator?.transliterate(title) ?: title }
                convert
            } else {
                // Android 9 exposes ICU pinyin buckets but no public Transliterator.
                val alphabet = AlphabeticIndex<Any>(Locale.CHINA).addLabels(Locale.ENGLISH).buildImmutableIndex()
                val initials: (String) -> String = { title ->
                    title.map { c ->
                        val letter = c.toString()
                        if (c.code < 128) letter else alphabet.getBucket(alphabet.getBucketIndex(letter))?.label ?: letter
                    }.joinToString(" ")
                }
                initials
            }
            titles.associate { (id, title, original) ->
                ensureActive()
                id to listOfNotNull(title, original).flatMap { tvSearchTokens(romanize(it)) }
            }
        }
    }
    return remember(source, query, index) {
        val term = query.trim()
        val normalized = term.lowercase().filter(Char::isLetterOrDigit)
        source.filter { card ->
            term.isEmpty() || card.title.contains(term, true) || card.originalTitle?.contains(term, true) == true ||
                (normalized.isNotEmpty() && index[card.id].orEmpty().any { normalized in it })
        }.distinctBy { it.id }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvSearchKeyboard(
    suggestions: List<String>, focus: FocusRequester, selected: Int, onKeyFocus: (Int) -> Unit,
    onCharacter: (Char) -> Unit, onSuggestion: (String) -> Unit, compact: Boolean,
) {
    val colors = LocalMediaColors.current
    val keys = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    var activeKey by remember { mutableIntStateOf(-1) }
    val ime = LocalSoftwareKeyboardController.current
    val visible = WindowInsets.isImeVisible
    // Android can deliver an earlier text-field IME request after the first
    // D-pad key has already received focus. Keep explicit text-field input intact.
    LaunchedEffect(activeKey >= 0, visible) {
        if (activeKey >= 0 && visible) ime?.hide()
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val hintWidth = maxWidth * .25f
        val hints = maxWidth >= 670.dp
        val keyHeight = if (compact) 33.dp else 39.dp
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Column(Modifier.weight(1f).tvDirectoryPane().padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(3) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(12) { column ->
                            val i = row * 12 + column
                            val key = keys[i]
                            var focused by remember { mutableStateOf(false) }
                            val anchor = if (i == selected) Modifier.focusRequester(focus)
                                .tvMediaReturnFocus("search-field", "search") else Modifier
                            MediaSurface({ onCharacter(key) }, Modifier.weight(1f).height(keyHeight).then(anchor)
                                .onFocusChanged {
                                    focused = it.isFocused
                                    if (focused) {
                                        activeKey = i
                                        onKeyFocus(i)
                                    } else if (activeKey == i) activeKey = -1
                                }, container = colors.text.copy(alpha = .065f)) {
                                Box(Modifier.fillMaxSize().background(if (focused) colors.play else Color.Transparent,
                                    RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                                    Text(key.toString(), fontSize = 17.5.sp, color = if (focused) colors.onPlay else colors.text)
                                }
                            }
                        }
                    }
                }
            }
            if (hints) Column(Modifier.width(hintWidth).height(keyHeight * 3 + 26.dp).tvDirectoryPane()
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("搜索建议", fontSize = 13.sp, color = colors.secondary)
                if (suggestions.isEmpty()) {
                    Text("暂无匹配建议", Modifier.padding(top = 9.dp),
                        fontSize = 14.sp, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                suggestions.take(3).forEach { word ->
                    var focused by remember { mutableStateOf(false) }
                    val ink = if (focused) colors.onPlay else colors.accent
                    MediaSurface({ onSuggestion(word) }, Modifier.fillMaxWidth().weight(1f)
                        .onFocusChanged { focused = it.isFocused }
                        .semantics { contentDescription = "搜索建议，$word" },
                        container = if (focused) colors.play else Color.Transparent) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Icon(painterResource(Art.drawable.fileway_ic_search), null, Modifier.size(15.dp), tint = ink)
                            Text(word, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, color = ink)
                            Icon(painterResource(Art.drawable.fileway_ic_north_east), null,
                                Modifier.size(15.dp), tint = ink.copy(alpha = if (focused) 1f else .65f))
                        }
                    }
                }
            }
        }
    }
}
