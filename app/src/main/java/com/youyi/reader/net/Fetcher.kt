package com.youyi.reader.net

import com.youyi.reader.rules.SiteRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.mozilla.universalchardet.UniversalDetector
import java.util.concurrent.TimeUnit

object Fetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun fetch(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
            val body = resp.body ?: throw Exception("空响应")
            val bytes = body.bytes()
            val headerCharset = body.contentType()?.charset()?.name()
            if (headerCharset != null) {
                try { return String(bytes, charset(headerCharset)) } catch (_: Exception) {}
            }
            val head = String(bytes.copyOfRange(0, minOf(bytes.size, 4096)), Charsets.ISO_8859_1)
            val meta = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(head)
            if (meta != null) {
                val cs = meta.groupValues[1]
                try { return String(bytes, charset(cs)) } catch (_: Exception) {}
            }
            val detector = UniversalDetector(null)
            detector.handleData(bytes, 0, bytes.size)
            detector.dataEnd()
            val detected = detector.detectedCharset
            detector.reset()
            return if (detected != null) {
                try { String(bytes, charset(detected)) } catch (_: Exception) { String(bytes, Charsets.UTF_8) }
            } else {
                String(bytes, Charsets.UTF_8)
            }
        }
    }

    suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) { fetch(url) }

    suspend fun fetchBookInfo(url: String, rule: SiteRule): Pair<String, List<Pair<String, String>>> =
        withContext(Dispatchers.IO) {
            val html = fetch(url)
            val doc = Jsoup.parse(html, url)
            val title = doc.select(rule.bookTitleSelector).first()?.text()?.trim()
                ?: doc.title().substringBefore("-").trim()
            val chapters = doc.select(rule.chapterListSelector)
                .mapNotNull { a ->
                    val href = a.attr("abs:href")
                    val name = a.text().trim()
                    if (href.isNotEmpty() && name.isNotEmpty()) name to href else null
                }
                .distinctBy { it.second }
            title to chapters
        }

    suspend fun fetchChapter(url: String, rule: SiteRule): String = withContext(Dispatchers.IO) {
        val paragraphs = mutableListOf<String>()
        var pageUrl: String? = url
        var pageCount = 0
        val visited = mutableSetOf<String>()
        while (pageUrl != null && pageCount < 30 && visited.add(pageUrl)) {
            val html = fetch(pageUrl)
            val doc = Jsoup.parse(html, pageUrl)
            val content = doc.select(rule.contentSelector).first()
                ?: throw Exception("未找到正文容器，站点结构可能已变化")
            val ps = content.select("p")
            if (ps.isNotEmpty()) {
                ps.forEach { p ->
                    val t = p.text().trim()
                    if (t.isNotEmpty()) paragraphs.add(t)
                }
            } else {
                val t = content.text().trim()
                if (t.isNotEmpty()) paragraphs.add(t)
            }
            val next = doc.select("a").firstOrNull { it.text().trim() == rule.nextPageContains }
            pageUrl = next?.attr("abs:href")?.takeIf { it.isNotEmpty() }
            pageCount++
        }
        paragraphs.joinToString("\n")
    }
}
