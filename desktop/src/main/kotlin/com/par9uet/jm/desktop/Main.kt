package com.par9uet.jm.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.par9uet.jm.desktop.ui.HitonseeDesktopApp
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Dimension
import java.lang.reflect.Proxy
import javax.swing.JComponent
import javax.swing.SwingUtilities

fun main() {
    System.setProperty("java.net.useSystemProxies", "true")
    System.setProperty("apple.awt.application.name", "Hitonsee")
    System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua")

    application {
        val windowState = rememberWindowState(
            size = DpSize(1240.dp, 840.dp),
            position = WindowPosition(Alignment.Center),
        )
        val appIcon = remember {
            runCatching {
                val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")
                stream?.use { bytes ->
                    val img = SkiaImage.makeFromEncoded(bytes.readBytes())
                    try {
                        BitmapPainter(img.toComposeImageBitmap())
                    } finally {
                        img.close()
                    }
                }
            }.getOrNull()
        }
        val windowKeyHandler = remember { mutableStateOf<((KeyEvent) -> Boolean)?>(null) }
        val windowMagnifyHandler = remember { mutableStateOf<((Double) -> Unit)?>(null) }

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "Hitonsee",
            icon = appIcon,
            onPreviewKeyEvent = { ev -> windowKeyHandler.value?.invoke(ev) ?: false },
        ) {
            window.minimumSize = Dimension(420, 620)

            // Attach native macOS Trackpad two-finger pinch-to-zoom listener via reflection
            // (zero compile-time Apple dependency so Windows builds cleanly too).
            DisposableEffect(window) {
                val installed = installMacMagnificationListener(window.rootPane) { delta ->
                    SwingUtilities.invokeLater {
                        windowMagnifyHandler.value?.invoke(delta)
                    }
                }
                onDispose { installed?.invoke() }
            }

            val isFullscreen = windowState.placement == WindowPlacement.Fullscreen
            HitonseeDesktopApp(
                isFullscreen = isFullscreen,
                onToggleFullscreen = {
                    windowState.placement = if (isFullscreen) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Fullscreen
                    }
                },
                onRegisterWindowKeyHandler = { handler -> windowKeyHandler.value = handler },
                onRegisterWindowMagnifyHandler = { handler -> windowMagnifyHandler.value = handler },
            )
        }
    }
}

private fun installMacMagnificationListener(
    component: JComponent?,
    onMagnify: (Double) -> Unit,
): (() -> Unit)? {
    if (component == null) return null
    if (!System.getProperty("os.name").lowercase().contains("mac")) return null
    return runCatching {
        val utilitiesClass = Class.forName("com.apple.eawt.event.GestureUtilities")
        val gestureListenerClass = Class.forName("com.apple.eawt.event.GestureListener")
        val magListenerClass = Class.forName("com.apple.eawt.event.MagnificationListener")
        val magEventClass = Class.forName("com.apple.eawt.event.MagnificationEvent")
        val getMagnification = magEventClass.getMethod("getMagnification")

        val proxy = Proxy.newProxyInstance(
            magListenerClass.classLoader,
            arrayOf(magListenerClass),
        ) { _, method, args ->
            if (method.name == "magnify" && args != null && args.isNotEmpty()) {
                val delta = (getMagnification.invoke(args[0]) as? Double) ?: 0.0
                if (delta != 0.0) onMagnify(delta)
            }
            null
        }
        val addMethod = utilitiesClass.getMethod("addGestureListenerTo", JComponent::class.java, gestureListenerClass)
        val removeMethod = utilitiesClass.getMethod("removeGestureListenerFrom", JComponent::class.java, gestureListenerClass)
        addMethod.invoke(null, component, proxy)
        val cleanup: () -> Unit = {
            runCatching { removeMethod.invoke(null, component, proxy) }
        }
        cleanup
    }.getOrNull()
}
