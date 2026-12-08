package com.youyi.reader.reader

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.youyi.reader.R

class PageAdapter(
    private val context: Context,
    private val onTailClick: () -> Unit
) : RecyclerView.Adapter<PageAdapter.VH>() {

    var pages: List<ReaderPage> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    var fontSizeSp: Float = 18f
    var lineSpacingMult: Float = 1.9f
    var paraSpacingPx: Int = 24
    var marginPx: Int = 32
    var bgColor: Int = 0xFFF7F3E9.toInt()
    var textColor: Int = 0xFF4A4132.toInt()

    fun applySettings() {
        val pair = ReaderSettings.bgColors(context, ReaderSettings.bgMode(context))
        bgColor = pair.first
        textColor = pair.second
        fontSizeSp = ReaderSettings.fontSize(context).toFloat()
        lineSpacingMult = ReaderSettings.lineSpacing(context)
        paraSpacingPx = ReaderSettings.paraSpacing(context)
        marginPx = ReaderSettings.pageMargin(context) * context.resources.displayMetrics.density.toInt()
        notifyDataSetChanged()
    }

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val container: LinearLayout = itemView.findViewById(R.id.pageContainer)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_reader_page, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = pages.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val page = pages[position]
        val c = holder.container
        c.removeAllViews()
        c.setBackgroundColor(bgColor)
        c.setPadding(marginPx, marginPx, marginPx, marginPx)

        if (page.isTail) {
            val tv = TextView(context)
            tv.text = "—— 本章完 ——\n\n点按进入下一章 ›"
            tv.textSize = fontSizeSp * 0.85f
            tv.setTextColor(textColor)
            tv.gravity = android.view.Gravity.CENTER
            tv.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            tv.setOnClickListener { onTailClick() }
            c.addView(tv)
            return
        }

        for (seg in page.segments) {
            val tv = TextView(context)
            tv.text = seg.text
            tv.textSize = if (seg.isTitle) fontSizeSp * 1.15f else fontSizeSp
            tv.setTextColor(textColor)
            tv.setLineSpacing(0f, lineSpacingMult)
            if (seg.isTitle) {
                tv.setTypeface(Typeface.SERIF, Typeface.BOLD)
            } else {
                tv.typeface = Typeface.SERIF
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = paraSpacingPx
            tv.layoutParams = lp
            c.addView(tv)
        }
        val filler = View(context)
        filler.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        c.addView(filler)
    }
}
