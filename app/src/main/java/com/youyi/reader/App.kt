package com.youyi.reader

import android.app.Application
import com.youyi.reader.data.AppDatabase
import com.youyi.reader.data.ReaderRepository
import com.youyi.reader.util.CrashLog
import kotlin.system.exitProcess

class App : Application() {
    val db by lazy { AppDatabase.get(this) }
    /** 阅读数据仓库：结构性写库统一入口，UI 只读结果 */
    val repo by lazy { ReaderRepository(db) }

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
    }

    /**
     * 全局崩溃捕获：把未处理异常的完整堆栈落盘（供下次启动时弹窗展示）。
     * 记录后仍交给系统原有处理器，保证进程正常终止、不会卡在"假死"状态。
     */
    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { CrashLog.save(this, t, e) }
            if (prev != null) {
                prev.uncaughtException(t, e)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
        }
    }
}
