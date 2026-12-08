package com.youyi.reader.reader

import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint

data class PageSegment(val text: String, val isTitle: Boolean = false)
data class ReaderPage(val segments: List<PageSegment>, val isTail: Boolean = false)

/** 分页引擎：按屏高 + 字号/行距/段距将章节切分为固定页 */
object Paginator {

    fun paginate(
        content: String,
        chapterTitle: String,
        contentWidthPx: Int,
        contentHeightPx: Int,
        fontSizePx: Float,
        lineSpacingMult: Float,
        paraSpacingPx: Int,
        includeTail: Boolean
    ): List<ReaderPage> {
        val bodyPaint = TextPaint().apply {
            textSize = fontSizePx
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        val titlePaint = TextPaint().apply {
            textSize = fontSizePx * 1.25f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }

        fun layout(text: String, paint: TextPaint): StaticLayout {
            return StaticLayout.Builder
                .obtain(text, 0, text.length, paint, contentWidthPx)
                .setLineSpacing(0f, lineSpacingMult)
                .setIncludePad(false)
                .build()
        }

        val pages = mutableListOf<ReaderPage>()
        var current = mutableListOf<PageSegment>()
        var usedHeight = 0

        fun flush() {
            if (current.isNotEmpty()) {
                pages.add(ReaderPage(current.toList()))
                current = mutableListOf()
                usedHeight = 0
            }
        }

        if (chapterTitle.isNotBlank()) {
            val titleLayout = layout(chapterTitle, titlePaint)
            val titleHeight = titleLayout.height + paraSpacingPx * 2
            current.add(PageSegment(chapterTitle, isTitle = true))
            usedHeight += titleHeight
        }

        val paragraphs = content.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        for (para in paragraphs) {
            val paraLayout = layout(para, bodyPaint)
            val paraHeight = paraLayout.height + paraSpacingPx

            if (usedHeight + paraHeight <= contentHeightPx) {
                current.add(PageSegment(para))
                usedHeight += paraHeight
            } else if (paraHeight <= contentHeightPx) {
                flush()
                current.add(PageSegment(para))
                usedHeight += paraHeight
            } else {
                // 超长段落按行切分
                flush()
                var lineStartIdx = 0
                var chunkHeight = 0
                for (line in 0 until paraLayout.lineCount) {
                    val lineBottom = paraLayout.getLineBottom(line)
                    val lineTop = paraLayout.getLineTop(line)
                    val lineHeight = lineBottom - lineTop
                    if (usedHeight + chunkHeight + lineHeight > contentHeightPx && chunkHeight > 0) {
                        val end = paraLayout.getLineStart(line)
                        current.add(PageSegment(para.substring(lineStartIdx, end)))
                        flush()
                        lineStartIdx = end
                        chunkHeight = 0
                    }
                    chunkHeight += lineHeight
                }
                if (lineStartIdx < para.length) {
                    val rest = para.substring(lineStartIdx)
                    current.add(PageSegment(rest))
                    usedHeight += chunkHeight + paraSpacingPx
                }
            }
        }
        flush()

        if (includeTail) {
            pages.add(ReaderPage(emptyList(), isTail = true))
        }
        if (pages.isEmpty()) {
            pages.add(ReaderPage(listOf(PageSegment("（本章无内容）"))))
        }
        return pages
    }
}
