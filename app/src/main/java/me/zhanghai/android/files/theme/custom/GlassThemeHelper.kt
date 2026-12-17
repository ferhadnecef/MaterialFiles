package me.zhanghai.android.files.theme.custom

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import me.zhanghai.android.files.settings.Settings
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
        // Map slider 15..85 to rich translucent glass tint so it looks great even when OEM blocks wallpaper
        val bgAlpha = (alphaPct * 255) / 100
        val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isLiquid = isLiquidStyle()

        val baseGradient = if (isDark) {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.argb(bgAlpha, 14, 24, 36),
                    Color.argb(bgAlpha, 10, 14, 22),
                    Color.argb(bgAlpha, 18, 28, 34)
                )
            )
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.argb(bgAlpha, 215, 232, 248),
                    Color.argb(bgAlpha, 236, 242, 250),
                    Color.argb(bgAlpha, 220, 238, 240)
                )
            )
        }

        val glowAlpha = if (isLiquid) (if (isDark) 75 else 110) else (if (isDark) 35 else 55)
        val glowTop = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                if (isDark) Color.argb(glowAlpha, 45, 160, 175) else Color.argb(glowAlpha, 255, 255, 255),
                Color.TRANSPARENT
            )
        )
        val glowBottom = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(
                if (isDark) Color.argb(glowAlpha / 2, 190, 145, 65) else Color.argb(glowAlpha / 2, 140, 195, 235),
                Color.TRANSPARENT
            )
        )

        val glassBg = LayerDrawable(arrayOf(baseGradient, glowTop, glowBottom))
        window.setBackgroundDrawable(glassBg)
        window.decorView.post {
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            clearOpaqueRootBackgrounds(content, 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setBackgroundBlurRadius(if (isLiquid) 60 else 32)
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
                    !name.contains("Card") && !name.contains("NavigationView")
                ) {
                    clearOpaqueRootBackgrounds(child, depth + 1)
                }
            }
        }
    }

    fun applyItemGlass(view: View) {
        if (!isGlassEnabled() || !isLiquidStyle()) return
        val ctx = view.context
        val d = ctx.resources.displayMetrics.density
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val alphaPct = Settings.GLASS_ALPHA.valueCompat.coerceIn(15, 85)
        val cardAlpha = ((alphaPct * 0.52f) * 255 / 100).toInt().coerceIn(28, 165)
        val topCol = if (isDark) Color.argb((cardAlpha + 34).coerceAtMost(255), 255, 255, 255)
        else Color.argb((cardAlpha + 48).coerceAtMost(255), 255, 255, 255)
        val botCol = if (isDark) Color.argb(cardAlpha, 20, 28, 40)
        else Color.argb(cardAlpha, 230, 240, 252)
        val strokeCol = if (isDark) Color.argb(85, 255, 255, 255)
        else Color.argb(145, 255, 255, 255)

        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topCol, botCol)).apply {
            cornerRadius = 16f * d
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeCol)
        }
        view.background = bg
    }
}
