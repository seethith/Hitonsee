package com.par9uet.jm.ui.screens.readScreen
import com.par9uet.jm.ui.components.ReimuLoadingIndicator
import com.par9uet.jm.reader.readerPageKey

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.par9uet.jm.data.models.ComicPicImageState
import com.par9uet.jm.reader.ReaderImageException
import com.par9uet.jm.ui.viewModel.LoadedPageImage
import kotlinx.coroutines.CancellationException

private sealed interface ReaderImageUiState {
    data object Loading : ReaderImageUiState
    data class Success(val bitmap: ImageBitmap, val aspectRatio: Float) : ReaderImageUiState
    data class Failure(val reason: String) : ReaderImageUiState
}

/**
 * Renders one reader page. The parent passes [loadPage] from ComicReadViewModel —
 * this composable never service-locates the image pipeline.
 *
 * - 底层管线已内置多图床轮询、双节点竞速与卡顿救援，这里不再在超时后静默二次等待，避免双倍卡顿；
 * - 仅监听 [networkGeneration]：切换 Wi-Fi/蜂窝/VPN 后，已失败页面自动重拉，已成功页面不受影响；
 * - 点击“重试”只重试当前页，不唤醒屏外失败页抢占当前页网络并发槽。
 */
@Composable
fun ComicPicImage(
    modifier: Modifier = Modifier,
    comicPicImageState: ComicPicImageState,
    contentScale: ContentScale = ContentScale.FillBounds,
    networkGeneration: Long = 0L,
    loadPage: suspend (ComicPicImageState) -> LoadedPageImage,
) {
    val pageKey = comicPicImageState.readerPageKey()
    var retryToken by remember(pageKey) { mutableIntStateOf(0) }
    var lastObservedNetworkGeneration by remember(pageKey) { mutableLongStateOf(networkGeneration) }

    val imageState by produceState<ReaderImageUiState>(
        initialValue = ReaderImageUiState.Loading,
        key1 = pageKey,
        key2 = retryToken,
    ) {
        value = ReaderImageUiState.Loading
        try {
            val loaded = loadPage(comicPicImageState)
            value = ReaderImageUiState.Success(loaded.bitmap, loaded.aspectRatio)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            value = ReaderImageUiState.Failure(readerImageErrorMessage(error))
        }
    }

    LaunchedEffect(networkGeneration, imageState) {
        if (networkGeneration != lastObservedNetworkGeneration) {
            lastObservedNetworkGeneration = networkGeneration
            if (imageState is ReaderImageUiState.Failure) {
                retryToken++
            }
        }
    }

    Box(modifier = modifier) {
        when (val state = imageState) {
            ReaderImageUiState.Loading -> {
                ReimuLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            }

            is ReaderImageUiState.Failure -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(state.reason)
                    TextButton(onClick = { retryToken++ }) { Text("重试") }
                }
            }

            is ReaderImageUiState.Success -> {
                Image(
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale,
                    bitmap = state.bitmap,
                    contentDescription = "第${comicPicImageState.index + 1}张图片",
                )
            }
        }
    }
}

private fun readerImageErrorMessage(error: Throwable): String = when (error) {
    is ReaderImageException -> error.message ?: "图片加载失败"
    is OutOfMemoryError -> "内存不足，无法解码图片"
    else -> "图片加载失败：${error.message ?: "未知错误"}"
}
