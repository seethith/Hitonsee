package com.par9uet.jm.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.decode.DataSource
import coil.request.ImageRequest
import coil.size.Precision
import com.par9uet.jm.coil.CoverBackupUrlParameter
import com.par9uet.jm.coil.CoverHostParameter
import com.par9uet.jm.coil.CoverImageHostResolver
import com.par9uet.jm.coil.CoverRouteCheckParameter
import com.par9uet.jm.coil.nextCoverCandidateUrl
import com.par9uet.jm.image.ImageHostFailureKind
import com.par9uet.jm.image.classifyImageHostFailure
import com.par9uet.jm.image.normalizeJmImageHost
import org.koin.compose.getKoin

/**
 * 走优化后的封面网络管线（DoH / CDN Header / 测速排序 / 镜像自动回退 / 统一缓存键）的用户头像组件。
 */
@Composable
fun JmUserAvatar(
    avatar: String,
    remoteHost: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    imageLoader: ImageLoader? = null,
    resolver: CoverImageHostResolver? = null,
) {
    val context = LocalContext.current
    val sharedEnv = LocalCoverPipelineEnvironment.current
    val activeResolver = resolver ?: sharedEnv?.resolver ?: getKoin().get()
    val activeImageLoader = imageLoader ?: sharedEnv?.imageLoader ?: currentCoverImageLoader()
    val networkGeneration = if (resolver == null && sharedEnv != null) {
        sharedEnv.networkGeneration
    } else {
        activeResolver.networkGeneration.collectAsState().value
    }

    var attemptedUrls by remember(avatar, remoteHost, networkGeneration) {
        mutableStateOf(emptySet<String>())
    }
    val candidateUrls = remember(avatar, remoteHost, networkGeneration, activeResolver, attemptedUrls) {
        activeResolver.avatarUrls(avatar, remoteHost)
    }
    val candidateUrl = nextCoverCandidateUrl(candidateUrls, attemptedUrls)
    val cacheKey = remember(avatar, activeResolver) { activeResolver.avatarCacheKey(avatar) }

    val request = remember(context, candidateUrl, cacheKey, candidateUrls, attemptedUrls) {
        candidateUrl?.let { url ->
            val remainingMirrors = candidateUrls.filter { it != url && it !in attemptedUrls }
            ImageRequest.Builder(context)
                .data(url)
                .memoryCacheKey(cacheKey)
                .diskCacheKey(cacheKey)
                .crossfade(150)
                .setParameter(CoverHostParameter, normalizeJmImageHost(url), memoryCacheKey = null)
                .setParameter(CoverBackupUrlParameter, remainingMirrors.firstOrNull(), memoryCacheKey = null)
                .setParameter(
                    CoverRouteCheckParameter,
                    { activeResolver.shouldSkipCoolingCandidate(url, remainingMirrors) },
                    memoryCacheKey = null,
                )
                .precision(Precision.INEXACT)
                .build()
        }
    }

    val painter = rememberAsyncImagePainter(
        model = request,
        imageLoader = activeImageLoader,
        contentScale = contentScale,
        onState = { state ->
            when (state) {
                is AsyncImagePainter.State.Success -> {
                    val loadedUrl = candidateUrl
                    if (loadedUrl != null && state.result.dataSource == DataSource.NETWORK) {
                        activeResolver.recordHealthy(loadedUrl)
                    }
                }

                is AsyncImagePainter.State.Error -> {
                    val failedUrl = candidateUrl
                    if (failedUrl != null) {
                        val failureKind = classifyImageHostFailure(state.result.throwable)
                        if (failureKind == ImageHostFailureKind.HOST_FAILURE) {
                            activeResolver.recordHostFailure(failedUrl)
                        }
                        if (failureKind != ImageHostFailureKind.CANCELLED && failedUrl !in attemptedUrls) {
                            attemptedUrls = attemptedUrls + failedUrl
                        }
                    }
                }

                else -> Unit
            }
        },
    )

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (painter.state !is AsyncImagePainter.State.Success) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxSize(0.56f),
            )
        }
        Image(
            painter = painter,
            contentDescription = if (painter.state is AsyncImagePainter.State.Success) contentDescription else null,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
