package com.youyi.reader.reader

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Book
import com.youyi.reader.data.Bookmark
import com.youyi.reader.data.Chapter
import com.youyi.reader.databinding.ActivityReaderBinding
import com.youyi.reader.databinding.SheetReaderSettingsBinding
import com.youyi.reader.net.Fetcher
import com.youyi.reader.rules.RuleEngine
import com.youyi.reader.toc.TocActivity
import com.youyi.reader.web.WebBrowseActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReaderActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_BOOK_ID = "extra_book_id"
        const val EXTRA_CHAPTER_INDEX = "extra_chapter_index"
        const val EXTRA_PAGE_INDEX = "extra_page_index"
    }

    private lateinit var binding: ActivityReaderBinding
    private val db by lazy { (application as App).db }
    private lateinit var pageAdapter: PageAdapter

    private var book: Book? = null
    private var chapters: List<Chapter> = emptyList()
    private var currentChapterIndex = 0
    private var currentPageIndex = 0
    private var chapterContent: String = ""
    private var openedByUrl: String? = null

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

        pageAdapter = PageAdapter(this) { nextChapter() }
        binding.pagePager.adapter = pageAdapter
        binding.pagePager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPageIndex = position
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

        applyPageMode()
        applyThemeColors()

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
            book = db.bookDao().byId(bookId)
            if (book == null) { toast("书籍不存在"); finish(); return@launch }
            binding.bookTitleText.text = book!!.title
            refreshChapters()
            currentChapterIndex = intent.getIntExtra(EXTRA_CHAPTER_INDEX, book!!.lastReadChapterIndex)
            currentPageIndex = intent.getIntExtra(EXTRA_PAGE_INDEX, book!!.lastReadPageIndex)
            loadChapter(currentChapterIndex)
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
                val bookUrl = if (isChapterUrl) {
                    val m = Regex("^(https?://[^/]+/\\d+/)").find(url)
                    m?.groupValues?.get(1) ?: url
                } else url

                val (title, toc) = Fetcher.fetchBookInfo(bookUrl, rule)
                var b = db.bookDao().byUrl(bookUrl)
                if (b == null) {
                    val id = db.bookDao().insert(
                        Book(title = title, bookUrl = bookUrl, coverColor = pickCoverColor(title))
                    )
                    b = db.bookDao().byId(id)
                }
                val currentBook = b ?: run { toast("创建书籍失败"); finish(); return@launch }
                book = currentBook
                binding.bookTitleText.text = currentBook.title

                // 写目录（增量补充，保留已下载章节内容）
                if (toc.isNotEmpty()) {
                    val list = toc.mapIndexed { i, pair ->
                        Chapter(bookId = currentBook.id, idx = i, title = pair.first, url = pair.second)
                    }
                    db.chapterDao().insertAll(list)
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
        book?.let { chapters = db.chapterDao().chaptersOfOnce(it.id) }
    }

    private fun loadChapter(idx: Int) {
        val b = book ?: return
        if (chapters.isEmpty()) { showError("目录为空，请检查网络后重试"); return }
        if (idx < 0) { toast("已经是第一章"); return }
        if (idx >= chapters.size) { toast("已经是最新章节"); return }
        currentChapterIndex = idx
        currentPageIndex = 0
        showLoading(true)
        binding.errorText.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val chapter = chapters[idx]
                val content = if (chapter.downloaded && chapter.content.isNotBlank()) {
                    chapter.content
                } else {
                    val rule = RuleEngine.match(this@ReaderActivity, b.bookUrl)
                    if (rule == null) throw Exception("本地书缺少内容")
                    val fetched = Fetcher.fetchChapter(chapter.url, rule)
                    db.chapterDao().saveContent(b.id, idx, fetched)
                    fetched
                }
                chapterContent = content
                renderContent()
            } catch (e: Exception) {
                showLoading(false)
                showError("章节加载失败：${e.message}\n点按重试")
            }
        }
    }

    private fun renderContent() {
        binding.pagePager.post {
            val metrics = resources.displayMetrics
            val marginPx = ReaderSettings.pageMargin(this) * metrics.density.toInt()
            val width = binding.pagePager.width - marginPx * 2
            val height = binding.pagePager.height - marginPx * 2
            if (width <= 0 || height <= 0) { renderContentRetryLater(); return@post }

            lifecycleScope.launch(Dispatchers.Default) {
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
                    showLoading(false)
                    pageAdapter.applySettings()
                    pageAdapter.pages = pages
                    val target = currentPageIndex.coerceIn(0, pages.size - 1)
                    binding.pagePager.setCurrentItem(target, false)
                    binding.scrollModeText.text = title + "\n\n" + chapterContent
                    binding.scrollModeText.textSize = ReaderSettings.fontSize(this@ReaderActivity).toFloat()
                    val pair = ReaderSettings.bgColors(this@ReaderActivity, ReaderSettings.bgMode(this@ReaderActivity))
                    binding.scrollModeText.setTextColor(pair.second)
                    binding.scrollModeText.setLineSpacing(0f, ReaderSettings.lineSpacing(this@ReaderActivity))
                    binding.scrollModeView.setBackgroundColor(pair.first)
                    updateProgressText()
                    saveProgress()
                }
            }
        }
    }

    private fun renderContentRetryLater() {
        binding.pagePager.postDelayed({ renderContent() }, 100)
    }

    private fun prevChapter() = loadChapter(currentChapterIndex - 1)
    private fun nextChapter() = loadChapter(currentChapterIndex + 1)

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
                    pageIndex = currentPageIndex
                )
            )
            toast("书签已添加")
        }
    }

    private fun showMenu() {
        val b = book ?: return
        val popup = PopupMenu(this, binding.menuBtn)
        popup.menuInflater.inflate(R.menu.reader_menu, popup.menu)
        popup.menu.findItem(R.id.menuToggleShelf).title = "移出书架"
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menuToggleShelf -> {
                    lifecycleScope.launch {
                        db.chapterDao().deleteOfBook(b.id)
                        db.bookDao().delete(b)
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
        }

        val bgClick = View.OnClickListener { v ->
            val mode = when (v.id) {
                R.id.bgWhite -> 0
                R.id.bgGreen -> 1
                R.id.bgPaper -> 2
                else -> 3
            }
            ReaderSettings.setBgMode(this, mode)
            applyThemeColors()
            pageAdapter.applySettings()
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
        renderContent()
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
    }

    private fun applyThemeColors() {
        val pair = ReaderSettings.bgColors(this, ReaderSettings.bgMode(this))
        binding.readerRoot.setBackgroundColor(pair.first)
        binding.topBar.setBackgroundColor(pair.first)
        binding.bottomBar.setBackgroundColor(pair.first)
        binding.bookTitleText.setTextColor(pair.second)
        binding.progressText.setTextColor(pair.second)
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
        val pagesTotal = pageAdapter.pages.size
        val chapterPct = if (pagesTotal > 0) (currentPageIndex + 1) * 100 / pagesTotal else 0
        val bookPct = (currentChapterIndex + 1) * 100 / total
        binding.progressText.text = "$chapterTitle · 本章 $chapterPct% · 全书 $bookPct%"
    }

    private fun saveProgress() {
        val b = book ?: return
        lifecycleScope.launch {
            db.bookDao().updateProgress(b.id, currentChapterIndex, currentPageIndex, System.currentTimeMillis())
        }
    }

    private fun pickCoverColor(title: String): Int {
        val palette = listOf(0xFF3D5A80, 0xFF6B4226, 0xFF4A6741, 0xFF5B4A8A, 0xFF7A5A3A, 0xFF365F6B)
        return palette[Math.abs(title.hashCode()) % palette.size].toInt()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
