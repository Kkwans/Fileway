package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.MarkdownElement
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownPadding
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.data.*
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySettingsCard
import io.github.kkwans.nasfilebrowser.update.AppRelease
import io.github.kkwans.nasfilebrowser.update.UpdatePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.getTextInNode

/** Compact, crisp native markdown release notes card. */
@Composable internal fun ReleaseNotesCard(release: AppRelease, previous: AppRelease?) {
    val context = LocalContext.current
    fun open(uri: String) {
        val intent = markdownExternalIntent(uri)
        try {
            if (intent != null) context.startActivity(intent)
            else context.showFilewayFeedback("此链接暂不支持打开")
        } catch (_: Exception) { context.showFilewayFeedback("无法打开链接") }
    }
    val uriHandler = remember(context) { object : UriHandler { override fun openUri(uri: String) { open(uri) } } }
    val preview by produceState<MarkdownPreview?>(null, release.tag, release.notes) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val sanitized = release.notes
                    .removePrefix("\uFEFF")
                    .filterNot { it < ' ' && it !in setOf('\n', '\r', '\t') }
                markdownPreview(decodeDocumentText(sanitized.toByteArray(Charsets.UTF_8)))
            }.getOrElse { MarkdownPreview.SourceOnly("说明暂以原文显示") }
        }
    }
    FilewaySettingsCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "版本 ${release.displayVersion}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val channel = if (release.preview) "预览版" else "正式版"
                    val baseline = previous?.let {
                        "上一版 ${it.displayVersion}" + if (it.preview && it.previewRevision == null) " 预览版" else ""
                    }
                    Text(
                        text = listOfNotNull(channel, release.publishedDate, baseline).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilewayIconButton({ open(UpdatePolicy.REPOSITORY + "/releases/tag/" + release.tag) }) {
                    FilewayIcon(R.drawable.ic_link, "打开${release.displayVersion}完整发布说明", Modifier.size(18.dp))
                }
            }
            if (release.notesTruncated) {
                Text(
                    "说明已截断，完整内容可点右上角链接查看。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (release.notes.isBlank()) {
                Text("暂无更新说明", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else when (val result = preview) {
                null -> {
                    val showSkeleton = rememberAntiFlashVisible(active = true, showDelayMs = 180L, minShowMs = 320L)
                    if (showSkeleton) ReleaseNotesSkeleton()
                }
                is MarkdownPreview.SourceOnly -> {
                    SelectionContainer {
                        Text(
                            release.notes,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                            maxLines = 160,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                is MarkdownPreview.Reading -> {
                    val doc = result.document
                    if (doc.extensions.frontMatter != null || doc.extensions.footnotes.isNotEmpty() || doc.extensions.tocOffsets.isNotEmpty() || doc.hasLiteralMath) {
                        SelectionContainer {
                            Text(
                                release.notes,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                                maxLines = 160,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        val body = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 20.sp)
                        val heading = body.copy(fontWeight = FontWeight.SemiBold)
                        val code = body.copy(fontSize = 12.5.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
                        val typography = markdownTypography(
                            h1 = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
                            h2 = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
                            h3 = heading,
                            h4 = heading,
                            h5 = heading,
                            h6 = heading,
                            text = body,
                            paragraph = body,
                            ordered = body,
                            bullet = body,
                            list = body,
                            quote = body,
                            code = code,
                            inlineCode = code,
                            table = code,
                        )
                        val components = markdownComponents(
                            image = { model -> Text(markdownImageLabel(model.content, model.node), style = MaterialTheme.typography.bodySmall) },
                            codeFence = { MarkdownCodeFence(it.content, it.node, it.typography.code) { value, language, style -> ReaderCode(value, language, style) } },
                            codeBlock = { MarkdownCodeBlock(it.content, it.node, it.typography.code) { value, language, style -> ReaderCode(value, language, style) } },
                            table = {
                                val alignments = remember(it.content, it.node) { markdownTableAlignments(it.content, it.node) }
                                MarkdownTable(
                                    it.content, it.node, it.typography.table,
                                    headerBlock = { content, row, width, style -> ReaderTableRow(content, row, width, style, alignments, true) },
                                    rowBlock = { content, row, width, style -> ReaderTableRow(content, row, width, style, alignments, false) },
                                )
                            },
                            custom = { type, model ->
                                if (type == MarkdownElementTypes.HTML_BLOCK || type.name == "HTML_TAG") {
                                    Text(model.node.getTextInNode(model.content).toString(), style = model.typography.code)
                                }
                            },
                        )
                        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                            SelectionContainer {
                                Markdown(
                                    state = doc.state,
                                    typography = typography,
                                    modifier = Modifier.fillMaxWidth(),
                                    padding = markdownPadding(block = 4.dp, list = 2.dp, listItemTop = 1.dp, listItemBottom = 1.dp, listIndent = 14.dp),
                                    dimens = markdownDimens(tableMaxWidth = 840.dp, tableCellWidth = 160.dp, tableCellPadding = 10.dp),
                                    annotator = remember(doc) { markdownSafetyAnnotator(doc) },
                                    imageTransformer = remember { NoOpImageTransformerImpl() },
                                    components = components,
                                    success = { state, resolved, modifier ->
                                        Column(modifier.fillMaxWidth()) {
                                            state.node.children.forEach { node ->
                                                if (node.type != MarkdownTokenTypes.EOL && node.type != MarkdownTokenTypes.WHITE_SPACE) {
                                                    MarkdownElement(node, resolved, state.content)
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
