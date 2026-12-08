package com.youyi.reader

import android.app.Application
import com.youyi.reader.data.AppDatabase

class App : Application() {
    val db by lazy { AppDatabase.get(this) }
}
