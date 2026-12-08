package com.youyi.reader.net

import android.net.Uri
import com.youyi.reader.rules.RuleEngine
import com.youyi.reader.rules.SiteRule
import com.youyi.reader.rules.UrlUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.mozilla.universalchardet.UniversalDetector
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** 书籍详情页抓取结果（换源校验的依据） */
data class BookInfo(val title: String, val author: String, val chapters: List<Pair<String, String>>)

/** 搜索候选（书名 + 书籍页地址） */
data class BookCandidate(val title: String, val url: String)

/**
 * 搜索结果：
 * - direct != null：站点在唯一命中时直接跳到书籍详情页（杰奇 CMS 常见行为）
 * - list：多结果列表页里筛出的候选
 */
data class SearchResult(val direct: BookCandidate?, val list: List<BookCandidate>)

object Fetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private data class RawResp(val bytes: ByteArray, val finalUrl: String, val headerCharset: String?)

    private fun fetchRaw(url: String): RawResp {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
            val body = resp.body ?: throw Exception("空响应")
            return RawResp(body.bytes(), resp.request.url.toString(), body.contentType()?.charset()?.name())
        }
    }

    /** 三级编码识别：响应头 → meta 声明 → juniversalchardet 嗅探 */
    private fun decode(raw: RawResp): String {
        val bytes = raw.bytes
        val headerCharset = raw.headerCharset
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

    private fun fetch(url: String): String = decode(fetchRaw(url))

    suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) { fetch(url) }

    suspend fun fetchBookInfo(url: String, rule: SiteRule): BookInfo =
        withContext(Dispatchers.IO) {
            val html = fetch(url)
            val doc = Jsoup.parse(html, url)
            val title = doc.select(rule.bookTitleSelector).first()?.text()?.trim()
                ?: doc.title().substringBefore("-").trim()
            val author = if (rule.authorSelector.isBlank()) "" else
                doc.select(rule.authorSelector).first()?.text()?.trim()
                    ?.replace("作者：", "")?.replace("作者:", "")?.trim() ?: ""
            val chapters = doc.select(rule.chapterListSelector)
                .mapNotNull { a ->
                    val href = a.attr("abs:href")
                    val name = a.text().trim()
                    if (href.isNotEmpty() && name.isNotEmpty()) name to href else null
                }
                .distinctBy { it.second }
            BookInfo(title, author, chapters)
        }

    /**
     * 按书名在目标来源搜索。两种站点行为都兼容：
     * 1. 搜索页直接跳转书籍详情页（唯一命中）→ direct
     * 2. 搜索结果是列表页 → 用规则里的 bookUrlPattern 从全页链接筛出书籍页候选，
     *    不依赖任何未经验证的 class 选择器，站点改版也不易失效
     */
    suspend fun search(rule: SiteRule, keyword: String, sourceUrl: String): SearchResult =
        withContext(Dispatchers.IO) {
            if (rule.searchUrl.isBlank()) throw Exception("该来源未配置搜索规则（searchUrl）")
            // host 只取规则白名单里的条目，不直接用用户输入的域名拼请求
            val host = RuleEngine.matchedHost(rule, sourceUrl)
                ?: throw Exception("来源域名不在该规则的白名单内")
            val target = rule.searchUrl
                .replace("{host}", host)
                .replace("{keyword}", URLEncoder.encode(keyword, "UTF-8"))
            val raw = fetchRaw(target)
            val doc = Jsoup.parse(decode(raw), raw.finalUrl)
            // 唯一命中时站点常直接跳详情页：目录容器出现多条章节链接即视为详情页。
            // 不强制要求 finalUrl 匹配 bookUrlPattern（详情页 URL 可能带 #dir 锚点或参数）。
            val tocHits = doc.select(rule.chapterListSelector).size
            if (tocHits >= 3 || (tocHits > 0 && rule.bookUrlPattern.matches(raw.finalUrl))) {
                val title = doc.select(rule.bookTitleSelector).first()?.text()?.trim()
                if (!title.isNullOrBlank()) {
                    // 保留站点原始 URL 用于抓取；规范化只在存储/比较时做
                    return@withContext SearchResult(BookCandidate(title, raw.finalUrl), emptyList())
                }
            }
            val list = doc.select("a[href]")
                .mapNotNull { a ->
                    val abs = a.attr("abs:href")
                    val text = a.text().trim()
                    if (text.isEmpty() || !rule.bookUrlPattern.matches(abs)) null
                    else BookCandidate(text, abs)
                }
                // 同一本书可能同时出现 /1933/ 与 /1933 两种链接，按规范化结果去重
                .distinctBy { UrlUtil.normalizeBookUrl(it.url) }
            SearchResult(null, list)
        }

    /**
     * 判断"下一页"是否属于当前章节的分页。
     *
     * 站点末页的"下一页"常常直接指向下一章，若不校验就会把下一章正文拼进本章。
     * 判定优先级：
     * 1. 规则显式声明了 chapterPagePattern → 命中该正则且同域同书籍目录即视为分页；
     * 2. 否则用通用判定：同域 + 位于当前书籍目录之下 + 章节 id 前缀相同
     *    （兼容 `4424828-2.html`、`4424828_2.html`、`/1933/4424828/2.html` 等形态）。
     * 章节 id 无法提取时，退化为"文件名以当前页文件名开头且更长"（追加后缀形态）。
     */
    private fun isSameChapterPage(currentUrl: String, nextUrl: String, rule: SiteRule): Boolean {
        val cur = try { Uri.parse(currentUrl) } catch (e: Exception) { return false }
        val nxt = try { Uri.parse(nextUrl) } catch (e: Exception) { return false }
        if (!cur.host.equals(nxt.host, ignoreCase = true)) return false
        val curPath = cur.path ?: return false
        val nxtPath = nxt.path ?: return false
        val curDir = curPath.substringBeforeLast('/', "")
        // 下一页必须位于同一书籍目录之下（允许更深一层，如 /1933/4424828/2.html）
        if (!nxtPath.startsWith("$curDir/")) return false

        if (rule.chapterPagePattern.isNotBlank()) {
            return try {
                Regex(rule.chapterPagePattern).containsMatchIn(nxtPath)
            } catch (e: Exception) {
                false
            }
        }

        val curBase = curPath.substringAfterLast('/').removeSuffix(".html")
        val nxtBase = nxtPath.substringAfterLast('/').removeSuffix(".html")
        if (curBase.isEmpty() || nxtBase.isEmpty()) return false
        if (curBase == nxtBase) return true

        val idRe = Regex("^(\\d+)")
        val curId = idRe.find(curBase)?.groupValues?.get(1)
        val nxtId = idRe.find(nxtBase)?.groupValues?.get(1)
        if (curId != null && nxtId != null) return curId == nxtId
        // 非数字 id：仅接受"在当前页文件名后追加后缀"的分页形态
        return nxtBase.startsWith(curBase) && nxtBase.length > curBase.length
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
            val nextUrl = next?.attr("abs:href")?.takeIf { it.isNotEmpty() }
            // 仅当"下一页"确属本章分页时才继续，跨章链接立即停止，避免把下一章拼进本章
            pageUrl = if (nextUrl != null && isSameChapterPage(pageUrl, nextUrl, rule)) nextUrl else null
            pageCount++
        }
        paragraphs.joinToString("\n")
    }
}
