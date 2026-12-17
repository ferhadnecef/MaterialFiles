/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.coil

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.drawable.toDrawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import me.zhanghai.android.appiconloader.AppIconLoader
import java.io.Closeable
import kotlin.math.min

class AppIconFetcher(
    private val options: Options,
    private val appIconLoader: AppIconLoader,
    private val getApplicationInfo: () -> Pair<ApplicationInfo, Closeable?>
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val (applicationInfo, closeable) = getApplicationInfo()
        val rawIcon = closeable.use { appIconLoader.loadIcon(applicationInfo) }
        val icon = roundBitmap(rawIcon)
        // Not sampled because we only load with one fixed size.
        return DrawableResult(icon.toDrawable(options.context.resources), false, DataSource.DISK)
    }

    private fun roundBitmap(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = min(w, h) * 0.24f
        canvas.drawRoundRect(dst, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        // Crop outer 16% safe-zone padding so adaptive icons don't show a white square border.
        val padX = (w * 0.16f).toInt()
        val padY = (h * 0.16f).toInt()
        val srcRect = Rect(padX, padY, (w - padX).coerceAtLeast(padX + 1), (h - padY).coerceAtLeast(padY + 1))
        canvas.drawBitmap(src, srcRect, dst, paint)
        return out
    }

    abstract class Factory<T : Any>(
        iconSize: Int,
        context: Context,
        shrinkNonAdaptiveIcons: Boolean = false
    ) : Fetcher.Factory<T> {
        private val appIconLoader =
            AppIconLoader(iconSize, shrinkNonAdaptiveIcons, context)

        override fun create(data: T, options: Options, imageLoader: ImageLoader): Fetcher =
            AppIconFetcher(options, appIconLoader) { getApplicationInfo(data) }

        abstract fun getApplicationInfo(data: T): Pair<ApplicationInfo, Closeable?>
    }
}
