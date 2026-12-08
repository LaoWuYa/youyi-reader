package com.youyi.reader.importlocal

import android.content.Context
import android.net.Uri
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.mozilla.universalchardet.UniversalDetector
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

object LocalBookParser {

    data class ParsedBook(val title: String, val chapters: List<Pair<String, String>>)

    fun parse(context: Context, uri: Uri, fileName: String): ParsedBook {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw Exception("无法读取文件")
        return when {
            fileName.endsWith(".txt", true) -> parseTxt(bytes, fileName)
            fileName.endsWith(".epub", true) -> parseEpub(bytes, fileName)
            else -> throw Exception("仅支持 TXT / EPUB 格式")
        }
    }

    private fun parseTxt(bytes: ByteArray, fileName: String): ParsedBook {
        val detector = UniversalDetector(null)
        detector.handleData(bytes, 0, bytes.size)
        detector.dataEnd()
        val detected = detector.detectedCharset
        detector.reset()
        val text = try {
            if (detected != null) String(bytes, charset(detected)) else String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            String(bytes, charset("GBK"))
        }
        val title = fileName.removeSuffix(".txt").removeSuffix(".TXT")

        val chapterRegex = Regex("""^[\s　]*(第[0-9零一二三四五六七八九十百千万两]+章[^\n]{0,40})$""", RegexOption.MULTILINE)
        val matches = chapterRegex.findAll(text).toList()
        val chapters = mutableListOf<Pair<String, String>>()
        if (matches.size >= 2) {
            val preface = text.substring(0, matches[0].range.first).trim()
            if (preface.length > 20) chapters.add("作品相关" to preface)
            for (i in matches.indices) {
                val start = matches[i].range.first
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
                val chapterTitle = matches[i].groupValues[1].trim()
                val content = text.substring(start, end).trim()
                chapters.add(chapterTitle to content)
            }
        } else {
            chapters.add("正文" to text)
        }
        return ParsedBook(title, chapters)
    }

    private fun parseEpub(bytes: ByteArray, fileName: String): ParsedBook {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }
        val container = entries["META-INF/container.xml"]
            ?: throw Exception("EPUB 结构不完整")
        val containerDoc = Jsoup.parse(String(container, Charsets.UTF_8), "", Parser.xmlParser())
        val opfPath = containerDoc.select("rootfile").attr("full-path")
        val opfBytes = entries[opfPath] ?: throw Exception("未找到 OPF 文件")
        val opf = Jsoup.parse(String(opfBytes, Charsets.UTF_8), "", Parser.xmlParser())
        val opfDir = opfPath.substringBeforeLast("/", "")

        val manifest = mutableMapOf<String, String>()
        opf.select("manifest > item").forEach { item ->
            manifest[item.attr("id")] = item.attr("href")
        }
        val title = opf.select("metadata > dc|title").text()
            .ifBlank { fileName.removeSuffix(".epub") }

        val chapters = mutableListOf<Pair<String, String>>()
        var idx = 1
        opf.select("spine > itemref").forEach { ref ->
            val href = manifest[ref.attr("idref")] ?: return@forEach
            val fullPath = if (opfDir.isEmpty()) href else "$opfDir/$href"
            val htmlBytes = entries[fullPath] ?: return@forEach
            val doc = Jsoup.parse(String(htmlBytes, Charsets.UTF_8))
            val chapterTitle = doc.select("h1, h2, h3").firstOrNull()?.text()?.trim()
                ?.ifBlank { null } ?: "第${idx}节"
            val body = doc.body()
            val paragraphs = body.select("p").map { it.text().trim() }.filter { it.isNotEmpty() }
            val content = if (paragraphs.isNotEmpty()) paragraphs.joinToString("\n") else body.text()
            if (content.isNotBlank()) {
                chapters.add(chapterTitle to content)
                idx++
            }
        }
        if (chapters.isEmpty()) throw Exception("EPUB 未解析到有效章节")
        return ParsedBook(title, chapters)
    }
}
