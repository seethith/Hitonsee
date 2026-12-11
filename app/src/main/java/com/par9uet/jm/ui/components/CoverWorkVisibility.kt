package com.par9uet.jm.ui.components

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.platform.LocalContext
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.size.Precision
import com.par9uet.jm.coil.CoverBackupUrlParameter
import com.par9uet.jm.coil.CoverRouteCheckParameter
import com.par9uet.jm.coil.CoverWorkGate
import com.par9uet.jm.coil.CoverWorkGateParameter
import com.par9uet.jm.coil.jmCoverCacheKey
import com.par9uet.jm.ui.models.LocalRemoteImageHost
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Retained pager pages keep their state, but only pages intersecting the viewport load covers. */
internal val LocalCoverWorkActive = compositionLocalOf { true }
internal val LocalCoverInViewport = compositionLocalOf { true }

/** Grid precomposition/premeasurement must not start offscreen image requests. */
@Composable
internal fun rememberVisibleCoverKeys(state: LazyGridState): State<Set<Any>> = remember(state) {
    derivedStateOf(structuralEqualityPolicy()) { state.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key } }
}

/** Read visibility inside the item: a new row must not invalidate the grid's content DSL. */
@Composable
internal fun CoverViewportItem(
    visibleKeys: State<Set<Any>>,
    itemKey: Any,
    content: @Composable () -> Unit,
) {
    val visible by remember(visibleKeys, itemKey) { coverItemVisibility(visibleKeys, itemKey) }
    CompositionLocalProvider(LocalCoverInViewport provides visible, content = content)
}

internal fun coverItemVisibility(visibleKeys: State<Set<Any>>, itemKey: Any): State<Boolean> =
    derivedStateOf(structuralEqualityPolicy()) { itemKey in visibleKeys.value }

internal fun isCoverPageVisible(page: Int, currentPage: Int, offsetFraction: Float): Boolean =
    kotlin.math.abs(currentPage - page + offsetFraction) < 1f

/**
 * 列表静止且可见封面加载空闲后，分两阶段预热可视区下方封面：
 * 1. **磁盘预解码**：对下方 1–2 行已命中本地磁盘缓存的封面做低开销内存预解码（瞬时出图）。
 * 2. **视口前方 1 屏网络预热**：对尚未落盘的前方最多 [MAX_LOOKAHEAD_NETWORK_COVERS] 张封面做低优先级
 *    静默预拉；一旦用户恢复滑动或前台出现新的可见封面请求，立刻中止让路。
 */
@Composable
internal fun PrefetchDiskCoversBelowViewport(
    gridState: LazyGridState,
    itemCount: Int,
    comicIdAt: (Int) -> Int?,
) {
    val env = LocalCoverPipelineEnvironment.current ?: return
    val active = LocalCoverWorkActive.current
    val remoteHost = LocalRemoteImageHost.current
    val context = LocalContext.current
    val currentComicIdAt by rememberUpdatedState(comicIdAt)

    LaunchedEffect(gridState, active, itemCount, remoteHost, env.imageLoader, env.networkGeneration) {
        if (!active || itemCount <= 0) return@LaunchedEffect
        snapshotFlow {
            if (gridState.isScrollInProgress) null
            else {
                val visible = gridState.layoutInfo.visibleItemsInfo
                val last = visible.lastOrNull() ?: return@snapshotFlow null
                val columns = visible.groupBy { it.offset.y }.values
                    .maxOfOrNull { it.size }
                    ?.coerceIn(1, 12) ?: 3
                Triple(last.index, last.size.width, columns)
            }
        }.distinctUntilChanged().collectLatest { anchor ->
            if (anchor == null) return@collectLatest
            // Only warm covers after visible requests have completed and the viewport has settled.
            env.foregroundWork.awaitIdle()
            if (gridState.isScrollInProgress) return@collectLatest
            val (lastIndex, itemW, columns) = anchor
            val targetW = bucketCoverDimensionPx(itemW.coerceAtLeast(180))
            val targetH = bucketCoverDimensionPx((targetW * 4) / 3)
            val prefetchCount = (columns * 2).coerceIn(6, 18)
            val gate = CoverWorkGate(active = true, visible = true, scrolling = false)
            val start = (lastIndex + 1).coerceAtLeast(0)
            val end = minOf(itemCount - 1, lastIndex + prefetchCount)
            val uncachedComicIds = mutableListOf<Int>()
            for (index in start..end) {
                if (gridState.isScrollInProgress) break
                val comicId = currentComicIdAt(index) ?: continue
                val url = env.resolver.coverUrls(comicId, remoteHost).firstOrNull() ?: continue
                val cacheKey = jmCoverCacheKey(comicId)
                val result = env.imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data(url)
                        .memoryCacheKey(cacheKey)
                        .diskCacheKey(cacheKey)
                        .networkCachePolicy(CachePolicy.DISABLED)
                        .allowRgb565(true)
                        .precision(Precision.INEXACT)
                        .size(targetW, targetH)
                        .setParameter(CoverWorkGateParameter, gate, memoryCacheKey = null)
                        .build()
                )
                if (result is ErrorResult && uncachedComicIds.size < MAX_LOOKAHEAD_NETWORK_COVERS) {
                    uncachedComicIds += comicId
                }
            }
            if (uncachedComicIds.isEmpty() || gridState.isScrollInProgress || env.foregroundWork.isBusy) {
                return@collectLatest
            }
            delay(LOOKAHEAD_NETWORK_SETTLE_MS)
            // 空闲态 2 路受控并发静默预热下方封面，一旦恢复滑动或前台出现可见请求立即让路。
            val nextIdx = AtomicInteger(0)
            coroutineScope {
                repeat(minOf(LOOKAHEAD_NETWORK_PARALLELISM, uncachedComicIds.size)) {
                    launch {
                        while (true) {
                            if (gridState.isScrollInProgress || env.foregroundWork.isBusy) break
                            val i = nextIdx.getAndIncrement()
                            if (i >= uncachedComicIds.size) break
                            val comicId = uncachedComicIds[i]
                            val urls = env.resolver.coverUrls(comicId, remoteHost)
                            val primaryUrl = urls.firstOrNull() ?: continue
                            val backupUrl = urls.getOrNull(1)
                            val cacheKey = jmCoverCacheKey(comicId)
                            env.imageLoader.execute(
                                ImageRequest.Builder(context)
                                    .data(primaryUrl)
                                    .memoryCacheKey(cacheKey)
                                    .diskCacheKey(cacheKey)
                                    .networkCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .allowRgb565(true)
                                    .precision(Precision.INEXACT)
                                    .size(targetW, targetH)
                                    .setParameter(CoverWorkGateParameter, gate, memoryCacheKey = null)
                                    .setParameter(CoverBackupUrlParameter, backupUrl, memoryCacheKey = null)
                                    .setParameter(
                                        CoverRouteCheckParameter,
                                        { env.resolver.shouldSkipCoolingCandidate(primaryUrl, urls.drop(1)) },
                                        memoryCacheKey = null,
                                    )
                                    .build()
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_LOOKAHEAD_NETWORK_COVERS = 8
private const val LOOKAHEAD_NETWORK_PARALLELISM = 2
private const val LOOKAHEAD_NETWORK_SETTLE_MS = 150L
