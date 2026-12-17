package me.zhanghai.android.files.filelist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.zhanghai.android.files.R

class FileListDividerItemDecoration(
    context: Context,
    startInsetDp: Float = 72f
) : RecyclerView.ItemDecoration() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.glass_divider)
        strokeWidth = context.resources.displayMetrics.density * 0.75f
    }
    private val startInset = context.resources.displayMetrics.density * startInsetDp
    private val endInset = context.resources.displayMetrics.density * 16f

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val lm = parent.layoutManager
        if (lm is GridLayoutManager && lm.spanCount > 1) return
        val isRtl = parent.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        val left = parent.paddingLeft + if (isRtl) endInset else startInset
        val right = parent.width - parent.paddingRight - if (isRtl) startInset else endInset
        if (right <= left) return
        val childCount = parent.childCount
        for (i in 0 until childCount - 1) {
            val child = parent.getChildAt(i)
            val params = child.layoutParams as RecyclerView.LayoutParams
            val y = (child.bottom + params.bottomMargin + child.translationY)
            c.drawLine(left, y, right, y, paint)
        }
    }
}
