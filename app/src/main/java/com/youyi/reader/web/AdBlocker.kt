package com.youyi.reader.web

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * 网页模式广告拦截器（参考 EasyList / 浏览器拦截规则的思路，按本 App 场景收敛）：
 *
 * 两道闸门，互不越界：
 * 1. 主文档（isForMainFrame=true，即用户正在看的正文页本身）永不拦截 ——
 *    保证"原阅读网页"一定加载，绝不误伤。
 * 2. 子资源（广告脚本/统计/浮层 iframe/弹窗素材）命中规则才拦截：
 *    a. 广告与统计域名后缀黑名单（doubleclick、googlesyndication、百度联盟、
 *       阿里妈妈 tanx、cnzz/51.la 统计等小说站常见投放方）；
 *    b. 广告特征路径关键词（/ads/、/advert、/popup、/float 等），
 *       关键词均不含小说站正文路径形态（/书号/章节号.html），不会误拦章节内容。
 *
 * 白名单：用户可对某个站点一键关闭拦截（误拦时能自救），按 host 持久化。
 */
object AdBlocker {

    private const val PREF = "adblock_settings"
    private const val KEY_WHITELIST = "whitelist_hosts"

    private fun sp(context: Context) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 白名单域名集合（用户关闭拦截的站点） */
    fun whitelist(context: Context): Set<String> =
        sp(context).getStringSet(KEY_WHITELIST, emptySet()) ?: emptySet()

    fun isWhitelisted(context: Context, host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val h = host.lowercase()
        return whitelist(context).any { h == it || h.endsWith(".$it") }
    }

    /** 把站点加入白名单（此后该站不再拦截） */
    fun addWhitelist(context: Context, host: String) {
        if (host.isBlank()) return
        val set = whitelist(context).toMutableSet()
        set += host.lowercase()
        sp(context).edit().putStringSet(KEY_WHITELIST, set).apply()
    }

    fun removeWhitelist(context: Context, host: String) {
        val set = whitelist(context).toMutableSet()
        set -= host.lowercase()
        sp(context).edit().putStringSet(KEY_WHITELIST, set).apply()
    }

    /** 广告/统计域名后缀黑名单（host 等于或以 ".后缀" 结尾即命中） */
    private val blockedHostSuffixes = listOf(
        // Google 系广告与统计
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "googletagmanager.com", "adservice.google.com",
        // 百度联盟广告与统计（小说站最常见的投放方）
        "cpro.baidustatic.com", "pos.baidu.com", "cbjs.baidu.com",
        "eclick.baidu.com", "afd.baidu.com", "hm.baidu.com", "ubmcmm.baidustatic.com",
        // 阿里妈妈 / TanX
        "tanx.com", "tanxcdn.cn", "alimama.com", "mmstat.com",
        // 海外弹窗/插页广告网络
        "adnxs.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "exosrv.com", "popads.net", "popcash.net", "adsterra.com",
        // 第三方流量统计（非广告但无阅读价值，拦截省电省流量）
        "cnzz.com", "51.la", "umeng.com"
    )

    /**
     * 广告特征路径关键词（对任意域名的子资源生效）。
     * 注意：只收录广告物料特征，不收录 "ad.js"/"load.js" 这类会误撞正常文件的短词。
     */
    private val blockedPathKeywords = listOf(
        "/ads/", "/ads.", "_ads.", "/adv/", "/advert", "advertisement",
        "/popup", "popunder", "/float", "/banner.", "/spread/",
        "/cpc.", "/cpm.", "/bdad", "adshow", "adsbox", "ad_frame"
    )

    /**
     * @param url 请求地址
     * @param isMainFrame 是否为主文档（true=用户打开的页面本身，必须放行）
     */
    fun isBlocked(context: Context, url: String, isMainFrame: Boolean): Boolean {
        if (isMainFrame) return false // 铁律：主文档永不拦截
        val host = Uri.parse(url).host?.lowercase() ?: return false
        // 用户白名单：误拦时可自救
        if (isWhitelisted(context, host)) return false
        if (blockedHostSuffixes.any { host == it || host.endsWith(".$it") }) return true
        val lower = url.lowercase()
        return blockedPathKeywords.any { lower.contains(it) }
    }

    /** 被拦截请求返回空响应，页面照常渲染但广告内容为空 */
    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
}
