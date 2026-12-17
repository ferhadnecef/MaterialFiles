package me.zhanghai.android.files.theme.custom

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat

object GlassThemeHelper {
    fun isGlassEnabled(): Boolean = Settings.GLASS_THEME.valueCompat

    fun isLiquidStyle(): Boolean = Settings.GLASS_STYLE.valueCompat == "liquid"

    fun applyWindowGlass(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.setTranslucent(true)
        }
        val window = activity.window ?: return
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setFormat(PixelFormat.TRANSLUCENT)
        val alphaPct = Settings.GLASS_ALPHA.valueCompat.coerceIn(15, 85)
        val alpha = (alphaPct * 255) / 100
        val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val bgColor = if (isDark) {
            Color.argb(alpha, 13, 17, 23)
        } else {
            Color.argb(alpha, 240, 246, 252)
        }
        window.setBackgroundDrawable(ColorDrawable(bgColor))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setBackgroundBlurRadius(if (isLiquidStyle()) 60 else 32)
        }
    }

    fun applyItemGlass(view: View) {
        if (!isGlassEnabled() || !isLiquidStyle()) return
        val ctx = view.context
        val d = ctx.resources.displayMetrics.density
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val alphaPct = Settings.GLASS_ALPHA.valueCompat.coerceIn(15, 85)
        val cardAlpha = ((alphaPct * 0.45f) * 255 / 100).toInt().coerceIn(24, 150)
        val topCol = if (isDark) Color.argb((cardAlpha + 26).coerceAtMost(255), 255, 255, 255)
        else Color.argb((cardAlpha + 40).coerceAtMost(255), 255, 255, 255)
        val botCol = if (isDark) Color.argb(cardAlpha, 22, 28, 38)
        else Color.argb(cardAlpha, 232, 240, 250)
        val strokeCol = if (isDark) Color.argb(64, 255, 255, 255)
        else Color.argb(120, 255, 255, 255)

        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topCol, botCol)).apply {
            cornerRadius = 16f * d
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeCol)
        }
        view.background = bg
    }
}
