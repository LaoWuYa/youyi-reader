package com.youyi.reader.data

import androidx.room.withTransaction
import com.youyi.reader.rules.TextUtil
import com.youyi.reader.rules.UrlUtil
import kotlinx.coroutines.flow.Flow

/**
 * 阅读数据仓库：所有"结构性写库"集中在这里，UI 只读结果。
 *
 * 解决的历史问题：
 * 1. 章节正文按 (bookId, idx) 写库，与换源/目录同步重排 idx 并发时正文错位
 *    → 统一改为按主键 id 写并校验 URL（saveChapterContent）。
 * 2. 事务内直接刷新 UI 内存态，事务回滚后内存与数据库不一致
 *    → 仓库只返回结果，内存态由调用方在事务成功后重建。
 * 3. 章节归属来源靠书籍 URL 推断
 *    → Chapter.sourceHost 显式记录，插入/更新时自动写入。
 */
class ReaderRepository(private val db: AppDatabase) {

    private val chapterDao get() = db.chapterDao()
    private val bookDao get() = db.bookDao()
    private val bookmarkDao get() = db.bookmarkDao()
    private val switchLogDao get() = db.switchLogDao()

    fun chaptersFlow(bookId: Long): Flow<List<Chapter>> = chapterDao.chaptersOf(bookId)

    suspend fun chapters(bookId: Long): List<Chapter> = chapterDao.chaptersOfOnce(bookId)

    suspend fun book(bookId: Long): Book? = bookDao.byId(bookId)

    /**
     * 写入章节正文。返回 true 表示写入成功；
     * 返回 false 表示该章节已被换源/同步改动（id 不存在或 URL 已变），调用方应放弃本次写入。
     */
    suspend fun saveChapterContent(chapter: Chapter, content: String): Boolean =
        chapterDao.saveContentById(chapter.id, chapter.url, content) > 0

    suspend fun updateProgress(bookId: Long, chapterIndex: Int, permille: Int) {
        bookDao.updateProgressPermille(bookId, chapterIndex, permille, System.currentTimeMillis())
    }

    /** 删除书籍：章节、书签、换源日志、书籍本体在同一事务内清理干净 */
    suspend fun deleteBook(bookId: Long) {
        db.withTransaction {
            chapterDao.deleteOfBook(bookId)
            bookmarkDao.deleteOfBook(bookId)
            switchLogDao.deleteOfBook(bookId)
            bookDao.byId(bookId)?.let { bookDao.delete(it) }
        }
    }

    /**
     * 目录同步（按 URL 对齐，站点中途加/减章也不会错位或丢已下载内容）：
     * 1. 整书 idx 临时置为 -id，消除唯一索引碰撞窗口；
     * 2. URL 匹配上的旧行更新 title/idx/sourceHost（已下载内容保留）；
     * 3. 新章插入；4. 已下架且未下载的行删除，已下载的下架章挪到目录末尾保内容。
     */
    suspend fun syncToc(bookId: Long, toc: List<Pair<String, String>>) {
        val existing = chapterDao.chaptersOfOnce(bookId)
        if (existing.isEmpty()) {
            chapterDao.insertAll(
                toc.mapIndexed { i, p ->
                    Chapter(bookId = bookId, idx = i, title = p.first, url = p.second, sourceHost = hostOf(p.second))
                }
            )
            return
        }
        db.withTransaction {
            chapterDao.detachIdx(bookId)
            val byUrl = existing.associateBy { it.url }
            val matched = mutableSetOf<Long>()
            val updates = mutableListOf<Chapter>()
            val inserts = mutableListOf<Chapter>()
            toc.forEachIndexed { i, pair ->
                val old = byUrl[pair.second]
                if (old != null) {
                    matched += old.id
                    // detachIdx 后所有旧行 idx 均为 -id，必须逐行落回最终 idx（同时更新标题与来源域名）
                    updates += old.copy(idx = i, title = pair.first, sourceHost = hostOf(pair.second))
                } else {
                    inserts += Chapter(
                        bookId = bookId, idx = i, title = pair.first,
                        url = pair.second, sourceHost = hostOf(pair.second)
                    )
                }
            }
            val stale = existing.filter { it.id !in matched }
            val staleDeleteIds = stale.filter { !it.downloaded }.map { it.id }
            val staleKept = stale.filter { it.downloaded }
            if (updates.isNotEmpty()) chapterDao.updateAll(updates)
            if (inserts.isNotEmpty()) chapterDao.insertAll(inserts)
            if (staleDeleteIds.isNotEmpty()) chapterDao.deleteByIds(bookId, staleDeleteIds)
            staleKept.forEachIndexed { k, ch ->
                val keptTitle = if (ch.title.endsWith("（已下架）")) ch.title else ch.title + "（已下架）"
                chapterDao.updateAll(listOf(ch.copy(idx = toc.size + k, title = keptTitle)))
            }
        }
    }

    /**
     * 换源目录合并（按「标题 → 章节号」对齐，零删除原则）：
     * - 可对齐章节：url 指向新源；keepLocal=true 保留已下载正文，false 则清缓存改用新源抓取
     * - 新源独有章节：插入
     * - 旧源独有章节：已下载的保留到目录末尾并标注「旧源缓存」，未下载的才丢弃
     *
     * @return 实际对齐的章节数（用于提示文案与校验）
     */
    suspend fun mergeChaptersByTitle(
        bookId: Long,
        old: List<Chapter>,
        newToc: List<Pair<String, String>>,
        keepLocal: Boolean
    ): Int {
        var matchedCount = 0
        db.withTransaction {
            chapterDao.detachIdx(bookId) // 先全部置 -id，消除 (bookId, idx) 唯一索引碰撞
            val byTitle = old.groupBy { TextUtil.norm(it.title) }
            val byNo = old.mapNotNull { ch -> TextUtil.chapterNo(ch.title)?.let { it to ch } }
                .groupBy({ it.first }, { it.second })
            val used = mutableSetOf<Long>()
            val updates = mutableListOf<Chapter>()
            val inserts = mutableListOf<Chapter>()
            newToc.forEachIndexed { i, pair ->
                val cand = pickOld(byTitle, byNo, used, pair.first)
                if (cand != null) {
                    matchedCount++
                    val host = hostOf(pair.second)
                    updates += if (keepLocal) {
                        cand.copy(idx = i, title = pair.first, url = pair.second, sourceHost = host)
                    } else {
                        cand.copy(
                            idx = i, title = pair.first, url = pair.second, sourceHost = host,
                            content = "", downloaded = false
                        )
                    }
                } else {
                    inserts += Chapter(
                        bookId = bookId, idx = i, title = pair.first,
                        url = pair.second, sourceHost = hostOf(pair.second)
                    )
                }
            }
            if (updates.isNotEmpty()) chapterDao.updateAll(updates)
            if (inserts.isNotEmpty()) chapterDao.insertAll(inserts)
            val stale = old.filter { it.id !in used }
            val staleDeleteIds = stale.filter { !it.downloaded }.map { it.id }
            if (staleDeleteIds.isNotEmpty()) chapterDao.deleteByIds(bookId, staleDeleteIds)
            stale.filter { it.downloaded }.forEachIndexed { k, ch ->
                val t = if (ch.title.endsWith("（旧源缓存）")) ch.title else ch.title + "（旧源缓存）"
                chapterDao.updateAll(listOf(ch.copy(idx = newToc.size + k, title = t)))
            }
        }
        return matchedCount
    }

    /** 换源合并预演结果（不写库），用于确认弹窗的统计，保证数字与实际合并一致 */
    data class MergePreview(val matched: Int, val newOnly: Int, val oldOnlyDownloaded: Int)

    /** 预演换源合并：用与实际合并完全相同的匹配器计算统计，不写库 */
    fun previewMerge(old: List<Chapter>, newToc: List<Pair<String, String>>): MergePreview {
        val byTitle = old.groupBy { TextUtil.norm(it.title) }
        val byNo = old.mapNotNull { ch -> TextUtil.chapterNo(ch.title)?.let { it to ch } }
            .groupBy({ it.first }, { it.second })
        val used = mutableSetOf<Long>()
        var matched = 0
        newToc.forEach { p -> if (pickOld(byTitle, byNo, used, p.first) != null) matched++ }
        return MergePreview(
            matched = matched,
            newOnly = newToc.size - matched,
            oldOnlyDownloaded = old.count { it.id !in used && it.downloaded }
        )
    }

    /** 换源后按标题/章节号重映射书签，避免书签跳到错误章节 */
    suspend fun remapBookmarks(bookId: Long, chapters: List<Chapter>) {
        val bms = bookmarkDao.byBook(bookId)
        if (bms.isEmpty()) return
        db.withTransaction {
            bms.forEach { bm ->
                val hit = chapters.indexOfFirst { TextUtil.norm(it.title) == TextUtil.norm(bm.chapterTitle) }
                    .let { t ->
                        if (t >= 0) t
                        else {
                            val no = TextUtil.chapterNo(bm.chapterTitle)
                            if (no != null) chapters.indexOfFirst { TextUtil.chapterNo(it.title) == no } else -1
                        }
                    }
                if (hit >= 0 && hit != bm.chapterIndex) {
                    bookmarkDao.update(bm.copy(chapterIndex = hit))
                }
            }
        }
    }

    /**
     * 跨源章节对齐：先按归一化标题，再按章节序号
     * （解决「第一章」vs「第1章」被判为不同章，导致目录重复、已下载正文全部挂尾）。
     * 命中即标记已用，避免一条旧章被配对两次。
     */
    private fun pickOld(
        byTitle: Map<String, List<Chapter>>,
        byNo: Map<Int, List<Chapter>>,
        used: MutableSet<Long>,
        title: String
    ): Chapter? {
        val cand = byTitle[TextUtil.norm(title)]?.firstOrNull { it.id !in used }
            ?: TextUtil.chapterNo(title)?.let { no -> byNo[no]?.firstOrNull { it.id !in used } }
        if (cand != null) used += cand.id
        return cand
    }

    private fun hostOf(url: String): String = UrlUtil.hostOf(url) ?: ""
}
