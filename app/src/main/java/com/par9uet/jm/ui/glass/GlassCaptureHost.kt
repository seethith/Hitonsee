package com.par9uet.jm.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry
import com.par9uet.jm.ui.models.LocalCoverPageKey

/**
 * Pure Compose layered container hosting a page's [sourceContent] and [overlayContent]
 * in a single composition tree (zero AndroidView / nested ComposeView / RenderNode /
 * RuntimeShader overhead). All CompositionLocals flow through natively; [LocalCoverPageKey]
 * continues to default to the current [NavBackStackEntry] id when unset.
 */
@Composable
fun GlassCaptureHost(
    modifier: Modifier = Modifier,
    backdropMode: GlassBackdropMode = GlassBackdropMode.Blur,
    sourceContent: @Composable () -> Unit,
    overlayContent: @Composable () -> Unit,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedBackdropMode = backdropMode
    val coverPageKey = LocalCoverPageKey.current
        ?: (LocalLifecycleOwner.current as? NavBackStackEntry)?.id
    val backgroundColor = MaterialTheme.colorScheme.background

    CompositionLocalProvider(LocalCoverPageKey provides coverPageKey) {
        Box(modifier = modifier.background(backgroundColor)) {
            Box(modifier = Modifier.fillMaxSize()) {
                sourceContent()
            }
            Box(modifier = Modifier.fillMaxSize()) {
                overlayContent()
            }
        }
    }
}
