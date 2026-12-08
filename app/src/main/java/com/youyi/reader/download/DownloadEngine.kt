package com.youyi.reader.download

import android.content.Context
import com.youyi.reader.App
import com.youyi.reader.net.Fetcher
import com.youyi.reader.rules.RuleEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

object DownloadEngine {

    enum class Status { RUNNING, PAUSED, DONE, PARTIAL, CANCELLED }

    data class Task(
        val bookId: Long,
        val title: String,
        val fromIdx: Int,
        val toIdx: Int,
        var done: Int = 0,
        var failed: Int = 0,
        var total: Int = 0,
        var status: Status = Status.RUNNING
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<Long, Job>()
    private val semaphore = Semaphore(2) // 全局低并发，保护源站

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks

    @Synchronized
    private fun upsert(task: Task) {
        val list = _tasks.value.toMutableList()
        val idx = list.indexOfFirst { it.bookId == task.bookId }
        if (idx >= 0) list[idx] = task else list.add(0, task)
        _tasks.value = list
    }

    @Synchronized
    fun taskOf(bookId: Long): Task? = _tasks.value.firstOrNull { it.bookId == bookId }

    fun start(context: Context, bookId: Long, fromIdx: Int, toIdx: Int) {
        val app = context.applicationContext as App
        if (jobs[bookId]?.isActive == true) return
        val job = scope.launch {
            val book = app.db.bookDao().byId(bookId) ?: return@launch
            val chapters = app.db.chapterDao().chaptersOfOnce(bookId)
            val bookRule = RuleEngine.match(context, book.bookUrl)
            val range = chapters.filter { it.idx in fromIdx..toIdx && !it.downloaded }
            val task = Task(
                bookId = bookId, title = book.title,
                fromIdx = fromIdx, toIdx = toIdx,
                total = range.size, status = Status.RUNNING
            )
            upsert(task)

            for (chapter in range) {
                if (!isActive) break
                while (task.status == Status.PAUSED && isActive) delay(300)
                if (task.status == Status.CANCELLED) break
                try {
                    // 按章节自身 URL 匹配规则：换源后目录里可能混有旧源章节，
                    // 统一用书籍 bookUrl 的规则会抓错内容
                    val rule = RuleEngine.match(context, chapter.url) ?: bookRule
                        ?: throw Exception("该章节来源未配置抓取规则")
                    semaphore.withPermit {
                        val content = Fetcher.fetchChapter(chapter.url, rule)
                        // 正文写库按主键 id + URL 复核：换源/目录同步改动了该章节时返回 false，
                        // 绝不能把正文写到"同一序号的新章节"上（旧版按 idx 写会张冠李戴）
                        if (!app.repo.saveChapterContent(chapter, content)) {
                            throw Exception("章节已变化，跳过写入")
                        }
                    }
                    task.done++
                } catch (e: Exception) {
                    task.failed++
                }
                upsert(task)
                delay(400) // 间隔延时，礼貌抓取
            }
            if (task.status != Status.CANCELLED) {
                // 只有全部章节成功才算完成；存在失败或被跳过的章节时标为"部分完成"，可继续下载
                task.status = if (task.failed > 0 && task.done < task.total) Status.PARTIAL else Status.DONE
            }
            upsert(task)
        }
        jobs[bookId] = job
    }

    fun pause(bookId: Long) {
        taskOf(bookId)?.let { it.status = Status.PAUSED; upsert(it) }
    }

    fun resume(context: Context, bookId: Long) {
        val t = taskOf(bookId) ?: return
        t.status = Status.RUNNING
        upsert(t)
        if (jobs[bookId]?.isActive != true) {
            start(context, bookId, t.fromIdx, t.toIdx)
        }
    }

    fun cancel(bookId: Long) {
        taskOf(bookId)?.status = Status.CANCELLED
        jobs[bookId]?.cancel()
        jobs.remove(bookId)
        // 从记录列表移除（已下载章节数据保留在数据库，不受影响）
        synchronized(this) {
            _tasks.value = _tasks.value.filterNot { it.bookId == bookId }
        }
    }

    /**
     * 修复点：任务列表原为纯内存数据，进程重启后下载记录"丢失"。
     * 从数据库重建已完成记录：凡是有已下载章节的书，都补一条 DONE 记录。
     * 已存在 DONE 记录的，同步刷新其章节统计（换源清缓存/继续下载后数量会变）。
     */
    suspend fun rebuildFromDb(context: Context) {
        val app = context.applicationContext as App
        val books = app.db.bookDao().allOnce()
        for (b in books) {
            // 本地导入书不算"下载记录"，跳过，避免刷屏
            if (b.isLocal) continue
            val chapters = app.db.chapterDao().chaptersOfOnce(b.id)
            val downloaded = chapters.count { it.downloaded }
            if (downloaded <= 0) continue
            val existing = taskOf(b.id)
            val complete = downloaded >= chapters.size
            val targetStatus = if (complete) Status.DONE else Status.PARTIAL
            if (existing != null) {
                // 正在进行中的任务不干预；已结束的同步最新统计与状态
                if (existing.status != Status.RUNNING && existing.status != Status.PAUSED) {
                    existing.done = downloaded
                    existing.total = chapters.size
                    existing.status = targetStatus
                    upsert(existing)
                }
                continue
            }
            upsert(
                Task(
                    bookId = b.id, title = b.title,
                    fromIdx = 0, toIdx = chapters.size - 1,
                    done = downloaded, total = chapters.size,
                    status = targetStatus
                )
            )
        }
    }
}
