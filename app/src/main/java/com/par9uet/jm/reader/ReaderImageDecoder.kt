package com.par9uet.jm.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

internal data class DecodedReaderImage(
    val bitmap: Bitmap,
    val aspectRatio: Float,
)

private const val MAX_SOURCE_PIXELS = 80_000_000L

/** Performs a cheap format/bounds + tail-marker integrity check before a temporary source becomes durable cache. */
internal fun validateReaderSourceFile(file: File): Pair<Int, Int> {
    require(file.isFile && file.length() in 1..READER_MAX_SOURCE_BYTES) { "图片源文件无效" }
    validateImageContainerTail(file)
    return readBounds(file)
}

/**
 * Rejects obviously truncated JPEG/PNG/WebP downloads so Android's permissive BitmapFactory
 * never caches half-grey broken pages into durable disk cache.
 */
private fun validateImageContainerTail(file: File) {
    val length = file.length()
    if (length < 12L) return
    java.io.RandomAccessFile(file, "r").use { raf ->
        val header = ByteArray(12)
        raf.readFully(header)
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF

        // JPEG: SOI (FF D8) must have EOI (FF D9) near the end of the file
        if (b0 == 0xFF && b1 == 0xD8) {
            val tailLen = min(length, 64L).toInt()
            val tail = ByteArray(tailLen)
            raf.seek(length - tailLen)
            raf.readFully(tail)
            var foundEoi = false
            for (i in 0 until tailLen - 1) {
                if ((tail[i].toInt() and 0xFF) == 0xFF && (tail[i + 1].toInt() and 0xFF) == 0xD9) {
                    foundEoi = true
                    break
                }
            }
            require(foundEoi) { "JPEG 图片数据不完整" }
            return
        }

        // PNG: 89 50 4E 47 must contain IEND near the end of the file
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) {
            val tailLen = min(length, 32L).toInt()
            val tail = ByteArray(tailLen)
            raf.seek(length - tailLen)
            raf.readFully(tail)
            var foundIend = false
            for (i in 0..tailLen - 4) {
                if (tail[i] == 'I'.code.toByte() &&
                    tail[i + 1] == 'E'.code.toByte() &&
                    tail[i + 2] == 'N'.code.toByte() &&
                    tail[i + 3] == 'D'.code.toByte()
                ) {
                    foundIend = true
                    break
                }
            }
            require(foundIend) { "PNG 图片数据不完整" }
            return
        }

        // WebP: RIFF <u32le size> WEBP — actual file must cover declared RIFF payload
        if (b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == 'F'.code &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            val declaredPayload = (header[4].toLong() and 0xFF) or
                ((header[5].toLong() and 0xFF) shl 8) or
                ((header[6].toLong() and 0xFF) shl 16) or
                ((header[7].toLong() and 0xFF) shl 24)
            require(length >= declaredPayload + 8L) { "WebP 图片数据不完整" }
        }
    }
}

internal fun decodeReaderRawFile(
    file: File,
    page: ReaderPage,
    profile: ReaderDecodeProfile,
    validatedBounds: Pair<Int, Int>? = null,
): DecodedReaderImage {
    require(file.isFile && file.length() in 1..READER_MAX_SOURCE_BYTES) { "图片源文件无效" }
    val bounds = validatedBounds ?: readBounds(file)
    val segments = readerScrambleSegmentCount(page.comicId, page.scrambleId, page.speed, page.originSrc)
    val sampleSize = readerInitialDecodeSampleSize(bounds, profile, segments)
    val bitmap = try {
        BitmapFactory.decodeFile(file.absolutePath, decodeOptions(sampleSize, profile)) ?: error("图片解码为空")
    } catch (error: OutOfMemoryError) {
        decodeSampledForSeamRecovery(file.absolutePath, bounds, profile, sampleSize * 2)
    }
    return reorderAndScaleFallback(bitmap, bounds, segments, profile)
}

/** OOM fallback: a sampled decode still allows 1:1 reorder without per-segment filtering. */
private fun decodeSampledForSeamRecovery(
    path: String,
    bounds: Pair<Int, Int>,
    profile: ReaderDecodeProfile,
    minimumSample: Int,
): Bitmap {
    System.gc()
    val recoverySample = readerRegionSampleSize(
        width = bounds.first,
        height = bounds.second,
        maxPixels = MAX_SOURCE_PIXELS / 4,
        maxWidth = profile.maxWidth,
    ).coerceAtLeast(minimumSample)
    return BitmapFactory.decodeFile(path, decodeOptions(recoverySample, profile)) ?: error("图片解码为空")
}

internal fun decodeReaderDecodedFile(
    file: File,
    profile: ReaderDecodeProfile,
): DecodedReaderImage? {
    if (!file.isFile || file.length() !in 1..READER_MAX_SOURCE_BYTES) return null
    return try {
        val bounds = readBounds(file)
        // A decoded-cache file is already at the profile's target size. Never sample it again.
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions(1, profile))
            ?: return null
        DecodedReaderImage(bitmap, bounds.first.toFloat() / bounds.second.toFloat())
    } catch (_: RuntimeException) {
        null
    }
}

private fun reorderAndScaleFallback(
    source: Bitmap,
    bounds: Pair<Int, Int>,
    segments: Int,
    profile: ReaderDecodeProfile,
): DecodedReaderImage {
    val (width, height) = bounds
    var ordered = source
    if (segments > 0) {
        val ranges = scrambledSourceRanges(height, segments)
        val assembled = createBitmap(
            source.width,
            source.height,
            source.config ?: Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(assembled)
        val paint = Paint(Paint.DITHER_FLAG)
        var destinationTop = 0
        ranges.forEach { range ->
            val sourceTop = sampledBoundary(range.top, height, source.height)
            val sourceBottom = sampledBoundary(range.bottom, height, source.height)
            if (sourceBottom > sourceTop) {
                val rangeHeight = sourceBottom - sourceTop
                canvas.drawBitmap(
                    source,
                    Rect(0, sourceTop, source.width, sourceBottom),
                    Rect(0, destinationTop, source.width, destinationTop + rangeHeight),
                    paint,
                )
                destinationTop += rangeHeight
            }
        }
        require(destinationTop == source.height) { "图片分段重排高度不一致" }
        source.recycle()
        ordered = assembled
    }

    val targetSize = readerDecodedPageSize(width, height, profile.maxPixels, profile.maxWidth)
    if (ordered.width <= targetSize.first && ordered.height <= targetSize.second) {
        return DecodedReaderImage(ordered, width.toFloat() / height.toFloat())
    }
    val scaledSize = scaleDownSize(ordered.width, ordered.height, targetSize)
    if (scaledSize == (ordered.width to ordered.height)) {
        return DecodedReaderImage(ordered, width.toFloat() / height.toFloat())
    }
    val scaled = createBitmap(
        scaledSize.first,
        scaledSize.second,
        ordered.config ?: Bitmap.Config.ARGB_8888,
    )
    try {
        Canvas(scaled).drawBitmap(
            ordered,
            null,
            Rect(0, 0, scaled.width, scaled.height),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG),
        )
    } catch (error: Throwable) {
        scaled.recycle()
        throw error
    }
    ordered.recycle()
    return DecodedReaderImage(scaled, width.toFloat() / height.toFloat())
}

private fun readBounds(file: File): Pair<Int, Int> {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, options)
    return validateBounds(options.outWidth, options.outHeight)
}

private fun validateBounds(width: Int, height: Int): Pair<Int, Int> {
    require(width > 0 && height > 0) { "图片尺寸无效" }
    require(width.toLong() * height.toLong() <= MAX_SOURCE_PIXELS) { "图片尺寸过大" }
    return width to height
}

private fun scaleDownSize(
    sourceWidth: Int,
    sourceHeight: Int,
    targetSize: Pair<Int, Int>,
): Pair<Int, Int> {
    val scale = min(
        1.0,
        min(
            targetSize.first.toDouble() / sourceWidth,
            targetSize.second.toDouble() / sourceHeight,
        ),
    )
    return (sourceWidth * scale).roundToInt().coerceAtLeast(1) to
        (sourceHeight * scale).roundToInt().coerceAtLeast(1)
}

@Suppress("DEPRECATION")
private fun decodeOptions(
    sampleSize: Int,
    profile: ReaderDecodeProfile,
): BitmapFactory.Options = BitmapFactory.Options().apply {
    inSampleSize = sampleSize.coerceAtLeast(1)
    inScaled = false
    inPreferredConfig = if (profile.useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
}
