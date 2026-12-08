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
    val nextPageContains: String
)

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
                    nextPageContains = o.getString("nextPageContains")
                )
            )
        }
        rules = list
        return list
    }

    fun match(context: Context, url: String): SiteRule? {
        return load(context).firstOrNull { rule -> rule.hosts.any { url.contains(it) } }
    }
}
