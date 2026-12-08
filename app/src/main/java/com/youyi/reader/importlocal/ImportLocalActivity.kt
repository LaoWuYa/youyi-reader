package com.youyi.reader.importlocal

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Book
import com.youyi.reader.data.Chapter
import com.youyi.reader.databinding.ActivityImportBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ImportLocalActivity : AppCompatActivity() {

    private lateinit var binding: ActivityImportBinding
    private val db by lazy { (application as App).db }
    private val selectedFiles = mutableListOf<Pair<Uri, String>>()
    private lateinit var adapter: FileAdapter

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        selectedFiles.clear()
        uris.forEach { uri ->
            val name = queryName(uri) ?: uri.lastPathSegment ?: "未知文件"
            selectedFiles.add(uri to name)
        }
        adapter.notifyDataSetChanged()
        binding.importStatus.text = "已选择 ${selectedFiles.size} 个文件，点「导入」加入书架"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityImportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backBtn.setOnClickListener { finish() }
        adapter = FileAdapter(selectedFiles) { uri, name -> importFile(uri, name) }
        binding.importList.layoutManager = LinearLayoutManager(this)
        binding.importList.adapter = adapter

        binding.pickFileBtn.setOnClickListener {
            picker.launch(arrayOf("text/plain", "application/epub+zip", "application/octet-stream"))
        }
    }

    private fun queryName(uri: Uri): String? {
        return contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
        }
    }

    private fun importFile(uri: Uri, name: String) {
        binding.importStatus.text = "正在导入 $name …"
        lifecycleScope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) { LocalBookParser.parse(this@ImportLocalActivity, uri, name) }
                val bookId = db.bookDao().insert(
                    Book(title = parsed.title, isLocal = true, coverColor = 0xFF7A7A7A.toInt())
                )
                val chapters = parsed.chapters.mapIndexed { i, pair ->
                    Chapter(bookId = bookId, idx = i, title = pair.first, downloaded = true, content = pair.second)
                }
                db.chapterDao().insertAll(chapters)
                binding.importStatus.text = "✓ 《${parsed.title}》导入成功（${chapters.size} 章），已加入书架"
            } catch (e: Exception) {
                binding.importStatus.text = "导入失败：${e.message}"
            }
        }
    }

    class FileAdapter(
        private val files: List<Pair<Uri, String>>,
        private val onImport: (Uri, String) -> Unit
    ) : RecyclerView.Adapter<FileAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: TextView = v.findViewById(R.id.fileIcon)
            val name: TextView = v.findViewById(R.id.fileName)
            val sub: TextView = v.findViewById(R.id.fileSub)
            val importBtn: TextView = v.findViewById(R.id.importBtn)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_import_file, parent, false))
        }

        override fun getItemCount(): Int = files.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val (uri, name) = files[position]
            holder.name.text = name
            holder.sub.text = if (name.endsWith(".epub", true)) "EPUB 文件" else "TXT 文件 · 自动识别编码"
            holder.icon.text = if (name.endsWith(".epub", true)) "📚" else "📄"
            holder.importBtn.setOnClickListener { onImport(uri, name) }
        }
    }
}
