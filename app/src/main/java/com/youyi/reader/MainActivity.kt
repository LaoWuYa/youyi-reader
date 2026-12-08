package com.youyi.reader

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.youyi.reader.bookmark.BookmarksActivity
import com.youyi.reader.data.Book
import com.youyi.reader.data.SourceEntity
import com.youyi.reader.databinding.ActivityMainBinding
import com.youyi.reader.download.DownloadsActivity
import com.youyi.reader.importlocal.ImportLocalActivity
import com.youyi.reader.reader.ReaderActivity
import com.youyi.reader.rules.RuleEngine
import com.youyi.reader.shelf.BookshelfActivity
import com.youyi.reader.util.CrashLog
import com.youyi.reader.web.WebBrowseActivity
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val db by lazy { (application as App).db }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.startReadBtn.setOnClickListener { openUrl() }
        binding.openShelfBtn.setOnClickListener {
            startActivity(Intent(this, BookshelfActivity::class.java))
        }
        binding.entryBookmarks.setOnClickListener {
            startActivity(Intent(this, BookmarksActivity::class.java))
        }
        binding.entryHistory.setOnClickListener {
            startActivity(Intent(this, BookshelfActivity::class.java))
        }
        binding.entryDownloads.setOnClickListener {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        binding.entryImport.setOnClickListener {
            startActivity(Intent(this, ImportLocalActivity::class.java))
        }
        binding.addSourceBtn.setOnClickListener { showSourceDialog(null) }

        lifecycleScope.launch {
            db.bookDao().allBooks().collect { books ->
                renderShelfPreview(books.take(3))
            }
        }
        lifecycleScope.launch {
            db.sourceDao().all().collect { sources ->
                renderSources(sources)
            }
        }

        // 上次若有闪退，直接把完整堆栈弹出来，便于无 adb 环境下定位问题
        showCrashLogIfAny()
    }

    /** 若存在未读崩溃日志，展示堆栈（可一键复制），供定位闪退原因 */
    private fun showCrashLogIfAny() {
        val file = CrashLog.latest(this) ?: return
        val text = CrashLog.read(file)
        val scroll = android.widget.ScrollView(this)
        val tv = TextView(this).apply {
            this.text = text
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF333333.toInt())
            setPadding(24, 16, 24, 16)
        }
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("检测到上次闪退")
            .setView(scroll)
            .setPositiveButton("复制日志") { _, _ ->
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", text))
                toast("日志已复制，请粘贴发给我")
            }
            .setNegativeButton("清除并关闭") { _, _ -> CrashLog.clear(this) }
            .setCancelable(false)
            .show()
    }

    private fun openUrl() {
        var url = binding.urlInput.text.toString().trim()
        if (url.isEmpty()) {
            toast("请输入网址")
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        // 用 matchReadable：站内非书籍/章节页（首页、排行榜等）降级 WebView 浏览
        val rule = RuleEngine.matchReadable(this, url)
        if (rule == null) {
            val intent = Intent(this, WebBrowseActivity::class.java)
            intent.putExtra(WebBrowseActivity.EXTRA_URL, url)
            startActivity(intent)
        } else {
            val intent = Intent(this, ReaderActivity::class.java)
            intent.putExtra(ReaderActivity.EXTRA_URL, url)
            startActivity(intent)
        }
    }

    private fun renderShelfPreview(books: List<Book>) {
        val container = binding.shelfPreview
        container.removeAllViews()
        val density = resources.displayMetrics.density

        books.forEach { book ->
            container.addView(makeBookCell(book, density))
        }
        val addCell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(0, (110 * density).toInt(), 1f)
            lp.setMargins(4, 0, 4, 0)
            layoutParams = lp
            setBackgroundColor(0xFFF4F6FA.toInt())
            setOnClickListener { binding.urlInput.requestFocus() }
        }
        val plus = TextView(this).apply {
            text = "＋\n添加书籍"
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(0xFF9AA5B5.toInt())
        }
        addCell.addView(plus)
        container.addView(addCell)
    }

    private fun makeBookCell(book: Book, density: Float): LinearLayout {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val lp = LinearLayout.LayoutParams(0, (110 * density).toInt(), 1f)
            lp.setMargins(4, 0, 4, 0)
            layoutParams = lp
            setOnClickListener {
                val intent = Intent(this@MainActivity, ReaderActivity::class.java)
                intent.putExtra(ReaderActivity.EXTRA_BOOK_ID, book.id)
                startActivity(intent)
            }
        }
        val cover = TextView(this).apply {
            text = (if (book.isPinned) "📌 " else "") + book.title
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(if (book.coverColor != 0) book.coverColor else 0xFF3D5A80.toInt())
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val name = TextView(this).apply {
            text = book.title
            textSize = 10f
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(0xFF555555.toInt())
        }
        cell.addView(cover)
        cell.addView(name)
        return cell
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    // ---------------- 来源模块 ----------------

    private fun renderSources(list: List<SourceEntity>) {
        val container = binding.sourceList
        container.removeAllViews()
        binding.sourceEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        list.forEach { s ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(com.youyi.reader.R.drawable.bg_card)
                setPadding(12.dp, 10.dp, 12.dp, 10.dp)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 8.dp
                layoutParams = lp
                setOnClickListener { openSource(s.url) }
                setOnLongClickListener { showSourceMenu(s); true }
            }
            row.addView(TextView(this).apply {
                text = s.name
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(getColor(com.youyi.reader.R.color.text_main))
            })
            row.addView(TextView(this).apply {
                text = s.url
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(getColor(com.youyi.reader.R.color.text_sub))
            })
            container.addView(row)
        }
    }

    /** 智能打开来源：书籍页/章节页直进阅读器，其他页面进带广告拦截的网页模式 */
    private fun openSource(url0: String) {
        var url = url0.trim()
        if (url.isEmpty()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        if (RuleEngine.matchReadable(this, url) != null) {
            startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_URL, url))
        } else {
            startActivity(Intent(this, WebBrowseActivity::class.java).putExtra(WebBrowseActivity.EXTRA_URL, url))
        }
    }

    private fun showSourceMenu(s: SourceEntity) {
        val items = arrayOf("打开", "重命名", "修改网址", "删除")
        AlertDialog.Builder(this)
            .setTitle(s.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openSource(s.url)
                    1 -> showSingleFieldDialog("重命名", "备注名", s.name) { newName ->
                        lifecycleScope.launch { db.sourceDao().update(s.copy(name = newName)) }
                    }
                    2 -> showSingleFieldDialog("修改网址", "来源网址", s.url) { newUrl ->
                        lifecycleScope.launch { db.sourceDao().update(s.copy(url = normalizeUrl(newUrl))) }
                    }
                    3 -> AlertDialog.Builder(this)
                        .setTitle("删除来源")
                        .setMessage("确定删除「${s.name}」吗？")
                        .setPositiveButton("删除") { _, _ ->
                            lifecycleScope.launch { db.sourceDao().delete(s) }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }
            .show()
    }

    /** 添加/编辑来源弹窗：备注名 + 网址两个字段 */
    private fun showSourceDialog(existing: SourceEntity?) {
        val nameInput = EditText(this).apply {
            hint = "备注名（如：速读谷）"
            setText(existing?.name ?: "")
            textSize = 14f
        }
        val urlInput = EditText(this).apply {
            hint = "来源网址（https://…）"
            setText(existing?.url ?: "")
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 12.dp, 20.dp, 0)
            addView(nameInput)
            addView(urlInput)
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "添加来源" else "编辑来源")
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                val urlRaw = urlInput.text.toString().trim()
                if (urlRaw.isEmpty()) { toast("请填写来源网址"); return@setPositiveButton }
                val url = normalizeUrl(urlRaw)
                val name = nameInput.text.toString().trim()
                    .ifEmpty { Uri.parse(url).host ?: "未命名来源" }
                lifecycleScope.launch {
                    if (existing == null) {
                        db.sourceDao().insert(SourceEntity(name = name, url = url))
                        toast("来源已添加")
                    } else {
                        db.sourceDao().update(existing.copy(name = name, url = url))
                        toast("来源已更新")
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSingleFieldDialog(title: String, hint: String, current: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply {
            this.hint = hint
            setText(current)
            textSize = 14f
            setPadding(20.dp, 12.dp, 20.dp, 0)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isEmpty()) toast("内容不能为空") else onSave(v)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun normalizeUrl(url: String): String {
        return if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
    }
}
