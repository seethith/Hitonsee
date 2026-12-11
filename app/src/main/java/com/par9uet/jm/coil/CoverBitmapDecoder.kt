package com.par9uet.jm.coil

import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.os.ParcelFileDescriptor
import coil.decode.DecodeResult
import coil.decode.DecodeUtils
import coil.decode.Decoder
import coil.decode.ImageSource
import coil.request.Options
import coil.size.Dimension
import com.par9uet.jm.core.concurrent.BackgroundWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * File-backed static covers: native scaling/orientation, optional low-RAM (RGB_565 for opaque
 * images) policy for dense grids, and a final immutable bitmap allocation.
 */
internal class CoverBitmapDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {
    override suspend fun decode(): DecodeResult = runInterruptible {
        var sampled = false
        // Coil's disk snapshot already owns this file. Avoid copying compressed data into a
        // Java byte array; the source stays open until Coil finishes the whole decode request.
        val input = ImageDecoder.createSource(source.file().toFile())
        val bitmap = ImageDecoder.decodeBitmap(input) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val targetWidth = (options.size.width as? Dimension.Pixels)?.px
            val targetHeight = (options.size.height as? Dimension.Pixels)?.px
            var multiplier = when {
                targetWidth == null && targetHeight == null -> 1.0
                targetWidth == null -> targetHeight!! / height.toDouble()
                targetHeight == null -> targetWidth / width.toDouble()
                else -> DecodeUtils.computeSizeMultiplier(width, height, targetWidth, targetHeight, options.scale)
            }
            if (options.allowInexactSize) multiplier = multiplier.coerceAtMost(1.0)
            sampled = multiplier < 1.0
            if (multiplier != 1.0) {
                decoder.setTargetSize(
                    (width * multiplier).roundToInt().coerceAtLeast(1),
                    (height * multiplier).roundToInt().coerceAtLeast(1),
                )
            }
            decoder.allocator = if (options.config == Bitmap.Config.HARDWARE) {
                ImageDecoder.ALLOCATOR_HARDWARE
            } else {
                ImageDecoder.ALLOCATOR_SOFTWARE
            }
            // Dense grid covers opt into MEMORY_POLICY_LOW_RAM (RGB_565 for opaque JPEGs/WebPs),
            // halving memory/VRAM footprint while detail views keep full precision.
            decoder.memorySizePolicy = if (options.allowRgb565) {
                ImageDecoder.MEMORY_POLICY_LOW_RAM
            } else {
                ImageDecoder.MEMORY_POLICY_DEFAULT
            }
            decoder.isUnpremultipliedRequired = !options.premultipliedAlpha
            options.colorSpace?.let(decoder::setTargetColorSpace)
        }
        bitmap.density = options.context.resources.displayMetrics.densityDpi
        DecodeResult(BitmapDrawable(options.context.resources, bitmap), sampled)
    }
}

/**
 * 本地封面缩略图缓存（`common/thumbs/{key}.webp`）。
 * 首次解原图后在后台生成最大 480x640 的 WebP，供之后的网格请求直接解码。
 */
internal class CoverThumbnailCache(
    private val directory: File,
    private val scope: CoroutineScope,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val writerContext: CoroutineContext = BackgroundWork(Dispatchers.IO.limitedParallelism(1)).context,
) {
    private val inFlightWrites = ConcurrentHashMap.newKeySet<String>()
    private val writeSlots = Semaphore(MAX_OUTSTANDING_WRITES)
    private val writesSinceTrim = AtomicInteger(0)
    private val generation = AtomicLong()
    private val publishLock = Any()

    fun isEligibleSize(options: Options): Boolean {
        // Only grid cards (lowRam / allowRgb565) use thumbnails; detail hero covers keep full-res.
        if (!options.allowRgb565) return false
        val targetW = (options.size.width as? Dimension.Pixels)?.px
        val targetH = (options.size.height as? Dimension.Pixels)?.px
        if (targetW == null && targetH == null) return false
        return (targetW == null || targetW <= MAX_THUMB_WIDTH) &&
            (targetH == null || targetH <= MAX_THUMB_HEIGHT)
    }

    fun getIfPresent(cacheKey: String): File? {
        val file = fileFor(cacheKey) ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        // Touch mtime for LRU trimming on best-effort basis.
        runCatching { file.setLastModified(System.currentTimeMillis()) }
        return file
    }

    /**
     * Open only a descriptor while Coil still owns the source. The worker can read the file
     * after Coil closes its snapshot or unlinks a temporary source.
     */
    fun scheduleWriteFromOriginal(cacheKey: String, sourceFile: File) {
        val target = fileFor(cacheKey) ?: return
        if (target.isFile && target.length() > 0L) return
        if (!writeSlots.tryAcquire()) return
        if (!inFlightWrites.add(cacheKey)) {
            writeSlots.release()
            return
        }
        val writeGeneration = generation.get()
        val source = runCatching { ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
        if (source == null) {
            inFlightWrites.remove(cacheKey)
            writeSlots.release()
            return
        }
        scope.launch(writerContext) {
            try {
                if (writeThumbnail(target, source, writeGeneration) &&
                    writesSinceTrim.incrementAndGet() >= TRIM_EVERY_N_WRITES
                ) {
                    writesSinceTrim.set(0)
                    trimToMaxBytes()
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                // Thumbnail generation is best effort.
            }
        }.invokeOnCompletion {
            // Completion also runs when cancellation prevents the worker from starting.
            runCatching { source.close() }
            inFlightWrites.remove(cacheKey)
            writeSlots.release()
        }
    }

    fun clear() {
        synchronized(publishLock) {
            generation.incrementAndGet()
            runCatching { directory.listFiles()?.forEach { it.delete() } }
        }
    }

    private suspend fun writeThumbnail(target: File, source: ParcelFileDescriptor, writeGeneration: Long): Boolean {
        val length = source.statSize
        if (length <= MIN_SOURCE_BYTES_TO_THUMBNAIL || generation.get() != writeGeneration) return false
        if (!directory.exists()) directory.mkdirs()
        val input = ImageDecoder.createSource { AssetFileDescriptor(source.dup(), 0, length) }
        val bitmap = ImageDecoder.decodeBitmap(input) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val scale = minOf(
                MAX_THUMB_WIDTH / w.toDouble(),
                MAX_THUMB_HEIGHT / h.toDouble(),
                1.0,
            )
            if (scale < 1.0) {
                decoder.setTargetSize(
                    (w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1),
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
        }
        try {
            coroutineContext.ensureActive()
            val tmp = File.createTempFile("cover-", ".tmp", directory)
            try {
                val written = tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, it) }
                coroutineContext.ensureActive()
                return written && synchronized(publishLock) {
                    generation.get() == writeGeneration && tmp.renameTo(target)
                }
            } finally {
                tmp.delete()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun trimToMaxBytes() {
        val files = directory.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        val targetBytes = (maxBytes * 8L) / 10L
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= targetBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    private fun fileFor(cacheKey: String): File? {
        if (!cacheKey.startsWith(COVER_KEY_PREFIX)) return null
        val id = cacheKey.removePrefix(COVER_KEY_PREFIX)
        if (id.isEmpty() || !id.all { it.isDigit() }) return null
        return File(directory, "$id.webp")
    }

    companion object {
        const val MAX_THUMB_WIDTH = 480
        const val MAX_THUMB_HEIGHT = 640
        private const val COVER_KEY_PREFIX = "jm-cover-"
        private const val WEBP_QUALITY = 82
        private const val MIN_SOURCE_BYTES_TO_THUMBNAIL = 24L * 1024L
        private const val DEFAULT_MAX_BYTES = 96L * 1024L * 1024L
        private const val MAX_OUTSTANDING_WRITES = 4
        private const val TRIM_EVERY_N_WRITES = 32
    }
}
