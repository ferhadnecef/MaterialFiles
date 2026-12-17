/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.theme.custom

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatActivity
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.recreateCompat
import me.zhanghai.android.files.compat.setThemeCompat
import me.zhanghai.android.files.compat.themeResIdCompat
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.theme.night.NightModeHelper
import me.zhanghai.android.files.util.SimpleActivityLifecycleCallbacks
import me.zhanghai.android.files.util.valueCompat

object CustomThemeHelper {
    private val activityBaseThemes = mutableMapOf<Activity, Int>()
    private val activityGlassApplied = mutableMapOf<Activity, Boolean>()
    private val activityGlassStyle = mutableMapOf<Activity, String>()
    private val activityGlassAlpha = mutableMapOf<Activity, Int>()
    private val activityFontScale = mutableMapOf<Activity, Int>()

    fun initialize(application: Application) {
        application.registerActivityLifecycleCallbacks(object : SimpleActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                check(activityBaseThemes.containsKey(activity)) {
                    "Activity must extend AppActivity: $activity"
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                activityBaseThemes.remove(activity)
                activityGlassApplied.remove(activity)
                activityGlassStyle.remove(activity)
                activityGlassAlpha.remove(activity)
                activityFontScale.remove(activity)
            }
        })
    }

    fun apply(activity: Activity) {
        val baseThemeRes = activity.themeResIdCompat
        activityBaseThemes[activity] = baseThemeRes
        val customThemeRes = getCustomThemeRes(baseThemeRes, activity)
        activity.setThemeCompat(customThemeRes)
        val applyGlass = shouldApplyGlass(baseThemeRes, activity)
        activityGlassApplied[activity] = applyGlass
        activityGlassStyle[activity] = Settings.GLASS_STYLE.valueCompat
        activityGlassAlpha[activity] = Settings.GLASS_ALPHA.valueCompat
        activityFontScale[activity] = Settings.FONT_SCALE_PCT.valueCompat
        if (applyGlass) {
            activity.theme.applyStyle(R.style.ThemeOverlay_MaterialFiles_Glass, true)
            GlassThemeHelper.applyWindowGlass(activity)
        }
    }

    fun sync() {
        for ((activity, baseThemeRes) in activityBaseThemes.entries.toList()) {
            val currentThemeRes = activity.themeResIdCompat
            val customThemeRes = getCustomThemeRes(baseThemeRes, activity)
            val glassChanged = activityGlassApplied[activity] != shouldApplyGlass(baseThemeRes, activity) ||
                (shouldApplyGlass(baseThemeRes, activity) && (
                    activityGlassStyle[activity] != Settings.GLASS_STYLE.valueCompat ||
                    activityGlassAlpha[activity] != Settings.GLASS_ALPHA.valueCompat
                ))
            val fontScaleChanged = activityFontScale[activity] != Settings.FONT_SCALE_PCT.valueCompat
            if (currentThemeRes != customThemeRes || glassChanged || fontScaleChanged) {
                // Ignore ".Black" theme changes when not in night mode.
                if (!glassChanged && !fontScaleChanged && !NightModeHelper.isInNightMode(activity as AppCompatActivity)
                    && isBlackThemeChange(currentThemeRes, customThemeRes, activity)) {
                    continue
                }
                if (glassChanged || fontScaleChanged) {
                    activity.recreate()
                } else if (activity is OnThemeChangedListener) {
                    (activity as OnThemeChangedListener).onThemeChanged(customThemeRes)
                } else {
                    activity.recreateCompat()
                }
            }
        }
    }

    private fun shouldApplyGlass(@StyleRes baseThemeRes: Int, context: Context): Boolean {
        if (!Settings.GLASS_THEME.valueCompat) return false
        val name = context.resources.getResourceEntryName(baseThemeRes)
        return !name.contains("Translucent") && !name.contains("Immersive")
    }

    private fun getCustomThemeRes(@StyleRes baseThemeRes: Int, context: Context): Int {
        val resources = context.resources
        val baseThemeName = resources.getResourceName(baseThemeRes)
        val customThemeName = if (Settings.MATERIAL_DESIGN_3.valueCompat) {
            val defaultThemeName = resources.getResourceEntryName(R.style.Theme_MaterialFiles)
            val material3ThemeName =
                resources.getResourceEntryName(R.style.Theme_MaterialFiles_Material3)
            baseThemeName.replace(defaultThemeName, material3ThemeName)
        } else {
            val themeColorName =
                resources.getResourceEntryName(Settings.THEME_COLOR.valueCompat.resourceId)
            "$baseThemeName.$themeColorName"
        } + if (Settings.BLACK_NIGHT_MODE.valueCompat) ".Black" else ""
        return resources.getIdentifier(customThemeName, null, null)
    }

    private fun isBlackThemeChange(
        @StyleRes themeRes1: Int,
        @StyleRes themeRes2: Int,
        context: Context
    ): Boolean {
        val resources = context.resources
        val themeName1 = resources.getResourceName(themeRes1)
        val themeName2 = resources.getResourceName(themeRes2)
        return themeName1 == "$themeName2.Black" || themeName2 == "$themeName1.Black"
    }

    interface OnThemeChangedListener {
        fun onThemeChanged(@StyleRes theme: Int)
    }
}
