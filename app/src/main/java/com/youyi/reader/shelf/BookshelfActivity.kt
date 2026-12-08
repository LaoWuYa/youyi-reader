package com.youyi.reader.shelf

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Book
import com.youyi.reader.databinding.ActivityBookshelfBinding
import com.youyi.reader.reader.ReaderActivity
import kotlinx.coroutines.launch

class BookshelfActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBookshelfBinding
    private val db by lazy { (application as App).db }
    private var allBooks: List<Book> = emptyList()
    private lateinit var adapter: ShelfAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBookshelfBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = ShelfAdapter(
            onClick = { openBook(it) },
            onLongClick = { showBookMenu(it) }
        )
        binding.shelfList.layoutManager = GridLayoutManager(this, 3)
        binding.shelfList.adapter = adapter

        binding.backBtn.setOnClickListener { finish() }
        binding.addBookBtn.setOnClickListener { finish() }
        binding.shelfSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        lifecycleScope.launch {
            db.bookDao().allBooks().collect { books ->
                allBooks = books
                filter(binding.shelfSearch.text?.toString() ?: "")
            }
        }
    }

    private fun filter(keyword: String) {
        val list = if (keyword.isBlank()) allBooks else allBooks.filter { it.title.contains(keyword) }
        adapter.submit(list)
    }

    private fun openBook(book: Book) {
        val intent = Intent(this, ReaderActivity::class.java)
        intent.putExtra(ReaderActivity.EXTRA_BOOK_ID, book.id)
        startActivity(intent)
    }

    private fun showBookMenu(book: Book) {
        val pinText = if (book.isPinned) "取消置顶" else "置顶"
        val items = arrayOf(pinText, "移除书架")
        AlertDialog.Builder(this)
            .setTitle(book.title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> togglePin(book)
                    1 -> removeBook(book)
                }
            }
            .show()
    }

    private fun togglePin(book: Book) {
        lifecycleScope.launch {
            val updated = if (book.isPinned) {
                book.copy(isPinned = false, pinnedAt = 0)
            } else {
                book.copy(isPinned = true, pinnedAt = System.currentTimeMillis())
            }
            db.bookDao().update(updated)
            Toast.makeText(this@BookshelfActivity, if (updated.isPinned) "已置顶" else "已取消置顶", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeBook(book: Book) {
        lifecycleScope.launch {
            // 仓库统一事务清理：章节、书签、换源日志、书籍本体一并删除
            (application as App).repo.deleteBook(book.id)
            Toast.makeText(this@BookshelfActivity, "已移除", Toast.LENGTH_SHORT).show()
        }
    }

    class ShelfAdapter(
        private val onClick: (Book) -> Unit,
        private val onLongClick: (Book) -> Unit
    ) : RecyclerView.Adapter<ShelfAdapter.VH>() {

        private var items: List<Book> = emptyList()

        fun submit(list: List<Book>) {
            items = list
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val cover: TextView = v.findViewById(R.id.coverText)
            val pinBadge: TextView = v.findViewById(R.id.pinBadge)
            val localBadge: TextView = v.findViewById(R.id.localBadge)
            val name: TextView = v.findViewById(R.id.bookName)
            val progress: TextView = v.findViewById(R.id.bookProgress)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_book_grid, parent, false))
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val b = items[position]
            val color = if (b.coverColor != 0) b.coverColor else 0xFF3D5A80.toInt()
            holder.cover.setBackgroundColor(color)
            holder.cover.text = b.title
            holder.name.text = b.title
            holder.progress.text = if (b.isLocal) "本地书" else "读至 ${b.lastReadChapterIndex + 1} 章"
            holder.pinBadge.visibility = if (b.isPinned) View.VISIBLE else View.GONE
            holder.localBadge.visibility = if (b.isLocal) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener { onClick(b) }
            holder.itemView.setOnLongClickListener { onLongClick(b); true }
        }
    }
}
