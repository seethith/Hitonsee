package com.par9uet.jm.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.par9uet.jm.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

sealed interface PinShortcutResult {
    data object Requested : PinShortcutResult
    data object Unsupported : PinShortcutResult
    data class Failed(val reason: String) : PinShortcutResult
}

/**
 * 从系统相册 URI 安全解码并中心裁剪为正方形图标，避免高分辨率原图 OOM。
 */
suspend fun decodeSquareShortcutBitmap(
    context: Context,
    uri: Uri,
    targetSizePx: Int = 288,
): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        val minEdge = min(bounds.outWidth, bounds.outHeight)
        while (minEdge / (sampleSize * 2) >= targetSizePx) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        } ?: return@runCatching null

        val orientation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                resolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }

        val oriented = applyExifOrientation(raw, orientation)
        val cropped = centerCropSquare(oriented, targetSizePx)
        if (oriented !== raw) raw.recycle()
        if (cropped !== oriented) oriented.recycle()
        cropped
    }.getOrNull()
}

private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        else -> return source
    }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

internal fun centerCropSquare(source: Bitmap, targetSizePx: Int): Bitmap {
    val size = min(source.width, source.height).coerceAtLeast(1)
    val left = max(0, (source.width - size) / 2)
    val top = max(0, (source.height - size) / 2)
    val srcRect = Rect(left, top, left + size, top + size)
    val dstRect = Rect(0, 0, targetSizePx, targetSizePx)
    val out = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(source, srcRect, dstRect, paint)
    return out
}

fun isPinShortcutSupported(context: Context): Boolean =
    runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }.getOrDefault(false)

/**
 * 利用系统固定快捷方式，在桌面创建一个自定义图片和名称的入口。
 * 因 Android 限制，主应用图标无法运行时替换为相册图，固定快捷方式是最稳定的原生方案。
 */
fun pinCustomLauncherShortcut(
    context: Context,
    label: String,
    bitmap: Bitmap,
): PinShortcutResult {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return PinShortcutResult.Failed("请输入快捷方式名称")
    if (!isPinShortcutSupported(context)) return PinShortcutResult.Unsupported

    return runCatching {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val shortcut = ShortcutInfoCompat.Builder(
            context,
            "hitonsee_custom_${System.currentTimeMillis()}",
        )
            .setShortLabel(trimmed)
            .setLongLabel(trimmed)
            .setIcon(IconCompat.createWithAdaptiveBitmap(bitmap))
            .setIntent(launchIntent)
            .build()

        val accepted = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        if (accepted) PinShortcutResult.Requested else PinShortcutResult.Unsupported
    }.getOrElse { error ->
        PinShortcutResult.Failed(error.message ?: "创建桌面快捷方式失败")
    }
}
