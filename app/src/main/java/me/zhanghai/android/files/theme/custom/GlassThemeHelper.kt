package me.zhanghai.android.files.theme.custom

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.graphics.ColorUtils
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.getColorByAttr
import me.zhanghai.android.files.util.valueCompat

object GlassThemeHelper {
    fun isGlassEnabled(): Boolean = Settings.GLASS_THEME.valueCompat

    fun isLiquidStyle(): Boolean = Settings.GLASS_STYLE.valueCompat == "liquid"

    fun applyWindowGlass(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                activity.setTranslucent(true)
            } catch (_: Throwable) {}
        }
        val window = activity.window ?: return
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)

        val alphaPct = Settings.GLASS_ALPHA.valueCompat.coerceIn(15, 85)
        val bgAlpha = (alphaPct * 255) / 100
        val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isLiquid = isLiquidStyle()

        // Neutral deep obsidian / frosted slate matching system dark apps
        val baseGradient = if (isDark) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb((bgAlpha + 35).coerceAtMost(245), 14, 15, 18),
                    Color.argb((bgAlpha + 45).coerceAtMost(250), 6, 7, 9)
                )
            )
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb((bgAlpha + 30).coerceAtMost(245), 242, 244, 248),
                    Color.argb((bgAlpha + 40).coerceAtMost(250), 232, 235, 240)
                )
            )
        }

        val sheenAlpha = if (isLiquid) (if (isDark) 14 else 55) else 0
        val glassBg = if (sheenAlpha > 0) {
            val sheen = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(sheenAlpha, 255, 255, 255), Color.TRANSPARENT)
            )
            LayerDrawable(arrayOf(baseGradient, sheen))
        } else {
            baseGradient
        }

        window.setBackgroundDrawable(glassBg)
        window.decorView.post {
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            clearOpaqueRootBackgrounds(content, 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setBackgroundBlurRadius(if (isLiquid) 56 else 32)
        }
    }

    private fun clearOpaqueRootBackgrounds(view: View?, depth: Int) {
        if (view == null || depth > 3) return
        val bg = view.background
        if (bg is ColorDrawable && Color.alpha(bg.color) >= 220) {
            view.setBackgroundColor(Color.TRANSPARENT)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                val name = child.javaClass.simpleName
                if (!name.contains("AppBar") && !name.contains("Toolbar") &&
                    !name.contains("Card") && !name.contains("Navigation") &&
                    !name.contains("Drawer")
                ) {
                    clearOpaqueRootBackgrounds(child, depth + 1)
                }
            }
        }
    }

    fun applyDrawerGlass(view: View) {
        if (!isGlassEnabled()) return
        view.background = null
    }

    private var itemBgState: Drawable.ConstantState? = null
    private var itemBgDark: Boolean = false
    private var itemBgLiquid: Boolean = false
    private var itemBgAlpha: Int = -1
    private var itemBgDensity: Float = -1f
    private var itemBgPrimary: Int = 0

    fun applyItemGlass(view: View) {
        if (!isGlassEnabled()) return
        val ctx = view.context
        val d = ctx.resources.displayMetrics.density
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isLiquid = isLiquidStyle()
        val alphaPct = Settings.GLASS_ALPHA.valueCompat.coerceIn(15, 85)
        val primaryColor = ctx.getColorByAttr(androidx.appcompat.R.attr.colorPrimary)
        if (itemBgState == null || itemBgDark != isDark || itemBgLiquid != isLiquid ||
            itemBgAlpha != alphaPct || itemBgDensity != d || itemBgPrimary != primaryColor
        ) {
            val baseAlpha = (140 + alphaPct).coerceIn(155, 228)
            val topCol = if (isDark) Color.argb(baseAlpha, 30, 31, 36)
            else Color.argb(baseAlpha, 255, 255, 255)
            val botCol = if (isDark) Color.argb(baseAlpha, 22, 23, 27)
            else Color.argb(baseAlpha, 242, 245, 250)
            val strokeCol = if (isDark) Color.argb(34, 255, 255, 255)
            else Color.argb(90, 255, 255, 255)

            val normalBg = (if (isLiquid) {
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topCol, botCol)
                )
            } else {
                val matteCol = if (isDark) Color.argb(baseAlpha, 26, 27, 31)
                else Color.argb(baseAlpha, 248, 249, 252)
                GradientDrawable().apply { setColor(matteCol) }
            }).apply {
                cornerRadius = 16f * d
                setStroke((1f * d).toInt().coerceAtLeast(1), strokeCol)
            }

            val checkedFill = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(
                    if (isDark) Color.rgb(26, 27, 31) else Color.rgb(248, 249, 252),
                    primaryColor,
                    0.32f
                ),
                (baseAlpha + 24).coerceAtMost(245)
            )
            val checkedStroke = ColorUtils.setAlphaComponent(primaryColor, 220)
            val checkedBg = GradientDrawable().apply {
                setColor(checkedFill)
                cornerRadius = 16f * d
                setStroke((1.5f * d).toInt().coerceAtLeast(2), checkedStroke)
            }

            itemBgState = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), checkedBg)
                addState(intArrayOf(android.R.attr.state_activated), checkedBg.constantState!!.newDrawable())
                addState(intArrayOf(), normalBg)
            }.constantState
            itemBgDark = isDark
            itemBgLiquid = isLiquid
            itemBgAlpha = alphaPct
            itemBgDensity = d
            itemBgPrimary = primaryColor
        }
        // A Drawable can only be attached to one view, so allocate a fresh instance per view from
        // the cached ConstantState instead of re-building the gradient every bind.
        view.background = itemBgState!!.newDrawable()
    }
}
