package com.youyi.reader.importlocal

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.App
import com.youyi.reader.R
import com.youyi.reader.data.Book
import com.youyi.reader.data.Chapter
import com.youyi.reader.databinding.ActivityImportBinding
import com.youyi.reader.rules.TextUtil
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
                val parsed = withContext(Dispatchers.IO) {
                    LocalBookParser.parse(this@ImportLocalActivity, uri, name)
                }
                // 查重：同一本本地书重复导入会产生重复书架条目、进度分散
                val dup = db.bookDao().localBooks().firstOrNull {
                    normTitle(it.title) == normTitle(parsed.title)
                }
                if (dup != null) {
                    binding.importStatus.text = "《${parsed.title}》已在书架中"
                    AlertDialog.Builder(this@ImportLocalActivity)
                        .setTitle("书籍已存在")
                        .setMessage("书架中已有本地书《${dup.title}》。\n覆盖会删除旧书及其阅读进度、书签，且不可恢复。")
                        .setPositiveButton("覆盖") { _, _ ->
                            lifecycleScope.launch { replaceLocalBook(dup, parsed) }
                        }
                        .setNegativeButton("跳过", null)
                        .show()
                    return@launch
                }
                insertParsed(parsed)
            } catch (e: Exception) {
                binding.importStatus.text = "导入失败：${e.message}"
            }
        }
    }

    /** 书名归一化：统一走 TextUtil，避免与换源/书签的口径漂移 */
    private fun normTitle(s: String): String = TextUtil.norm(s)

    private suspend fun insertParsed(parsed: LocalBookParser.ParsedBook) {
        val bookId = db.bookDao().insert(
            Book(title = parsed.title, isLocal = true, coverColor = 0xFF7A7A7A.toInt())
        )
        val chapters = parsed.chapters.mapIndexed { i, pair ->
            Chapter(
                bookId = bookId, idx = i, title = pair.first,
                downloaded = true, content = pair.second, sourceHost = ""
            )
        }
        db.chapterDao().insertAll(chapters)
        binding.importStatus.text = "✓ 《${parsed.title}》导入成功（${chapters.size} 章），已加入书架"
    }

    /** 覆盖导入：先由仓库统一清理旧书（章节/书签/换源日志），再写入新书 */
    private suspend fun replaceLocalBook(old: Book, parsed: LocalBookParser.ParsedBook) {
        try {
            (application as App).repo.deleteBook(old.id)
            insertParsed(parsed)
            binding.importStatus.text = "✓ 已覆盖导入《${parsed.title}》"
        } catch (e: Exception) {
            binding.importStatus.text = "覆盖导入失败：${e.message}"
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
