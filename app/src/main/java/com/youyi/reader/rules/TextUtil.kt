package com.youyi.reader.rules

/**
 * 文本归一化与章节序号工具。
 *
 * 统一放在这里，避免 ReaderActivity / ImportLocalActivity 各写一份导致判定口径漂移
 * （换源对齐、书签重映射、导入查重都依赖同一套归一化规则）。
 */
object TextUtil {

    private val PUNCT = Regex("[\\s《》【】()（）:：·,，。.!！?？\\-—_]")
    private val CHAPTER_NO = Regex("第\\s*([0-9零一二三四五六七八九十百千万两]+)\\s*[章回节]")

    /** 书名/章节名归一化：去空白与书名号、括号、标点后转小写 */
    fun norm(s: String): String = s.replace(PUNCT, "").lowercase()

    /** 提取章节序号：支持「第1章 / 第一章 / 第十二回」，无序号返回 null */
    fun chapterNo(title: String): Int? {
        val m = CHAPTER_NO.find(title) ?: return null
        val raw = m.groupValues[1]
        return raw.toIntOrNull() ?: cnToInt(raw)
    }

    /** 中文数字转整数（零一二两三四五六七八九十百千万），解析失败返回 null */
    fun cnToInt(s: String): Int? {
        val digit = mapOf(
            '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        val unit = mapOf('十' to 10, '百' to 100, '千' to 1000)
        var result = 0
        var current = 0
        for (ch in s) {
            when {
                digit.containsKey(ch) -> current = digit[ch]!!
                unit.containsKey(ch) -> {
                    result += (if (current == 0) 1 else current) * unit[ch]!!
                    current = 0
                }
                ch == '万' -> {
                    result = (result + current) * 10000
                    current = 0
                }
                else -> return null
            }
        }
        return result + current
    }

    /** 编辑距离（滚动数组，O(n·m) 时间、O(m) 空间） */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.length]
    }

    /**
     * 换源书名匹配等级：
     * - 2：归一化后完全相等
     * - 1：编辑距离很近（≤2 字或 ≤20%），且双方都有作者时作者必须一致 → 需用户二次确认
     * - 0：不匹配，直接放弃换源
     */
    fun titleMatchLevel(curTitle: String, curAuthor: String, newTitle: String, newAuthor: String): Int {
        val a = norm(curTitle)
        val b = norm(newTitle)
        if (a.isEmpty() || b.isEmpty()) return 0
        if (a == b) return 2
        val dist = levenshtein(a, b)
        val maxLen = maxOf(a.length, b.length)
        val close = dist <= 2 || dist.toFloat() / maxLen <= 0.2f
        if (!close) return 0
        val ca = norm(curAuthor)
        val cb = norm(newAuthor)
        if (ca.isNotEmpty() && cb.isNotEmpty() && ca != cb) return 0
        return 1
    }
}
