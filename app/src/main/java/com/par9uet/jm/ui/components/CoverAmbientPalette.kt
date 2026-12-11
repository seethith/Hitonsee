package com.par9uet.jm.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import com.par9uet.jm.coil.CoverImageHostResolver
import com.par9uet.jm.coil.jmCoverCacheKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.getKoin
import kotlin.math.roundToInt

/** 从漫画封面提取的低饱和氛围配色：保证暗/浅色模式下均克制耐看且不牺牲文字对比度。 */
@Immutable
internal data class CoverAmbientPalette(
    /** 详情页顶部的柔和氛围光晕色。 */
    val glow: Color,
    /** 主按钮/微光点缀用的对比度安全强调色（适配暗色/浅色主题）。 */
    val accent: Color,
    /** 强调色按钮上的文字色。 */
    val onAccent: Color,
)

/**
 * 异步从封面共享缓存中以极小尺寸（48x64）采样提取主氛围色：
 * - 与主封面共用 [jmCoverCacheKey]，零额外网络开销；
 * - 全程在 [Dispatchers.Default] 计算，不阻塞首帧与滚动；
 * - 黑白漫画或色彩极低时返回 null，平滑回退主题默认 primary。
 */
@Composable
internal fun rememberCoverAmbientPalette(
    comicId: Int,
    remoteHost: String?,
    isDark: Boolean,
): CoverAmbientPalette? {
    val context = LocalContext.current
    val imageLoader = currentCoverImageLoader()
    val resolver: CoverImageHostResolver = getKoin().get()
    val coverUrl = remember(comicId, remoteHost) {
        resolver.coverUrls(comicId, remoteHost).firstOrNull()
    }
    var palette by remember(comicId, isDark) { mutableStateOf<CoverAmbientPalette?>(null) }

    LaunchedEffect(comicId, coverUrl, isDark) {
        if (coverUrl == null) {
            palette = null
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.Default) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(coverUrl)
                    .memoryCacheKey(jmCoverCacheKey(comicId))
                    .memoryCachePolicy(CachePolicy.READ_ONLY)
                    .diskCacheKey(jmCoverCacheKey(comicId))
                    .size(48, 64)
                    .precision(Precision.INEXACT)
                    .allowHardware(false)
                    .build()
                val result = imageLoader.execute(request) as? SuccessResult ?: return@runCatching null
                val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@runCatching null
                extractAmbientPaletteFromBitmap(bitmap, isDark)
            }.getOrNull()
        }
        palette = extracted
    }
    return palette
}

/** 12 色相桶加权采样，剔除纯黑/纯白/脏灰像素，并收口至高级低饱和度氛围区间。 */
internal fun extractAmbientPaletteFromBitmap(
    bitmap: Bitmap,
    isDark: Boolean,
): CoverAmbientPalette? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null

    val stepX = (width / 24).coerceAtLeast(1)
    val stepY = (height / 32).coerceAtLeast(1)
    val bucketWeight = FloatArray(12)
    val bucketHueSum = FloatArray(12)
    val bucketSatSum = FloatArray(12)
    val hsl = FloatArray(3)
    var totalWeight = 0f

    var y = 0
    while (y < height) {
        val centerYWeight = 1f - kotlin.math.abs(y / height.toFloat() - 0.45f) * 0.5f
        var x = 0
        while (x < width) {
            val pixel = bitmap.getPixel(x, y)
            if ((pixel ushr 24) >= 200) {
                ColorUtils.colorToHSL(pixel, hsl)
                val hue = hsl[0]
                val sat = hsl[1]
                val light = hsl[2]
                // 跳过纯黑、纯白与低饱和灰
                if (sat >= 0.16f && light in 0.14f..0.88f) {
                    val weight = (sat * sat) * (1f - kotlin.math.abs(light - 0.52f)) * centerYWeight
                    val bucket = ((hue / 30f).toInt()).coerceIn(0, 11)
                    bucketWeight[bucket] += weight
                    bucketHueSum[bucket] += hue * weight
                    bucketSatSum[bucket] += sat * weight
                    totalWeight += weight
                }
            }
            x += stepX
        }
        y += stepY
    }

    // 黑白/灰阶封面返回 null，回退主题色
    if (totalWeight < 1.2f) return null

    var bestBucket = 0
    var bestWeight = bucketWeight[0]
    for (i in 1 until 12) {
        if (bucketWeight[i] > bestWeight) {
            bestWeight = bucketWeight[i]
            bestBucket = i
        }
    }
    if (bestWeight <= 0f) return null

    val dominantHue = (bucketHueSum[bestBucket] / bestWeight).coerceIn(0f, 360f)
    val dominantSat = (bucketSatSum[bestBucket] / bestWeight).coerceIn(0f, 1f)

    // 严格克制的电影感氛围色阶：既保留封面情绪，又绝不刺眼、不失可读性
    val glowHsl = floatArrayOf(
        dominantHue,
        dominantSat.coerceIn(0.35f, 0.65f),
        if (isDark) 0.52f else 0.62f,
    )
    val accentHsl = floatArrayOf(
        dominantHue,
        dominantSat.coerceIn(0.32f, 0.56f),
        if (isDark) 0.76f else 0.40f,
    )
    val glowColor = Color(ColorUtils.HSLToColor(glowHsl))
    val accentColor = Color(ColorUtils.HSLToColor(accentHsl))
    val onAccentColor = if (isDark) {
        // 暗色模式下强调色为高明度柔彩，使用深炭黑文字保证 >= 7:1 对比度
        val darkTextHsl = floatArrayOf(dominantHue, 0.24f, 0.11f)
        Color(ColorUtils.HSLToColor(darkTextHsl))
    } else {
        Color.White
    }
    return CoverAmbientPalette(
        glow = glowColor,
        accent = accentColor,
        onAccent = onAccentColor,
    )
}
