package com.youyi.reader

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.youyi.reader.bookmark.BookmarksActivity
import com.youyi.reader.data.Book
import com.youyi.reader.databinding.ActivityMainBinding
import com.youyi.reader.download.DownloadsActivity
import com.youyi.reader.importlocal.ImportLocalActivity
import com.youyi.reader.reader.ReaderActivity
import com.youyi.reader.rules.RuleEngine
import com.youyi.reader.shelf.BookshelfActivity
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

        lifecycleScope.launch {
            db.bookDao().allBooks().collect { books ->
                renderShelfPreview(books.take(3))
            }
        }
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
        val rule = RuleEngine.match(this, url)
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
}
