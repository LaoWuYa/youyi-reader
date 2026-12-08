package com.youyi.reader.toc

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Chapter
import com.youyi.reader.databinding.ActivityTocBinding
import com.youyi.reader.databinding.SheetDownloadRangeBinding
import com.youyi.reader.download.DownloadEngine
import com.youyi.reader.reader.ReaderActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch

class TocActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTocBinding
    private val db by lazy { (application as App).db }
    private var bookId: Long = 0
    private var allChapters: List<Chapter> = emptyList()
    private var currentIndex = 0
    private lateinit var adapter: TocAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTocBinding.inflate(layoutInflater)
        setContentView(binding.root)

        bookId = intent.getLongExtra(ReaderActivity.EXTRA_BOOK_ID, 0)
        if (bookId == 0L) { finish(); return }

        adapter = TocAdapter { chapter -> openChapter(chapter.idx) }
        binding.tocList.layoutManager = LinearLayoutManager(this)
        binding.tocList.adapter = adapter

        binding.backBtn.setOnClickListener { finish() }
        binding.downloadBtn.setOnClickListener { showDownloadSheet() }
        binding.locateCurrentBtn.setOnClickListener {
            (binding.tocList.layoutManager as LinearLayoutManager)
                .scrollToPositionWithOffset(currentIndex, 100)
        }
        binding.tocSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        lifecycleScope.launch {
            val book = db.bookDao().byId(bookId)
            binding.tocTitle.text = "目录 · ${book?.title ?: ""}"
            currentIndex = book?.lastReadChapterIndex ?: 0
        }
        lifecycleScope.launch {
            db.chapterDao().chaptersOf(bookId).collect { list ->
                allChapters = list
                filter(binding.tocSearch.text?.toString() ?: "")
                binding.tocMeta.text = "共 ${list.size} 章 · 已下载 ${list.count { it.downloaded }} 章"
            }
        }
    }

    private fun filter(keyword: String) {
        val filtered = if (keyword.isBlank()) allChapters
        else allChapters.filter { it.title.contains(keyword, ignoreCase = true) }
        adapter.submit(filtered, currentIndex)
    }

    private fun openChapter(idx: Int) {
        setResult(Activity.RESULT_OK, Intent().putExtra(ReaderActivity.EXTRA_CHAPTER_INDEX, idx))
        finish()
    }

    private fun showDownloadSheet() {
        if (allChapters.isEmpty()) { Toast.makeText(this, "目录为空", Toast.LENGTH_SHORT).show(); return }
        val dialog = BottomSheetDialog(this)
        val sb = SheetDownloadRangeBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)
        sb.rangeTitle.text = "下载本书（共 ${allChapters.size} 章）"
        sb.rangeTo.setText(allChapters.size.toString())

        sb.rangeCancel.setOnClickListener { dialog.dismiss() }
        sb.rangeStart.setOnClickListener {
            val from: Int
            val to: Int
            when {
                sb.rangeAll.isChecked -> { from = 0; to = allChapters.size - 1 }
                sb.rangeCurrent.isChecked -> { from = currentIndex; to = allChapters.size - 1 }
                else -> {
                    val f = sb.rangeFrom.text.toString().toIntOrNull() ?: 1
                    val t = sb.rangeTo.text.toString().toIntOrNull() ?: allChapters.size
                    from = (f - 1).coerceIn(0, allChapters.size - 1)
                    to = (t - 1).coerceIn(0, allChapters.size - 1)
                }
            }
            if (from > to) {
                Toast.makeText(this, "起始章不能大于结束章", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            DownloadEngine.start(this, bookId, from, to)
            Toast.makeText(this, "下载已开始，可在下载管理查看进度", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
        dialog.show()
    }

    class TocAdapter(private val onClick: (Chapter) -> Unit) : RecyclerView.Adapter<TocAdapter.VH>() {
        private var items: List<Chapter> = emptyList()
        private var current: Int = 0

        fun submit(list: List<Chapter>, currentIndex: Int) {
            items = list
            current = currentIndex
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.chapterName)
            val status: TextView = v.findViewById(R.id.chapterStatus)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_chapter, parent, false))
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val c = items[position]
            holder.name.text = c.title
            holder.name.setTextColor(
                if (c.idx == current) 0xFF4A7DFF.toInt() else 0xFF333333.toInt()
            )
            holder.status.text = if (c.downloaded) "✓ 已下载" else ""
            holder.itemView.setOnClickListener { onClick(c) }
        }
    }
}
