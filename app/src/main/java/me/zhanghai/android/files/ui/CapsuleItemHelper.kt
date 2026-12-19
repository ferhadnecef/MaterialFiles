/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.ui

import android.view.View
import android.view.ViewGroup
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView
import me.zhanghai.android.files.R
import me.zhanghai.android.files.theme.custom.GlassThemeHelper
import me.zhanghai.android.files.util.getDimensionPixelSizeByAttr
import kotlin.math.roundToInt

object CapsuleItemHelper {
    private const val HORIZONTAL_MARGIN_DP = 8f
    private const val VERTICAL_MARGIN_DP = 3f

    fun applyMargins(view: View) {
        val density = view.resources.displayMetrics.density
        val horizontalMargin = (HORIZONTAL_MARGIN_DP * density).roundToInt()
        val verticalMargin = (VERTICAL_MARGIN_DP * density).roundToInt()
        (view.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(
            horizontalMargin, verticalMargin, horizontalMargin, verticalMargin
        )
    }

    fun applyHeight(view: View) {
        view.layoutParams?.height = view.resources.getDimensionPixelSize(
            R.dimen.two_line_list_item_height
        )
    }

    fun applyTabListTopPadding(recyclerView: RecyclerView) {
        if (!GlassThemeHelper.isGlassEnabled()) {
            return
        }
        val context = recyclerView.context
        val verticalMargin = (VERTICAL_MARGIN_DP * context.resources.displayMetrics.density)
            .roundToInt()
        val rowPitch = context.resources.getDimensionPixelSize(
            R.dimen.two_line_list_item_height
        ) + 2 * verticalMargin
        val actionBarSize = context.getDimensionPixelSizeByAttr(
            androidx.appcompat.R.attr.actionBarSize
        )
        recyclerView.updatePadding(top = (rowPitch - actionBarSize).coerceAtLeast(0))
    }
}
