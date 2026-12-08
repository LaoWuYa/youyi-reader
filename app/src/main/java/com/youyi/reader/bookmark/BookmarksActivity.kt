package com.youyi.reader.bookmark

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Bookmark
import com.youyi.reader.databinding.ActivityBookmarksBinding
import com.youyi.reader.reader.ReaderActivity
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BookmarksActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBookmarksBinding
    private val db by lazy { (application as App).db }
    private lateinit var adapter: BmAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBookmarksBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backBtn.setOnClickListener { finish() }
        adapter = BmAdapter(
            onJump = { bm ->
                val intent = Intent(this, ReaderActivity::class.java)
                intent.putExtra(ReaderActivity.EXTRA_BOOK_ID, bm.bookId)
                intent.putExtra(ReaderActivity.EXTRA_CHAPTER_INDEX, bm.chapterIndex)
                // 位置语义统一为章节内千分比，分页/滚动通用，无需再传翻页模式
                intent.putExtra(ReaderActivity.EXTRA_PERMILLE, bm.permille)
                startActivity(intent)
            },
            onDelete = { bm ->
                lifecycleScope.launch { db.bookmarkDao().delete(bm) }
            }
        )
        binding.bookmarkList.layoutManager = LinearLayoutManager(this)
        binding.bookmarkList.adapter = adapter

        lifecycleScope.launch {
            db.bookmarkDao().all().collect { list ->
                adapter.submit(list)
                binding.emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    class BmAdapter(
        private val onJump: (Bookmark) -> Unit,
        private val onDelete: (Bookmark) -> Unit
    ) : RecyclerView.Adapter<BmAdapter.VH>() {

        private var items: List<Bookmark> = emptyList()
        private val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

        fun submit(list: List<Bookmark>) {
            items = list
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val book: TextView = v.findViewById(R.id.bmBook)
            val chapter: TextView = v.findViewById(R.id.bmChapter)
            val excerpt: TextView = v.findViewById(R.id.bmExcerpt)
            val time: TextView = v.findViewById(R.id.bmTime)
            val jump: TextView = v.findViewById(R.id.bmJump)
            val del: TextView = v.findViewById(R.id.bmDelete)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_bookmark, parent, false))
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val bm = items[position]
            holder.book.text = bm.bookTitle
            holder.chapter.text = bm.chapterTitle
            holder.excerpt.text = bm.excerpt
            holder.time.text = fmt.format(Date(bm.createdAt))
            holder.jump.setOnClickListener { onJump(bm) }
            holder.del.setOnClickListener { onDelete(bm) }
        }
    }
}
