/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.recyclerview.widget.RecyclerView
import com.takisoft.preferencex.PreferenceFragmentCompat as TakisoftPreferenceFragmentCompat
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.foregroundCompat
import me.zhanghai.android.files.theme.custom.GlassThemeHelper
import me.zhanghai.android.files.util.getDrawableByAttr

abstract class PreferenceFragmentCompat : TakisoftPreferenceFragmentCompat() {
    // @see https://github.com/Gericop/Android-Support-Preference-V7-Fix/issues/201
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        if (preferenceScreen == null) {
            val preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
            setPreferenceScreen(preferenceScreen)
        }

        super.onViewCreated(view, savedInstanceState)

        val recyclerView = listView
        recyclerView.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(child: View) {
                    stylePreferenceItem(child)
                }

                override fun onChildViewDetachedFromWindow(child: View) {
                }
            }
        )
        for (i in 0 until recyclerView.childCount) {
            stylePreferenceItem(recyclerView.getChildAt(i))
        }
    }

    private fun stylePreferenceItem(view: View) {
        val isSlider = view.findViewById<View>(R.id.seekBar) != null
        val isPreference = view.findViewById<View>(android.R.id.summary) != null || isSlider
        if (!isPreference) {
            return
        }
        val context = view.context
        val d = context.resources.displayMetrics.density
        (view.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(
            (8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt()
        )
        if (!isSlider) {
            view.layoutParams?.height = context.resources.getDimensionPixelSize(
                R.dimen.two_line_list_item_height
            )
        }
        if (GlassThemeHelper.isGlassEnabled() && GlassThemeHelper.isLiquidStyle()) {
            GlassThemeHelper.applyItemGlass(view)
            view.foregroundCompat = context.getDrawableByAttr(
                android.R.attr.selectableItemBackground
            )
        }
    }

    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (parentFragmentManager.findFragmentByTag(DIALOG_FRAGMENT_TAG) == null
            && preference is ListPreference) {
            displayPreferenceDialog(MaterialListPreferenceDialogFragmentCompat(), preference.key)
        } else {
            super.onDisplayPreferenceDialog(preference)
        }
    }

    companion object {
        // @see PreferenceFragmentCompat.DIALOG_FRAGMENT_TAG
        private const val DIALOG_FRAGMENT_TAG = "androidx.preference.PreferenceFragment.DIALOG"
    }
}
