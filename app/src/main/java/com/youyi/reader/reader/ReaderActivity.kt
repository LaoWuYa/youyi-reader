package com.youyi.reader.reader

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Book
import com.youyi.reader.data.Bookmark
import com.youyi.reader.data.Chapter
import com.youyi.reader.data.SourceEntity
import com.youyi.reader.data.SwitchLog
import com.youyi.reader.databinding.ActivityReaderBinding
import com.youyi.reader.databinding.SheetReaderSettingsBinding
import com.youyi.reader.net.BookCandidate
import com.youyi.reader.net.BookInfo
import com.youyi.reader.net.Fetcher
import com.youyi.reader.rules.RuleEngine
import com.youyi.reader.rules.SiteRule
import com.youyi.reader.rules.TextUtil
import com.youyi.reader.rules.UrlUtil
import com.youyi.reader.toc.TocActivity
import com.youyi.reader.web.WebBrowseActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

class ReaderActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_BOOK_ID = "extra_book_id"
        const val EXTRA_CHAPTER_INDEX = "extra_chapter_index"
        const val EXTRA_PAGE_INDEX = "extra_page_index"
        /** 旧字段：书签跳转时携带创建时的翻页模式（位置语义已统一为千分比，保留兼容） */
        const val EXTRA_PAGE_MODE = "extra_page_mode"
        /** 书签/进度跳转时携带的章节内位置（千分比 0~1000），分页与滚动通用 */
        const val EXTRA_PERMILLE = "extra_permille"
        /** 布局未就绪时最多重试次数（超出后给出明确错误，避免无限 post 泄漏） */
        private const val MAX_RENDER_RETRY = 20
    }

    private lateinit var binding: ActivityReaderBinding
    private val db by lazy { (application as App).db }
    /** 数据仓库：结构性写库（目录同步/换源合并/正文写入/删书）统一走这里 */
    private val repo by lazy { (application as App).repo }
    private lateinit var pageAdapter: PageAdapter

    private var book: Book? = null
    private var chapters: List<Chapter> = emptyList()
    /** 已成功渲染的章节序号（提交式切换：加载失败时保持不变，正文区仍显示这一章） */
    private var currentChapterIndex = 0
    /** 分页模式的当前页（仅用于分页定位与进度显示） */
    private var currentPageIndex = 0
    private var chapterContent: String = ""
    private var openedByUrl: String? = null

    /** 章节加载请求序号：旧请求返回时若序号已过期则丢弃，防止连点换章时内容错章 */
    private var loadSeq = 0
    /** 渲染序号：异步分页返回主线程时若已过期则丢弃，防止旧视口结果覆盖新结果 */
    private var renderSeq = 0
    /** 布局未就绪时的重试次数（带上限，避免无限 post 造成泄漏） */
    private var renderRetry = 0
    /** 正在加载中的目标章节；内容到手并通过序号校验后才提交为 currentChapterIndex */
    private var pendingIndex = -1
    /** 待恢复的章节内位置（千分比 0~1000，-1 表示无）及其所属章节序号 */
    private var pendingPermille = -1
    private var pendingPermilleChapter = -1

    // ---------------- 全屏阅读状态 ----------------
    private var fullScreen = false
    private var insetTop = 0
    private var insetBottom = 0
    /** 上一次写入的安全区状态，用于避免重复 setPadding（值未变化时直接跳过） */
    private var lastSafeState: IntArray? = null
    /** 正文是否已就绪：未就绪时禁止任何重排，避免全屏恢复/工具栏切换渲染出空页并关掉加载态 */
    private var contentReady = false
    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideBarsRunnable = Runnable { setBarsVisible(false) }
    /**
     * 全屏时点击正文切换工具栏显隐；非全屏不拦截，原有操作不受影响。
     *
     * 必须在 onCreate 里创建：Activity 处于「实例化」阶段（Class.newInstance）时，
     * Context 尚未 attach，此时 new GestureDetector(this) 内部会调用 getResources()，
     * 在 Android 15 上直接抛 NullPointerException 导致「点开就闪退」。
     */
    private lateinit var tapDetector: GestureDetector

    private val tocLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val idx = result.data?.getIntExtra(EXTRA_CHAPTER_INDEX, currentChapterIndex) ?: currentChapterIndex
            loadChapter(idx)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 手势检测器必须在 Context attach 之后（onCreate）创建，否则实例化阶段会 NPE 闪退
        tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (fullScreen) toggleBars()
                return false
            }
        })

        pageAdapter = PageAdapter(this) { nextChapter() }
        binding.pagePager.adapter = pageAdapter
        binding.pagePager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPageIndex = position
                // 用户翻页后，待恢复位置已失效
                pendingPermille = -1
                pendingPermilleChapter = -1
                updateProgressText()
                saveProgress()
            }
        })

        binding.backBtn.setOnClickListener { finish() }
        binding.prevChapterBtn.setOnClickListener { prevChapter() }
        binding.nextChapterBtn.setOnClickListener { nextChapter() }
        binding.tocBtn.setOnClickListener { openToc() }
        binding.settingsBtn.setOnClickListener { showSettings() }
        binding.bookmarkBtn.setOnClickListener { addBookmark() }
        binding.menuBtn.setOnClickListener { showMenu() }
        binding.errorText.setOnClickListener { loadChapter(currentChapterIndex) }

        // 逐行滚动：绑定正文 TextView 作为行高来源，滚动时实时刷新进度并持久化位置
        binding.scrollModeView.lineSource = binding.scrollModeText
        binding.scrollModeView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (ReaderSettings.pageMode(this) == 3) {
                updateProgressText()
                saveProgress()
                updateFloatNextVisibility()
            }
        }
        // 滚动模式读到章末时的悬浮"下一章"入口（全屏下底栏隐藏也能换章）
        binding.nextChapterFloat.setOnClickListener { nextChapter() }

        // 全屏阅读：点击正文切换工具栏（返回 false 不拦截滑动/滚动）
        binding.pagePager.setOnTouchListener { _, e -> tapDetector.onTouchEvent(e); false }
        binding.scrollModeView.setOnTouchListener { _, e -> tapDetector.onTouchEvent(e); false }
        // 记录系统栏安全区，用于全屏下避开刘海与手势条
        ViewCompat.setOnApplyWindowInsetsListener(binding.readerRoot) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            insetTop = sys.top
            insetBottom = sys.bottom
            applySafeArea()
            insets
        }

        applyPageMode()
        applyThemeColors()
        // 恢复上次的全屏阅读状态（设置持久化）
        if (ReaderSettings.fullScreen(this)) enterFullScreen(silent = true)

        openedByUrl = intent.getStringExtra(EXTRA_URL)
        val bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L)
        when {
            bookId > 0 -> initByBookId(bookId)
            !openedByUrl.isNullOrBlank() -> initByUrl(openedByUrl!!)
            else -> { toast("缺少书籍参数"); finish() }
        }
    }

    private fun initByBookId(bookId: Long) {
        lifecycleScope.launch {
            try {
                book = repo.book(bookId)
                if (book == null) { toast("书籍不存在"); finish(); return@launch }
                binding.bookTitleText.text = book!!.title
                refreshChapters()
                val targetIdx = intent.getIntExtra(EXTRA_CHAPTER_INDEX, book!!.lastReadChapterIndex)
                    .coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
                // 位置语义统一为千分比：书签传入优先，否则用书籍进度；分页/滚动两种模式通用，
                // 彻底消除"页码被当成像素"的历史歧义
                pendingPermille = if (intent.hasExtra(EXTRA_PERMILLE))
                    intent.getIntExtra(EXTRA_PERMILLE, 0).coerceIn(0, 1000)
                else book!!.lastReadPermille.coerceIn(0, 1000)
                pendingPermilleChapter = targetIdx
                currentPageIndex = 0
                loadChapter(targetIdx, restorePosition = true)
            } catch (e: Exception) {
                // 兜底：任何异常都不允许把用户弹回桌面，改为页内错误提示
                showLoading(false)
                showError("打开书籍失败：${e.message}\n点按重试")
            }
        }
    }

    private fun initByUrl(url: String) {
        val rule = RuleEngine.match(this, url)
        if (rule == null) {
            startActivity(Intent(this, WebBrowseActivity::class.java).putExtra(WebBrowseActivity.EXTRA_URL, url))
            finish()
            return
        }
        showLoading(true)
        lifecycleScope.launch {
            try {
                val isChapterUrl = rule.chapterUrlPattern.matches(url)
                val rawBookUrl = if (isChapterUrl) {
                    val m = Regex("^(https?://[^/]+/\\d+/)").find(url)
                    m?.groupValues?.get(1) ?: url
                } else url
                // 统一规范化后再查重/入库，避免 /1933/ 与 /1933/#dir 被当成两本书；
                // 但抓取仍用站点原始 URL（部分 CMS 去掉尾斜杠会 404）。
                // 查询串默认保留，仅当规则声明 stripBookUrlQuery 时才丢弃。
                val bookUrl = UrlUtil.normalizeBookUrl(rawBookUrl, rule.stripBookUrlQuery)

                val info = Fetcher.fetchBookInfo(rawBookUrl, rule)
                val title = info.title
                val toc = info.chapters
                var b = db.bookDao().byUrl(bookUrl)
                if (b == null) {
                    val id = db.bookDao().insert(
                        Book(title = title, author = info.author, bookUrl = bookUrl, coverColor = pickCoverColor(title))
                    )
                    b = db.bookDao().byId(id)
                }
                val currentBook = b ?: run { toast("创建书籍失败"); finish(); return@launch }
                book = currentBook
                binding.bookTitleText.text = currentBook.title

                // 写目录：按 URL 对齐的增量同步，站点中途加/减章也不会错位或丢已下载内容
                if (toc.isNotEmpty()) {
                    repo.syncToc(currentBook.id, toc)
                }
                refreshChapters()

                var targetIdx = 0
                if (isChapterUrl) {
                    val found = chapters.indexOfFirst { url.startsWith(it.url.removeSuffix(".html")) }
                    targetIdx = if (found >= 0) found else 0
                }
                loadChapter(targetIdx)
            } catch (e: Exception) {
                showLoading(false)
                showError("加载失败：${e.message}\n点按重试")
            }
        }
    }

    private suspend fun refreshChapters() {
        book?.let { chapters = repo.chapters(it.id) }
    }

    /**
     * 加载章节（提交式切换）：
     * - 发起时只记录 pendingIndex，不改 currentChapterIndex；
     *   加载失败时正文区仍停留在上一章，章节序号与进度不被污染（修复"标题是第 N 章、正文是第 N-1 章"）。
     * - 内容到手并通过序号守卫后才提交 currentChapterIndex 并渲染。
     * - 正文写库按主键 id + URL 复核（仓库层），章节被换源改动时放弃写入。
     *
     * @param restorePosition true=恢复阅读进度/书签位置（千分比）；false=主动换章，回到章节开头
     */
    private fun loadChapter(idx: Int, restorePosition: Boolean = false) {
        val b = book ?: return
        if (chapters.isEmpty()) { showError("目录为空，请检查网络后重试"); return }
        if (idx < 0) { toast("已经是第一章"); return }
        if (idx >= chapters.size) { toast("已经是最新章节"); return }
        pendingIndex = idx
        if (!restorePosition) {
            // 主动换章：丢弃待恢复位置，回到章节开头
            pendingPermille = -1
            pendingPermilleChapter = -1
        }
        // 正文进入加载中：期间任何重排（全屏恢复、工具栏切换）都不允许渲染，
        // 否则会用空内容渲染出"本章无内容"并提前关掉加载圈
        contentReady = false
        showLoading(true)
        binding.errorText.visibility = View.GONE

        val seq = ++loadSeq
        lifecycleScope.launch {
            try {
                val chapter = chapters[idx]
                val content = if (chapter.downloaded && chapter.content.isNotBlank()) {
                    chapter.content
                } else {
                    // 按章节自身 URL 匹配规则：换源后「旧源缓存」章节的 URL 属于旧站，
                    // 用书籍当前 bookUrl 的规则去抓会抓错内容
                    val rule = RuleEngine.match(this@ReaderActivity, chapter.url)
                        ?: RuleEngine.match(this@ReaderActivity, b.bookUrl)
                        ?: throw Exception("该章节来源未配置抓取规则")
                    val fetched = Fetcher.fetchChapter(chapter.url, rule)
                    // 写库按主键 id + URL 复核：章节被换源/同步改动时返回 false，放弃写入
                    if (!repo.saveChapterContent(chapter, fetched)) {
                        throw Exception("章节列表已变化，请重新打开本章")
                    }
                    fetched
                }
                // 竞态守卫：期间用户又点了换章，本次结果直接丢弃
                if (seq != loadSeq) return@launch
                // 提交：内容到手才切换当前章节
                currentChapterIndex = idx
                pendingIndex = -1
                if (!restorePosition) currentPageIndex = 0
                chapterContent = content
                contentReady = true
                renderContent(restorePosition)
            } catch (e: Exception) {
                if (seq != loadSeq) return@launch
                pendingIndex = -1
                showLoading(false)
                val stayNote = if (contentReady) "当前显示的仍是上一章" else ""
                showError("章节加载失败：${e.message}\n$stayNote\n点按重试")
            }
        }
    }

    /**
     * 渲染入口：按当前翻页模式分流。
     * 修复点：旧版无论何种模式都测量 pagePager 的宽高，
     * 滚动模式下 pagePager 为 GONE（宽高=0）导致无限重试、正文永不显示。
     */
    private fun renderContent(restorePosition: Boolean = false) {
        // 未就绪守卫：正文还没拿到时一律不渲染。
        // 否则全屏恢复/工具栏切换触发的重排会生成空页、提前关闭加载态，
        // 甚至把已经渲染好的正文覆盖成"本章无内容"。
        if (!contentReady) return
        if (ReaderSettings.pageMode(this) == 3) {
            renderScrollContent(restorePosition)
            return
        }
        // 每次渲染分配新序号：异步分页返回时若序号已过期，说明期间又发生了重排
        // （工具栏显隐、全屏切换、设置变更），旧结果必须丢弃，否则会出现
        // "按旧视口分页"导致的页底裁切或整页留白
        val seq = ++renderSeq
        binding.pagePager.post {
            if (seq != renderSeq) return@post
            if (isFinishing || isDestroyed) return@post
            try {
                val metrics = resources.displayMetrics
                val marginPx = ReaderSettings.pageMargin(this) * metrics.density.toInt()
                // 扣除全屏安全区内边距，保证页底正文不被刘海/手势条裁切
                val width = binding.pagePager.width - binding.pagePager.paddingLeft -
                    binding.pagePager.paddingRight - marginPx * 2
                val height = binding.pagePager.height - binding.pagePager.paddingTop -
                    binding.pagePager.paddingBottom - marginPx * 2
                if (width <= 0 || height <= 0) { renderContentRetryLater(); return@post }

                lifecycleScope.launch(Dispatchers.Default) {
                    try {
                        val title = chapters.getOrNull(currentChapterIndex)?.title ?: ""
                        val pages = Paginator.paginate(
                            content = chapterContent,
                            chapterTitle = title,
                            contentWidthPx = width,
                            contentHeightPx = height,
                            fontSizePx = ReaderSettings.fontSize(this@ReaderActivity) * metrics.scaledDensity,
                            lineSpacingMult = ReaderSettings.lineSpacing(this@ReaderActivity),
                            paraSpacingPx = (ReaderSettings.paraSpacing(this@ReaderActivity) * metrics.density).toInt(),
                            includeTail = true
                        )
                        withContext(Dispatchers.Main) {
                            try {
                                // 序号守卫：分页期间若又触发重排，本次结果作废
                                if (seq != renderSeq) return@withContext
                                // 视口快照校验：分页所依据的宽高若已变化，结果与当前视口不匹配，同样作废
                                val curW = binding.pagePager.width - binding.pagePager.paddingLeft -
                                    binding.pagePager.paddingRight - marginPx * 2
                                val curH = binding.pagePager.height - binding.pagePager.paddingTop -
                                    binding.pagePager.paddingBottom - marginPx * 2
                                if (curW != width || curH != height) {
                                    renderContent(restorePosition)
                                    return@withContext
                                }
                                showLoading(false)
                                // 空页保护：pages 为空时 coerceIn(0, -1) 会抛异常导致闪退
                                if (pages.isEmpty()) {
                                    showError("本章暂无可显示内容\n点按重试")
                                    return@withContext
                                }
                                // 渲染成功：重置布局重试计数，避免多次异常累积后误报"布局未就绪"
                                renderRetry = 0
                                pageAdapter.applySettings()
                                pageAdapter.pages = pages
                                val last = pages.size - 1
                                // 位置恢复：千分比 → 页码（跨模式统一语义）
                                val target = if (restorePosition && pendingPermille >= 0 &&
                                    pendingPermilleChapter == currentChapterIndex
                                ) {
                                    val p = pendingPermille.coerceIn(0, 1000)
                                    pendingPermille = -1
                                    pendingPermilleChapter = -1
                                    (last * p / 1000).coerceIn(0, last)
                                } else {
                                    currentPageIndex.coerceIn(0, last)
                                }
                                currentPageIndex = target
                                binding.pagePager.setCurrentItem(target, false)
                                updateProgressText()
                                saveProgress()
                            } catch (e: Exception) {
                                showLoading(false)
                                showError("渲染失败：${e.message}\n点按重试")
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            showLoading(false)
                            showError("分页失败：${e.message}\n点按重试")
                        }
                    }
                }
            } catch (e: Exception) {
                showLoading(false)
                showError("渲染失败：${e.message}\n点按重试")
            }
        }
    }

    /** 滚动模式渲染：直接填充正文，不依赖分页与视图宽高测量，永不卡加载 */
    private fun renderScrollContent(restorePosition: Boolean) {
        try {
            val title = chapters.getOrNull(currentChapterIndex)?.title ?: ""
            val pair = ReaderSettings.bgColors(this, ReaderSettings.bgMode(this))
            binding.scrollModeText.text = title + "\n\n" + chapterContent
            binding.scrollModeText.textSize = ReaderSettings.fontSize(this).toFloat()
            binding.scrollModeText.setTextColor(pair.second)
            binding.scrollModeText.setLineSpacing(0f, ReaderSettings.lineSpacing(this))
            binding.scrollModeView.setBackgroundColor(pair.first)
            if (restorePosition && pendingPermille >= 0 && pendingPermilleChapter == currentChapterIndex) {
                // 位置恢复：千分比 → scrollY；等测量与布局完成后再跳转，否则会被当前可滚动范围截断
                val p = pendingPermille.coerceIn(0, 1000)
                pendingPermille = -1
                pendingPermilleChapter = -1
                binding.scrollModeView.doOnPreDraw {
                    val maxScroll = (binding.scrollModeText.height - binding.scrollModeView.height).coerceAtLeast(0)
                    binding.scrollModeView.scrollTo(0, maxScroll * p / 1000)
                }
            } else if (!restorePosition) {
                // 主动换章：回到章节开头
                binding.scrollModeView.scrollTo(0, 0)
            }
            // restorePosition 且无待恢复位置时：保持当前滚动位置不动（设置变更重渲染不打断阅读）
            showLoading(false)
            updateProgressText()
            saveProgress()
            binding.scrollModeView.post { updateFloatNextVisibility() }
        } catch (e: Exception) {
            // 兜底：渲染链路任何异常都转为页内提示，不再闪退
            showLoading(false)
            showError("渲染失败：${e.message}\n点按重试")
        }
    }

    /**
     * 布局未就绪时的重试：带次数上限与生命周期判断。
     * 旧版每 100ms 无限重试，Activity 销毁后仍持有 binding 引用，存在泄漏与崩溃风险。
     */
    private fun renderContentRetryLater() {
        if (isFinishing || isDestroyed) return
        if (renderRetry >= MAX_RENDER_RETRY) {
            renderRetry = 0
            showLoading(false)
            showError("页面布局未就绪，请退出后重新打开")
            return
        }
        renderRetry++
        binding.pagePager.postDelayed({ renderContent() }, 100)
    }

    private fun prevChapter() = loadChapter(currentChapterIndex - 1)
    private fun nextChapter() = loadChapter(currentChapterIndex + 1)

    /** 刷新本章：忽略本地缓存强制重新抓取，更新缓存后原地重渲染（保持阅读位置） */
    private fun refreshChapter() {
        val b = book ?: return
        val chapter = chapters.getOrNull(currentChapterIndex) ?: return
        if (b.isLocal || chapter.url.isBlank()) { toast("本地书无需刷新"); return }
        val rule = RuleEngine.match(this, chapter.url)
            ?: RuleEngine.match(this, b.bookUrl)
            ?: run { toast("该章节来源未配置抓取规则"); return }
        showLoading(true)
        binding.errorText.visibility = View.GONE
        val seq = ++loadSeq
        lifecycleScope.launch {
            try {
                val fetched = Fetcher.fetchChapter(chapter.url, rule)
                // 写库按主键 id + URL 复核：刷新期间若章节被换源改动，放弃写入
                if (!repo.saveChapterContent(chapter, fetched)) {
                    throw Exception("章节列表已变化，请重试")
                }
                if (seq != loadSeq) return@launch
                refreshChapters()
                chapterContent = fetched
                contentReady = true
                toast("本章已刷新")
                renderContent(restorePosition = true)
            } catch (e: Exception) {
                if (seq != loadSeq) return@launch
                showLoading(false)
                showError("刷新失败：${e.message}\n点按重试")
            }
        }
    }

    private fun openToc() {
        val b = book ?: return
        val intent = Intent(this, TocActivity::class.java)
        intent.putExtra(EXTRA_BOOK_ID, b.id)
        tocLauncher.launch(intent)
    }

    private fun addBookmark() {
        val b = book ?: return
        lifecycleScope.launch {
            val excerpt = chapterContent.split("\n").firstOrNull { it.isNotBlank() }?.take(60) ?: ""
            db.bookmarkDao().insert(
                Bookmark(
                    bookId = b.id,
                    bookTitle = b.title,
                    chapterIndex = currentChapterIndex,
                    chapterTitle = chapters.getOrNull(currentChapterIndex)?.title ?: "",
                    excerpt = excerpt,
                    // 位置统一为章节内千分比：分页与滚动两种模式通用，跳转不再有语义歧义
                    permille = currentPermille()
                )
            )
            toast("书签已添加")
        }
    }

    /** 当前章节内位置（千分比 0~1000）：分页按页序，滚动按滚动量 */
    private fun currentPermille(): Int {
        if (ReaderSettings.pageMode(this) == 3) {
            val maxScroll = binding.scrollModeText.height - binding.scrollModeView.height
            return if (maxScroll > 0) (binding.scrollModeView.scrollY * 1000 / maxScroll).coerceIn(0, 1000) else 0
        }
        val total = pageAdapter.pages.size
        return if (total > 1) (currentPageIndex * 1000 / (total - 1)).coerceIn(0, 1000) else 0
    }

    private fun showMenu() {
        val b = book ?: return
        val popup = PopupMenu(this, binding.menuBtn)
        popup.menuInflater.inflate(R.menu.reader_menu, popup.menu)
        popup.menu.findItem(R.id.menuToggleShelf).title = "移出书架"
        popup.menu.findItem(R.id.menuFullScreen).title = if (fullScreen) "退出全屏阅读" else "全屏阅读"
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menuFullScreen -> {
                    toggleFullScreen()
                    true
                }
                R.id.menuRefresh -> {
                    refreshChapter()
                    true
                }
                R.id.menuSwitchSource -> {
                    switchSourceFlow()
                    true
                }
                R.id.menuRollbackSource -> {
                    rollbackSource()
                    true
                }
                R.id.menuToggleShelf -> {
                    lifecycleScope.launch {
                        // 仓库统一事务清理：章节、书签、换源日志、书籍本体一并删除
                        repo.deleteBook(b.id)
                        toast("已移出书架")
                        finish()
                    }
                    true
                }
                R.id.menuDownload -> {
                    openToc()
                    true
                }
                R.id.menuOpenWeb -> {
                    val url = chapters.getOrNull(currentChapterIndex)?.url ?: b.bookUrl
                    if (url.isNotBlank()) {
                        startActivity(Intent(this, WebBrowseActivity::class.java).putExtra(WebBrowseActivity.EXTRA_URL, url))
                    } else toast("本地书无网页地址")
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showSettings() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetReaderSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)
        // BottomSheetDialog 是独立 Window，关闭不会触发 onResume：
        // 全屏下必须手动恢复沉浸态，否则系统栏会常驻
        dialog.setOnDismissListener { if (fullScreen) applyImmersive(true) }

        sb.fontSizeSeek.progress = ReaderSettings.fontSize(this) - 12
        sb.fontSizeValue.text = "${ReaderSettings.fontSize(this)}px"
        sb.lineSpacingSeek.progress = (ReaderSettings.lineSpacing(this) * 10 - 10).toInt()
        sb.lineSpacingValue.text = "${ReaderSettings.lineSpacing(this)}x"
        sb.paraSpacingSeek.progress = ReaderSettings.paraSpacing(this)
        sb.paraSpacingValue.text = "${ReaderSettings.paraSpacing(this)}px"
        sb.marginSeek.progress = ReaderSettings.pageMargin(this)
        sb.marginValue.text = marginLabel(ReaderSettings.pageMargin(this))

        sb.fontSizeSeek.setOnSeekBarChangeListener(simpleSeek { v, done ->
            ReaderSettings.setFontSize(this, v + 12)
            sb.fontSizeValue.text = "${v + 12}px"
            if (done) reRender()
        })
        sb.lineSpacingSeek.setOnSeekBarChangeListener(simpleSeek { v, done ->
            ReaderSettings.setLineSpacing(this, (v + 10) / 10f)
            sb.lineSpacingValue.text = "${(v + 10) / 10f}x"
            if (done) reRender()
        })
        sb.paraSpacingSeek.setOnSeekBarChangeListener(simpleSeek { v, done ->
            ReaderSettings.setParaSpacing(this, v)
            sb.paraSpacingValue.text = "${v}px"
            if (done) reRender()
        })
        sb.marginSeek.setOnSeekBarChangeListener(simpleSeek { v, done ->
            ReaderSettings.setPageMargin(this, v)
            sb.marginValue.text = marginLabel(v)
            if (done) reRender()
        })

        when (ReaderSettings.pageMode(this)) {
            0 -> sb.modeVertical.isChecked = true
            1 -> sb.modeHorizontal.isChecked = true
            2 -> sb.modeSimulation.isChecked = true
            else -> sb.modeScroll.isChecked = true
        }
        sb.pageModeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                R.id.modeVertical -> 0
                R.id.modeHorizontal -> 1
                R.id.modeSimulation -> 2
                else -> 3
            }
            ReaderSettings.setPageMode(this, mode)
            applyPageMode()
            reRender() // 切换模式后立即按新模式重渲染，避免目标视图无内容
        }

        // 修复点：背景切换实时生效——统一走 applyThemeColors，
        // 同时刷新顶/底栏、分页适配器与滚动视图，无需切章
        val bgClick = View.OnClickListener { v ->
            val mode = when (v.id) {
                R.id.bgWhite -> 0
                R.id.bgGreen -> 1
                R.id.bgPaper -> 2
                else -> 3
            }
            ReaderSettings.setBgMode(this, mode)
            applyThemeColors()
        }
        sb.bgWhite.setOnClickListener(bgClick)
        sb.bgGreen.setOnClickListener(bgClick)
        sb.bgPaper.setOnClickListener(bgClick)
        sb.bgNight.setOnClickListener(bgClick)

        dialog.show()
    }

    private fun marginLabel(v: Int): String = when {
        v < 10 -> "窄"
        v < 20 -> "标准"
        else -> "宽"
    }

    private fun simpleSeek(onChange: (Int, Boolean) -> Unit) = object : android.widget.SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
            onChange(progress, false)
        }
        override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
            onChange(seekBar?.progress ?: 0, true)
        }
    }

    private fun reRender() {
        // 设置变更触发的重渲染，保留当前页码/滚动位置
        renderContent(restorePosition = true)
    }

    private fun applyPageMode() {
        val mode = ReaderSettings.pageMode(this)
        if (mode == 3) {
            binding.pagePager.visibility = View.GONE
            binding.scrollModeView.visibility = View.VISIBLE
        } else {
            binding.pagePager.visibility = View.VISIBLE
            binding.scrollModeView.visibility = View.GONE
            binding.pagePager.orientation = if (mode == 0)
                ViewPager2.ORIENTATION_VERTICAL else ViewPager2.ORIENTATION_HORIZONTAL
        }
        updateFloatNextVisibility()
    }

    private fun applyThemeColors() {
        val pair = ReaderSettings.bgColors(this, ReaderSettings.bgMode(this))
        binding.readerRoot.setBackgroundColor(pair.first)
        binding.topBar.setBackgroundColor(pair.first)
        binding.bottomBar.setBackgroundColor(pair.first)
        binding.bookTitleText.setTextColor(pair.second)
        binding.progressText.setTextColor(pair.second)
        // 滚动模式的两个视图也要同步刷新，否则切背景要等切章才生效
        binding.scrollModeView.setBackgroundColor(pair.first)
        binding.scrollModeText.setTextColor(pair.second)
        pageAdapter.applySettings()
    }

    private fun showLoading(show: Boolean) {
        binding.loadingBar.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun showError(msg: String) {
        binding.errorText.text = msg
        binding.errorText.visibility = View.VISIBLE
    }

    private fun updateProgressText() {
        val total = chapters.size
        if (total == 0) return
        val chapterTitle = chapters.getOrNull(currentChapterIndex)?.title ?: ""
        val chapterPct = if (ReaderSettings.pageMode(this) == 3) {
            // 滚动模式：按滚动位置计算本章进度
            val maxScroll = binding.scrollModeText.height - binding.scrollModeView.height
            if (maxScroll > 0) (binding.scrollModeView.scrollY * 100 / maxScroll).coerceIn(0, 100) else 0
        } else {
            val pagesTotal = pageAdapter.pages.size
            if (pagesTotal > 0) (currentPageIndex + 1) * 100 / pagesTotal else 0
        }
        val bookPct = (currentChapterIndex + 1) * 100 / total
        binding.progressText.text = "$chapterTitle · 本章 $chapterPct% · 全书 $bookPct%"
    }

    private fun saveProgress() {
        val b = book ?: return
        val permille = currentPermille()
        lifecycleScope.launch {
            // 位置统一按千分比持久化，分页/滚动通用
            repo.updateProgress(b.id, currentChapterIndex, permille)
        }
    }

    private fun pickCoverColor(title: String): Int {
        val palette = listOf(0xFF3D5A80, 0xFF6B4226, 0xFF4A6741, 0xFF5B4A8A, 0xFF7A5A3A, 0xFF365F6B)
        // floorMod 对 Int.MIN_VALUE 也安全，避免 Math.abs(MIN_VALUE) 仍为负导致崩溃
        return palette[Math.floorMod(title.hashCode(), palette.size)].toInt()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /**
     * 统一展示对话框：关闭后若处于全屏则重新进入沉浸态。
     * AlertDialog / BottomSheetDialog 都是独立 Window，不会触发 Activity.onResume，
     * 不处理的话退出对话框后状态栏/导航栏会常驻，破坏全屏。
     */
    private fun showDialog(builder: AlertDialog.Builder) {
        val d = builder.create()
        d.setOnDismissListener { if (fullScreen) applyImmersive(true) }
        d.show()
    }

    /** 滚动模式读到章末时显示悬浮"下一章"；非滚动模式、未到底或已是末章时隐藏 */
    private fun updateFloatNextVisibility() {
        if (ReaderSettings.pageMode(this) != 3 || currentChapterIndex >= chapters.size - 1) {
            binding.nextChapterFloat.visibility = View.GONE
            return
        }
        val maxScroll = binding.scrollModeText.height - binding.scrollModeView.height
        val atBottom = maxScroll > 0 && binding.scrollModeView.scrollY >= maxScroll - 40
        binding.nextChapterFloat.visibility = if (atBottom) View.VISIBLE else View.GONE
    }

    // ===================== 全屏阅读 =====================

    /** 一键进入全屏：隐藏系统栏与工具栏，仅保留正文；字号/行距等沿用现有阅读设置 */
    private fun enterFullScreen(silent: Boolean = false) {
        fullScreen = true
        ReaderSettings.setFullScreen(this, true)
        applyImmersive(true)
        setBarsVisible(false)
        if (!silent) toast("已进入全屏阅读 · 点击屏幕显示工具栏 · 返回键退出")
    }

    private fun exitFullScreen() {
        fullScreen = false
        ReaderSettings.setFullScreen(this, false)
        hideHandler.removeCallbacks(hideBarsRunnable)
        applyImmersive(false)
        setBarsVisible(true)
        toast("已退出全屏阅读")
    }

    private fun toggleFullScreen() {
        if (fullScreen) exitFullScreen() else enterFullScreen()
    }

    private fun toggleBars() {
        setBarsVisible(binding.topBar.visibility != View.VISIBLE)
    }

    /** 工具栏显隐：全屏下唤出后 3.5 秒自动隐藏；非全屏始终显示 */
    private fun setBarsVisible(visible: Boolean) {
        binding.topBar.visibility = if (visible) View.VISIBLE else View.GONE
        binding.bottomBar.visibility = if (visible) View.VISIBLE else View.GONE
        applySafeArea()
        hideHandler.removeCallbacks(hideBarsRunnable)
        if (visible && fullScreen) hideHandler.postDelayed(hideBarsRunnable, 3500)
        // 工具栏显隐改变可用视口，分页模式必须重排，否则页底正文被裁切；滚动模式文本自动回流
        if (ReaderSettings.pageMode(this) != 3) {
            binding.pagePager.post { renderContent(restorePosition = true) }
        }
    }

    /** 全屏时让正文避开刘海/手势条安全区，工具栏临时唤出时不被系统栏遮挡 */
    private fun applySafeArea() {
        val h = (8 * resources.displayMetrics.density).toInt()
        val barsVisible = binding.topBar.visibility == View.VISIBLE
        // 状态未变化时直接跳过，避免 insets 回调反复 setPadding 触发无谓重排
        val state = intArrayOf(if (fullScreen) 1 else 0, if (barsVisible) 1 else 0, insetTop, insetBottom)
        if (lastSafeState?.contentEquals(state) == true) return
        lastSafeState = state

        if (fullScreen && barsVisible) {
            binding.topBar.setPadding(h, insetTop, h, 0)
            binding.bottomBar.setPadding(0, 0, 0, h + insetBottom)
        } else {
            binding.topBar.setPadding(h, 0, h, 0)
            binding.bottomBar.setPadding(0, 0, 0, h)
        }
        val padTop = if (fullScreen && !barsVisible) insetTop else 0
        val padBottom = if (fullScreen && !barsVisible) insetBottom else 0
        binding.pagePager.setPadding(0, padTop, 0, padBottom)
        binding.scrollModeView.setPadding(0, padTop, 0, padBottom)
        // 悬浮"下一章"按钮同样要避开手势条安全区，否则全屏下会被系统手势区压住
        val lp = binding.nextChapterFloat.layoutParams as? android.widget.FrameLayout.LayoutParams
        if (lp != null) {
            val base = (20 * resources.displayMetrics.density).toInt()
            val bottom = base + padBottom
            if (lp.bottomMargin != bottom) {
                lp.bottomMargin = bottom
                binding.nextChapterFloat.layoutParams = lp
            }
        }
    }

    /** 沉浸式：隐藏状态栏/导航栏并延伸到刘海区域；退出时完整还原 */
    private fun applyImmersive(on: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            controller.show(WindowInsetsCompat.Type.systemBars())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 弹窗/切后台可能让系统栏重新出现，回到前台时重新进入沉浸态
        if (fullScreen) applyImmersive(true)
    }

    override fun onDestroy() {
        hideHandler.removeCallbacks(hideBarsRunnable)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 全屏时返回键先退出全屏，而不是直接退出阅读页
        if (fullScreen) {
            exitFullScreen()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ===================== 换源 =====================

    /** 书名/章节名归一化：统一走 TextUtil，避免各处实现口径漂移 */
    private fun normTitle(s: String): String = TextUtil.norm(s)

    /** 候选打分：书名完全一致 100，包含 60；作者命中再加 10；0 分丢弃（不把无关结果推给用户） */
    private fun rankCandidates(title: String, author: String, list: List<BookCandidate>): List<BookCandidate> {
        val t = normTitle(title)
        val a = normTitle(author)
        return list.mapNotNull { c ->
            val n = normTitle(c.title)
            var score = when {
                n == t -> 100
                n.contains(t) || t.contains(n) -> 60
                else -> 0
            }
            if (score > 0 && a.isNotEmpty() && n.contains(a)) score += 10
            if (score > 0) c to score else null
        }.sortedByDescending { it.second }.map { it.first }.take(8)
    }

    /** 入口：列出【来源】模块里除当前源以外的来源 */
    private fun switchSourceFlow() {
        val b = book ?: return
        if (b.isLocal) { toast("本地书不支持换源"); return }
        lifecycleScope.launch {
            val sources = db.sourceDao().allOnce()
            val curHost = Uri.parse(b.bookUrl).host?.lowercase()
            val candidates = sources.filter { Uri.parse(it.url).host?.lowercase() != curHost }
            withContext(Dispatchers.Main) {
                if (candidates.isEmpty()) {
                    showDialog(
                        AlertDialog.Builder(this@ReaderActivity)
                            .setTitle("暂无可换的来源")
                            .setMessage("当前书来源与【来源】模块中已添加的来源相同或为空。\n请先在主页【来源】模块添加其他书站网址。")
                            .setPositiveButton("知道了", null)
                    )
                    return@withContext
                }
                val items = candidates.map { "${it.name}\n${it.url}" }.toTypedArray()
                showDialog(
                    AlertDialog.Builder(this@ReaderActivity)
                        .setTitle("换源 · 《${b.title}》")
                        .setItems(items) { _, i -> searchInSource(candidates[i]) }
                        .setNegativeButton("取消", null)
                )
            }
        }
    }

    /** 在选定来源里按书名搜索；来源无规则/无搜索规则时明确提示并给网页兜底 */
    private fun searchInSource(source: SourceEntity) {
        val b = book ?: return
        val rule = RuleEngine.match(this, source.url)
        if (rule == null || rule.searchUrl.isBlank()) {
            showDialog(
                AlertDialog.Builder(this)
                    .setTitle("该来源暂不支持换源")
                    .setMessage(
                        "「${source.name}」未配置抓取规则。\n\n换源接入要求：\n" +
                            "1. 来源域名已写入 site_rules.json 的 hosts；\n" +
                            "2. 该规则配置了 searchUrl（支持 {host}、{keyword} 占位）。"
                    )
                    .setPositiveButton("网页模式打开") { _, _ ->
                        startActivity(Intent(this, WebBrowseActivity::class.java).putExtra(WebBrowseActivity.EXTRA_URL, source.url))
                    }
                    .setNegativeButton("取消", null)
            )
            return
        }
        showLoading(true)
        lifecycleScope.launch {
            try {
                val result = Fetcher.search(rule, b.title, source.url)
                val list = if (result.direct != null) listOf(result.direct)
                    else rankCandidates(b.title, b.author, result.list)
                showLoading(false)
                if (list.isEmpty()) {
                    toast("在「${source.name}」未搜到《${b.title}》，已保持原来源")
                    return@launch
                }
                if (list.size == 1) {
                    validateAndSwitch(list[0], rule, source.name)
                } else {
                    showDialog(
                        AlertDialog.Builder(this@ReaderActivity)
                            .setTitle("选择匹配的书籍")
                            .setItems(list.map { it.title }.toTypedArray()) { _, i ->
                                validateAndSwitch(list[i], rule, source.name)
                            }
                            .setNegativeButton("取消", null)
                    )
                }
            } catch (e: Exception) {
                showLoading(false)
                toast("搜索失败：${e.message}，已保持原来源")
            }
        }
    }

    /** 抓取新源详情并校验：目录非空 + 书名相似；通过后让用户确认换源方式 */
    private fun validateAndSwitch(candidate: BookCandidate, rule: SiteRule, sourceName: String) {
        val b = book ?: return
        showLoading(true)
        lifecycleScope.launch {
            try {
                val info = Fetcher.fetchBookInfo(candidate.url, rule)
                showLoading(false)
                if (info.chapters.isEmpty()) { toast("新源目录为空，已放弃换源"); return@launch }
                // 严格校验：完全相等直接放行；接近则要求用户二次确认；否则放弃
                val level = TextUtil.titleMatchLevel(b.title, b.author, info.title, info.author)
                if (level == 0) {
                    val authorNote = if (info.author.isNotBlank()) "（作者：${info.author}）" else ""
                    toast("书名或作者不匹配，新源为《${info.title}》$authorNote，已放弃换源")
                    return@launch
                }
                val old = repo.chapters(b.id)
                val downloaded = old.count { it.downloaded }
                // 统计用与实际合并完全相同的匹配器（仓库预演，不写库），保证弹窗数字与结果一致
                val preview = repo.previewMerge(old, info.chapters)
                val matched = preview.matched
                val newOnly = preview.newOnly
                val oldOnlyDownloaded = preview.oldOnlyDownloaded
                val msg = buildString {
                    if (level == 1) {
                        append("⚠️ 书名不完全一致，请确认是否同一本书。\n\n")
                    }
                    append("目标来源：$sourceName\n")
                    append("书名：《${b.title}》→《${info.title}》\n")
                    if (info.author.isNotBlank()) append("作者：${info.author}\n")
                    append("章节：旧 ${old.size} 章（已下载 $downloaded 章）→ 新 ${info.chapters.size} 章\n")
                    append("可对齐 $matched 章；新源独有 $newOnly 章将补充\n")
                    if (oldOnlyDownloaded > 0) {
                        append("旧源独有且已下载 $oldOnlyDownloaded 章将保留为「旧源缓存」，不会删除\n")
                    }
                    append("\n· 保留本地内容：同名章节沿用已下载正文，URL 指向新源（推荐）\n")
                    append("· 以新源为准：同名章节清空已下载正文，改用新源重新抓取\n")
                    append("\n换源后可随时用「回滚到上一来源」恢复来源与进度（被清空的正文需重新下载）。")
                }
                showDialog(
                    AlertDialog.Builder(this@ReaderActivity)
                        .setTitle(if (level == 1) "书名接近，请确认" else "确认换源")
                        .setMessage(msg)
                        .setPositiveButton("保留本地内容换源") { _, _ -> applySwitch(info, candidate.url, keepLocal = true) }
                        .setNeutralButton("以新源为准换源") { _, _ -> applySwitch(info, candidate.url, keepLocal = false) }
                        .setNegativeButton("取消", null)
                )
            } catch (e: Exception) {
                showLoading(false)
                toast("新源校验失败：${e.message}，已保持原来源")
            }
        }
    }

    /** 执行换源：写快照 → 改书籍来源 → 按标题/章节号对齐合并目录 → 书签重映射 → 定位章节 → 重渲染 */
    private fun applySwitch(info: BookInfo, newUrl: String, keepLocal: Boolean) {
        val b = book ?: return
        showLoading(true)
        lifecycleScope.launch {
            try {
                val normNew = UrlUtil.normalizeBookUrl(newUrl)
                // 重复书籍检测：URL 规范化后比较，避免 /1933/ 与 /1933/#dir 被当成两本书
                val dup = db.bookDao().allOnce().firstOrNull {
                    it.id != b.id && (UrlUtil.normalizeBookUrl(it.bookUrl) == normNew ||
                        normTitle(it.title) == normTitle(info.title))
                }
                if (dup != null) {
                    showLoading(false)
                    showDialog(
                        AlertDialog.Builder(this@ReaderActivity)
                            .setTitle("已中止换源")
                            .setMessage("书架中已存在《${dup.title}》（同来源或同名）。\n为避免产生重复书籍，换源已取消；如需切换，请先在书架中移除该书。")
                            .setPositiveButton("知道了", null)
                    )
                    return@launch
                }

                val oldTitle = chapters.getOrNull(currentChapterIndex)?.title ?: ""
                val oldIdx = currentChapterIndex
                val oldCount = chapters.size.coerceAtLeast(1)
                // 换源前先记下章节内位置（千分比），换源后按同名章节精确恢复
                val permilleBefore = currentPermille()

                // 事务只做数据库写；内存态（chapters/book）一律在事务成功后再重建。
                // 旧版在事务内刷新内存，一旦事务回滚，内存仍停留在新源目录，
                // 后续 loadChapter 会按错位的序号把正文写到别的章节上。
                db.withTransaction {
                    val old = repo.chapters(b.id)
                    // 1. 换源前快照，供回滚
                    val snap = JSONArray()
                    old.forEach { snap.put(JSONArray(listOf(it.idx, it.title, it.url, if (it.downloaded) 1 else 0))) }
                    db.switchLogDao().insert(
                        SwitchLog(
                            bookId = b.id, fromUrl = b.bookUrl, toUrl = normNew,
                            chaptersSnapshot = snap.toString(),
                            chapterIndexBefore = oldIdx, pageIndexBefore = permilleBefore
                        )
                    )
                    // 2. 书籍指向新源（书名/作者以新源为准补全）
                    db.bookDao().update(
                        b.copy(
                            bookUrl = normNew,
                            title = info.title.ifBlank { b.title },
                            author = info.author.ifBlank { b.author }
                        )
                    )
                    // 3. 目录按「标题 → 章节号」对齐合并（仓库内事务，零删除原则）
                    repo.mergeChaptersByTitle(b.id, old, info.chapters, keepLocal)
                }

                // 事务成功：以数据库为准重建内存态
                book = repo.book(b.id)
                refreshChapters()
                repo.remapBookmarks(b.id, chapters)

                // 重新定位当前章节：标题 → 章节号 → 按比例估算
                val hit = chapters.indexOfFirst { normTitle(it.title) == normTitle(oldTitle) }
                    .let { t ->
                        if (t >= 0) t
                        else {
                            val no = TextUtil.chapterNo(oldTitle)
                            if (no != null) chapters.indexOfFirst { TextUtil.chapterNo(it.title) == no } else -1
                        }
                    }
                val exact = hit >= 0
                val newIdx = if (hit >= 0) hit
                    else ((oldIdx.toFloat() / oldCount) * chapters.size).toInt()
                        .coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
                // 位置语义统一为千分比，换源后在新章节内按比例恢复
                pendingPermille = permilleBefore
                pendingPermilleChapter = newIdx

                binding.bookTitleText.text = book?.title ?: b.title
                showLoading(false)
                toast(if (exact) "已换源并定位到「$oldTitle」" else "已换源，未找到对应章节，已定位到相近位置")
                loadChapter(newIdx, restorePosition = true)
            } catch (e: Exception) {
                // 失败自愈：无论事务是否已回滚，都强制以数据库为准重建内存态并重渲染，
                // 避免界面停留在半更新状态
                runCatching {
                    book = repo.book(b.id)
                    refreshChapters()
                }
                showLoading(false)
                toast("换源失败：${e.message}（已保持原来源）")
                if (contentReady) renderContent(restorePosition = true)
            }
        }
    }

    /** 回滚到上一来源：按快照恢复书籍来源与章节 URL/标题/顺序，并回到换源前的章节 */
    private fun rollbackSource() {
        val b = book ?: return
        lifecycleScope.launch {
            val log = db.switchLogDao().latestOf(b.id)
            if (log == null) { toast("没有可回滚的换源记录"); return@launch }
            try {
                val arr = JSONArray(log.chaptersSnapshot)
                val permilleNow = currentPermille()
                // 事务只做数据库写；内存态在事务成功后再重建
                db.withTransaction {
                    val dao = db.chapterDao()
                    val cur = dao.chaptersOfOnce(b.id)
                    dao.detachIdx(b.id)
                    val byTitle = cur.groupBy { normTitle(it.title) }
                    val byNo = cur.mapNotNull { ch -> TextUtil.chapterNo(ch.title)?.let { it to ch } }
                        .groupBy({ it.first }, { it.second })
                    val used = mutableSetOf<Long>()
                    val updates = mutableListOf<Chapter>()
                    val inserts = mutableListOf<Chapter>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONArray(i)
                        val idx = o.getInt(0)
                        val title = o.getString(1)
                        val url = o.getString(2)
                        // 只按标题/章节号对齐；不按 idx 兜底，避免把旧第5章的 URL 错配到新第7章
                        val cand = byTitle[normTitle(title)]?.firstOrNull { it.id !in used }
                            ?: TextUtil.chapterNo(title)?.let { no -> byNo[no]?.firstOrNull { it.id !in used } }
                        if (cand != null) {
                            used += cand.id
                            updates += cand.copy(idx = idx, title = title, url = url, sourceHost = UrlUtil.hostOf(url) ?: "")
                        } else {
                            inserts += Chapter(
                                bookId = b.id, idx = idx, title = title, url = url,
                                sourceHost = UrlUtil.hostOf(url) ?: ""
                            )
                        }
                    }
                    if (updates.isNotEmpty()) dao.updateAll(updates)
                    if (inserts.isNotEmpty()) dao.insertAll(inserts)
                    // 换源期间新增的章节不删除，整体挪到目录末尾，保留内容
                    cur.filter { it.id !in used }.forEachIndexed { k, ch ->
                        dao.updateAll(listOf(ch.copy(idx = arr.length() + k)))
                    }
                    db.bookDao().update(b.copy(bookUrl = log.fromUrl))
                    db.switchLogDao().delete(log)
                }

                // 事务成功：以数据库为准重建内存态
                book = repo.book(b.id)
                refreshChapters()
                repo.remapBookmarks(b.id, chapters)
                val targetIdx = log.chapterIndexBefore.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
                pendingPermille = permilleNow
                pendingPermilleChapter = targetIdx
                binding.bookTitleText.text = book?.title ?: b.title
                toast("已回滚到上一来源")
                loadChapter(targetIdx, restorePosition = true)
            } catch (e: Exception) {
                // 失败自愈：强制以数据库为准重建内存态，避免界面停留在半更新状态
                runCatching {
                    book = repo.book(b.id)
                    refreshChapters()
                }
                toast("回滚失败：${e.message}")
                if (contentReady) renderContent(restorePosition = true)
            }
        }
    }
}
