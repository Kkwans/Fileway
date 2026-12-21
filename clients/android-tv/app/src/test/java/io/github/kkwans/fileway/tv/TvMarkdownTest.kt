package io.github.kkwans.fileway.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvMarkdownTest {
    @Test fun parsesHeadingsBulletsOrderedListsDividersAndParagraphs() {
        val sample = """
            # Release 0.13.0
            ## 新增特性 #
            - **播放器**：优化 `TvPausedPlayback` 居中
            * 支持 [更新日志](https://example.com) 渲染

            ---
            1. 第一项
            2. 第二项

            第一行
            第二行
        """.trimIndent()
        val blocks = parseTvMarkdown(sample)
        assertEquals(
            listOf(
                TvMarkdownBlock.Heading(1, "Release 0.13.0"),
                TvMarkdownBlock.Heading(2, "新增特性"),
                TvMarkdownBlock.Bullet("•", "**播放器**：优化 `TvPausedPlayback` 居中"),
                TvMarkdownBlock.Bullet("•", "支持 [更新日志](https://example.com) 渲染"),
                TvMarkdownBlock.Divider,
                TvMarkdownBlock.Bullet("1.", "第一项"),
                TvMarkdownBlock.Bullet("2.", "第二项"),
                TvMarkdownBlock.Paragraph("第一行 第二行"),
            ),
            blocks,
        )
    }

    @Test fun stripsInlineMarkdownSyntaxToCleanText() {
        assertEquals(
            "播放器：优化 TvPausedPlayback 与 更新日志 渲染",
            tvMarkdownPlainText("**播放器**：优化 `TvPausedPlayback` 与 [更新日志](https://example.com) 渲染"),
        )
        assertEquals("粗体", tvMarkdownPlainText("__粗体__"))
    }
}
