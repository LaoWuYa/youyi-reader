package com.youyi.reader.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/**
 * 崩溃日志：捕获未处理异常，把完整堆栈（含 cause 链）写到文件，
 * 下次启动时由主页弹窗展示，便于在没有 adb 的情况下定位闪退原因。
 *
 * 文件位置：<外部私有目录>/files/crash/crash_<时间戳>.txt
 * （无需任何存储权限，卸载应用时自动清理）
 */
object CrashLog {

    private const val DIR = "crash"
    private const val KEEP = 5

    fun dir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val d = File(base, DIR)
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** 保存一次崩溃；只保留最近 KEEP 份，避免无限增长 */
    fun save(context: Context, thread: Thread, e: Throwable) {
        runCatching {
            val sw = StringWriter()
            PrintWriter(sw).use { pw ->
                pw.println("时间：${Date()}")
                pw.println("线程：${thread.name}")
                pw.println("设备：${Build.MANUFACTURER} ${Build.MODEL}")
                pw.println("系统：Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                pw.println("---- 异常堆栈 ----")
                e.printStackTrace(pw)
            }
            val d = dir(context)
            File(d, "crash_${System.currentTimeMillis()}.txt").writeText(sw.toString(), Charsets.UTF_8)
            val files = d.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
            files.drop(KEEP).forEach { runCatching { it.delete() } }
        }
    }

    /** 最近一次崩溃日志文件；没有则返回 null */
    fun latest(context: Context): File? =
        dir(context).listFiles()?.filter { it.isFile && it.name.startsWith("crash_") }
            ?.maxByOrNull { it.lastModified() }

    fun read(file: File): String = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("（读取崩溃日志失败）")

    fun clear(context: Context) {
        runCatching { dir(context).listFiles()?.forEach { it.delete() } }
    }
}
