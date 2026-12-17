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
    private val round: Boolean,
    private val getApplicationInfo: () -> Pair<ApplicationInfo, Closeable?>
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val (applicationInfo, closeable) = getApplicationInfo()
        val rawIcon = closeable.use { appIconLoader.loadIcon(applicationInfo) }
        val icon = if (round) roundBitmap(rawIcon) else rawIcon
        // Not sampled because we only load with one fixed size.
        return DrawableResult(icon.toDrawable(options.context.resources), false, DataSource.DISK)
    }

    private fun isWhitePixel(pixel: Int): Boolean {
        val a = (pixel ushr 24) and 0xFF
        if (a < 200) return false
        val r = (pixel ushr 16) and 0xFF
        val g = (pixel ushr 8) and 0xFF
        val b = pixel and 0xFF
        return r >= 230 && g >= 230 && b >= 230
    }

    private fun roundBitmap(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        val sampleX = (w * 0.14f).toInt().coerceIn(0, w - 1)
        val sampleY = (h * 0.14f).toInt().coerceIn(0, h - 1)
        val hasWhiteFrame = isWhitePixel(src.getPixel(sampleX, sampleY)) &&
            isWhitePixel(src.getPixel(w - 1 - sampleX, sampleY)) &&
            isWhitePixel(src.getPixel(sampleX, h - 1 - sampleY)) &&
            isWhitePixel(src.getPixel(w - 1 - sampleX, h - 1 - sampleY))

        val cropPct = if (hasWhiteFrame) 0.21f else 0.15f
        val radiusPct = if (hasWhiteFrame) 0.5f else 0.24f

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = min(w, h) * radiusPct
        canvas.drawRoundRect(dst, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val padX = (w * cropPct).toInt()
        val padY = (h * cropPct).toInt()
        val srcRect = Rect(padX, padY, (w - padX).coerceAtLeast(padX + 1), (h - padY).coerceAtLeast(padY + 1))
        canvas.drawBitmap(src, srcRect, dst, paint)
        return out
    }

    abstract class Factory<T : Any>(
        iconSize: Int,
        context: Context,
        shrinkNonAdaptiveIcons: Boolean = false,
        private val round: Boolean = true
    ) : Fetcher.Factory<T> {
        private val appIconLoader =
            AppIconLoader(iconSize, shrinkNonAdaptiveIcons, context)

        override fun create(data: T, options: Options, imageLoader: ImageLoader): Fetcher =
            AppIconFetcher(options, appIconLoader, round) { getApplicationInfo(data) }

        abstract fun getApplicationInfo(data: T): Pair<ApplicationInfo, Closeable?>
    }
}
