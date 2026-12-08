package com.youyi.reader.rules

import android.net.Uri

/**
 * URL 规范化与域名判断工具。
 *
 * 解决两类问题：
 * 1. 域名匹配不能用 `url.contains(host)`——`sudugu.cc.evil.com`、`x-sudugu.cc` 都会误命中；
 *    必须解析出 host 后做"相等或子域名"判断。
 * 2. 书籍页 URL 形态不统一（`/1933/`、`/1933`、`/1933/#dir`）会被当成不同的书，
 *    导致书架重复、byUrl 去重失效；统一规范化后再比较与存储。
 */
object UrlUtil {

    /** 解析出小写 host；无法解析返回 null */
    fun hostOf(url: String): String? = try {
        Uri.parse(url.trim()).host?.lowercase()
    } catch (e: Exception) {
        null
    }

    /** host 精确等于白名单项，或为该白名单项的子域名 */
    fun hostMatches(host: String?, whitelistEntry: String): Boolean {
        if (host.isNullOrEmpty()) return false
        val w = whitelistEntry.trim().lowercase()
        if (w.isEmpty()) return false
        return host == w || host.endsWith(".$w")
    }

    /**
     * 书籍页 URL 规范化：
     * - 协议与域名统一小写（缺省协议按 https 处理）
     * - 去掉锚点（#dir）与结尾斜杠
     * - 查询串默认保留（很多站点靠 `?id=123` 区分书籍，丢掉会把不同的书合并成同一本）；
     *   仅当规则显式声明 stripBookUrlQuery=true（查询串只是统计参数）时才丢弃。
     * 无法解析时原样返回，避免误改。
     */
    fun normalizeBookUrl(url: String, stripQuery: Boolean = false): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return trimmed
        val uri = try {
            Uri.parse(trimmed)
        } catch (e: Exception) {
            return trimmed
        }
        val host = uri.host?.lowercase() ?: return trimmed
        val scheme = (uri.scheme ?: "https").lowercase()
        val path = (uri.path ?: "").trimEnd('/')
        val query = if (stripQuery) "" else (uri.query?.let { "?$it" } ?: "")
        return "$scheme://$host$path$query"
    }
}
