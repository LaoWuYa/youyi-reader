package com.youyi.reader.download

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.databinding.ActivityDownloadsBinding
import kotlinx.coroutines.launch

class DownloadsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadsBinding
    private val db by lazy { (application as App).db }
    private lateinit var adapter: DownloadAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backBtn.setOnClickListener { finish() }
        adapter = DownloadAdapter(
            onPause = { DownloadEngine.pause(it) },
            onResume = { DownloadEngine.resume(this, it) },
            onCancel = {
                DownloadEngine.cancel(it)
                Toast.makeText(this, "已取消（已下载章节保留）", Toast.LENGTH_SHORT).show()
            }
        )
        binding.downloadList.layoutManager = LinearLayoutManager(this)
        binding.downloadList.adapter = adapter

        lifecycleScope.launch {
            DownloadEngine.tasks.collect { tasks ->
                adapter.submit(tasks)
                binding.emptyText.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /**
     * 每次回到页面都从数据库重建/刷新下载记录。
     * 旧版只在 onCreate 重建：Activity 复用时返回页面不会刷新，
     * 下载完成或换源清缓存后记录与实际不一致。
     */
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            DownloadEngine.rebuildFromDb(this@DownloadsActivity)
        }
    }

    class DownloadAdapter(
        private val onPause: (Long) -> Unit,
        private val onResume: (Long) -> Unit,
        private val onCancel: (Long) -> Unit
    ) : RecyclerView.Adapter<DownloadAdapter.VH>() {

        private var items: List<DownloadEngine.Task> = emptyList()

        fun submit(list: List<DownloadEngine.Task>) {
            items = list
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.dlName)
            val action: TextView = v.findViewById(R.id.dlAction)
            val progress: ProgressBar = v.findViewById(R.id.dlProgress)
            val sub: TextView = v.findViewById(R.id.dlSub)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_download, parent, false))
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val t = items[position]
            holder.name.text = t.title
            val statusText = when (t.status) {
                DownloadEngine.Status.RUNNING -> "下载中"
                DownloadEngine.Status.PAUSED -> "已暂停"
                DownloadEngine.Status.DONE -> "已完成"
                DownloadEngine.Status.PARTIAL -> "部分完成"
                DownloadEngine.Status.CANCELLED -> "已取消"
            }
            val failText = if (t.failed > 0) " · 失败 ${t.failed} 章" else ""
            holder.sub.text = "$statusText · ${t.done} / ${t.total} 章$failText"
            holder.progress.progress = if (t.total > 0) t.done * 100 / t.total else 0
            holder.action.text = when (t.status) {
                DownloadEngine.Status.RUNNING -> "暂停"
                DownloadEngine.Status.PAUSED -> "继续"
                DownloadEngine.Status.PARTIAL -> "继续"
                else -> "移除"
            }
            holder.action.setOnClickListener {
                when (t.status) {
                    DownloadEngine.Status.RUNNING -> onPause(t.bookId)
                    DownloadEngine.Status.PAUSED -> onResume(t.bookId)
                    DownloadEngine.Status.PARTIAL -> onResume(t.bookId)
                    else -> onCancel(t.bookId)
                }
            }
        }
    }
}
