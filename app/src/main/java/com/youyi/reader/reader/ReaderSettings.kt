package com.youyi.reader.reader

import android.content.Context
import android.content.SharedPreferences

object ReaderSettings {
    private const val PREF = "reader_settings"
    private fun sp(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun fontSize(context: Context): Int = sp(context).getInt("fontSize", 18)
    fun setFontSize(context: Context, v: Int) = sp(context).edit().putInt("fontSize", v).apply()

    fun lineSpacing(context: Context): Float = sp(context).getInt("lineSpacing", 19) / 10f
    fun setLineSpacing(context: Context, v: Float) = sp(context).edit().putInt("lineSpacing", (v * 10).toInt()).apply()

    fun paraSpacing(context: Context): Int = sp(context).getInt("paraSpacing", 12)
    fun setParaSpacing(context: Context, v: Int) = sp(context).edit().putInt("paraSpacing", v).apply()

    fun pageMargin(context: Context): Int = sp(context).getInt("pageMargin", 16)
    fun setPageMargin(context: Context, v: Int) = sp(context).edit().putInt("pageMargin", v).apply()

    // 翻页模式: 0=上下 1=左右 2=仿真 3=滚动(默认)
    fun pageMode(context: Context): Int = sp(context).getInt("pageMode", 3)
    fun setPageMode(context: Context, v: Int) = sp(context).edit().putInt("pageMode", v).apply()

    // 背景: 0=白纸 1=护眼 2=羊皮纸 3=夜间
    fun bgMode(context: Context): Int = sp(context).getInt("bgMode", 2)
    fun setBgMode(context: Context, v: Int) = sp(context).edit().putInt("bgMode", v).apply()

    fun bgColors(context: Context, mode: Int): Pair<Int, Int> {
        val bg = when (mode) {
            0 -> 0xFFFFFFFF.toInt()
            1 -> 0xFFE3F1E4.toInt()
            2 -> 0xFFF7F3E9.toInt()
            else -> 0xFF1A1A1E.toInt()
        }
        val text = when (mode) {
            0 -> 0xFF333333.toInt()
            1 -> 0xFF3B4A3C.toInt()
            2 -> 0xFF4A4132.toInt()
            else -> 0xFF999999.toInt()
        }
        return bg to text
    }

    // 位置语义已统一为章节内千分比（Book.lastReadPermille / Bookmark.permille），
    // 旧的按 scrollY 记录位置的接口已移除，避免两套语义并存。

    // 全屏阅读模式：进入后隐藏导航/工具栏，点击正文可临时唤出，返回键退出；设置持久化
    fun fullScreen(context: Context): Boolean = sp(context).getBoolean("fullScreen", false)
    fun setFullScreen(context: Context, v: Boolean) = sp(context).edit().putBoolean("fullScreen", v).apply()
}
