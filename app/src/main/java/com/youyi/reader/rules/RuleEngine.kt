package com.youyi.reader.rules

import android.content.Context
import org.json.JSONArray

data class SiteRule(
    val name: String,
    val hosts: List<String>,
    val bookUrlPattern: Regex,
    val chapterUrlPattern: Regex,
    val chapterListSelector: String,
    val contentSelector: String,
    val bookTitleSelector: String,
    val nextPageContains: String,
    /** 搜索 URL 模板，支持 {host}（来源网址域名）与 {keyword}（URL 编码后的书名）；为空表示该源不支持换源 */
    val searchUrl: String = "",
    /** 书籍详情页上的作者元素选择器；为空则不抓作者 */
    val authorSelector: String = "",
    /**
     * 同章分页 URL 形态（正则，命中即视为本章分页，如 `-_\\d+\\.html$`）。
     * 为空时使用通用判定（同域 + 同书籍目录 + 章节 id 前缀相同）。
     */
    val chapterPagePattern: String = "",
    /**
     * 书籍页查询串是否只是统计参数（true 时规范化会丢弃查询串）。
     * 默认 false：保留查询串，避免把 `?id=1` 与 `?id=2` 两本书合并成同一本。
     */
    val stripBookUrlQuery: Boolean = false
) {
    /** 该来源是否具备换源能力（显式能力声明，供 UI 判断与提示） */
    val supportsSearch: Boolean get() = searchUrl.isNotBlank()
}

object RuleEngine {
    @Volatile private var rules: List<SiteRule>? = null

    fun load(context: Context): List<SiteRule> {
        rules?.let { return it }
        val json = context.assets.open("site_rules.json").bufferedReader().use { it.readText() }
        val arr = JSONArray(json)
        val list = mutableListOf<SiteRule>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val hostsArr = o.getJSONArray("hosts")
            val hosts = mutableListOf<String>()
            for (j in 0 until hostsArr.length()) hosts.add(hostsArr.getString(j))
            list.add(
                SiteRule(
                    name = o.getString("name"),
                    hosts = hosts,
                    bookUrlPattern = Regex(o.getString("bookUrlPattern")),
                    chapterUrlPattern = Regex(o.getString("chapterUrlPattern")),
                    chapterListSelector = o.getString("chapterListSelector"),
                    contentSelector = o.getString("contentSelector"),
                    bookTitleSelector = o.getString("bookTitleSelector"),
                    nextPageContains = o.getString("nextPageContains"),
                    searchUrl = o.optString("searchUrl", ""),
                    authorSelector = o.optString("authorSelector", ""),
                    chapterPagePattern = o.optString("chapterPagePattern", ""),
                    stripBookUrlQuery = o.optBoolean("stripBookUrlQuery", false)
                )
            )
        }
        rules = list
        return list
    }

    fun match(context: Context, url: String): SiteRule? {
        val host = UrlUtil.hostOf(url) ?: return null
        return load(context).firstOrNull { rule ->
            rule.hosts.any { UrlUtil.hostMatches(host, it) }
        }
    }

    /**
     * 返回该 URL 命中的白名单域名（用于拼搜索 URL）。
     * 只从规则白名单里取值，绝不直接使用用户输入的 host，
     * 避免来源里填入 `sudugu.cc.evil.com` 之类域名时把请求打到第三方站点。
     */
    fun matchedHost(rule: SiteRule, url: String): String? {
        val host = UrlUtil.hostOf(url) ?: return null
        return rule.hosts.firstOrNull { UrlUtil.hostMatches(host, it) }
    }

    /**
     * 可阅读匹配：host 命中且 URL 形态是书籍页或章节页才返回规则。
     * 站内首页/排行榜等页面返回 null，调用方应降级 WebView，避免进阅读器后"目录为空"。
     */
    fun matchReadable(context: Context, url: String): SiteRule? {
        val rule = match(context, url) ?: return null
        return if (rule.bookUrlPattern.matches(url) || rule.chapterUrlPattern.matches(url)) rule else null
    }
}
