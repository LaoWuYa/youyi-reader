package com.youyi.reader.reader

import android.content.Context
import android.util.AttributeSet
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import kotlin.math.roundToInt

/**
 * 逐行滚动视图：基于 NestedScrollView（成熟稳定的官方组件），
 * 滑动/惯性结束后自动平滑对齐到最近的整行边界，
 * 保证滚动以"行"为最小单位、过程中不出现半行截断，阅读体验平稳。
 */
class LineSnapScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : NestedScrollView(context, attrs) {

    /** 正文 TextView，用于读取真实行高（字号 × 行距） */
    var lineSource: TextView? = null

    private val snapRunnable = Runnable { snapToLine() }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        // 滚动持续变化时不断重排，只在停止 120ms 后执行一次对齐
        removeCallbacks(snapRunnable)
        postDelayed(snapRunnable, 120)
    }

    private fun snapToLine() {
        val tv = lineSource ?: return
        val lineHeight = tv.lineHeight
        if (lineHeight <= 0) return
        val y = scrollY
        val target = (y.toFloat() / lineHeight).roundToInt() * lineHeight
        if (target != y) {
            smoothScrollTo(0, target)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(snapRunnable)
        super.onDetachedFromWindow()
    }
}
