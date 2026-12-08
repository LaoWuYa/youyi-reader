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

    enum class Status { RUNNING, PAUSED, DONE, CANCELLED }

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
            val rule = RuleEngine.match(context, book.bookUrl) ?: return@launch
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
                    semaphore.withPermit {
                        val content = Fetcher.fetchChapter(chapter.url, rule)
                        app.db.chapterDao().saveContent(bookId, chapter.idx, content)
                    }
                    task.done++
                } catch (e: Exception) {
                    task.failed++
                }
                upsert(task)
                delay(400) // 间隔延时，礼貌抓取
            }
            if (task.status != Status.CANCELLED) task.status = Status.DONE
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
        taskOf(bookId)?.let { it.status = Status.CANCELLED; upsert(it) }
        jobs[bookId]?.cancel()
        jobs.remove(bookId)
    }
}
