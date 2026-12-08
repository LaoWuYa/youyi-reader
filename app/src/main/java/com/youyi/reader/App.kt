package com.youyi.reader

import android.app.Application
import com.youyi.reader.data.AppDatabase
import com.youyi.reader.data.ReaderRepository

class App : Application() {
    val db by lazy { AppDatabase.get(this) }
    /** 阅读数据仓库：结构性写库统一入口，UI 只读结果 */
    val repo by lazy { ReaderRepository(db) }
}
