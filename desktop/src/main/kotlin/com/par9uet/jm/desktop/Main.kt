package com.par9uet.jm.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.lang.reflect.Proxy
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.SwingUtilities

fun main() {
    System.setProperty("sun.awt.noerasebackground", "true")
    System.setProperty("java.net.preferIPv4Stack", "true")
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
        var isDarkTheme by remember { mutableStateOf(true) }

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "Hitonsee",
            icon = appIcon,
            onPreviewKeyEvent = { ev -> windowKeyHandler.value?.invoke(ev) ?: false },
        ) {
            window.minimumSize = Dimension(420, 620)

            // Sync AWT/Skia backing surfaces & native OS title bar (eliminates white resize strip on macOS/Windows
            // and applies native dark title bar on Windows 10/11 via DwmSetWindowAttribute).
            LaunchedEffect(window, isDarkTheme) {
                val bg = if (isDarkTheme) Color(0x00, 0x00, 0x00) else Color(0xF7, 0xF8, 0xFA)
                applyAwtWindowBackground(window, bg)
                SwingUtilities.invokeLater {
                    applyAwtWindowBackground(window, bg)
                    applyNativeWindowTheme(window, isDarkTheme)
                }
                delay(250L)
                SwingUtilities.invokeLater {
                    applyAwtWindowBackground(window, bg)
                    applyNativeWindowTheme(window, isDarkTheme)
                }
            }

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
                onDarkThemeChanged = { dark -> isDarkTheme = dark },
            )
        }
    }
}

private fun applyAwtWindowBackground(window: JFrame, color: Color) {
    runCatching {
        window.background = color
        window.rootPane?.background = color
        window.contentPane?.background = color
        window.layeredPane?.background = color
        applyBackgroundRecursively(window, color)
    }
}

private fun applyBackgroundRecursively(component: Component, color: Color) {
    component.background = color
    if (component is Container) {
        for (child in component.components) {
            applyBackgroundRecursively(child, color)
        }
    }
}

private interface Dwmapi : Library {
    fun DwmSetWindowAttribute(
        hwnd: Pointer,
        dwAttribute: Int,
        pvAttribute: Pointer,
        cbAttribute: Int,
    ): Int
}

private fun applyNativeWindowTheme(window: JFrame, darkTheme: Boolean) {
    val os = System.getProperty("os.name").lowercase()
    when {
        os.contains("win") -> runCatching {
            val hwnd = Native.getComponentPointer(window) ?: return@runCatching
            val dwm = Native.load("dwmapi", Dwmapi::class.java)
            val darkFlag = IntByReference(if (darkTheme) 1 else 0)
            // Windows 10 20H1+ & Windows 11
            dwm.DwmSetWindowAttribute(hwnd, 20, darkFlag.pointer, 4)
            // Older Windows 10 (1903/1909) fallback
            dwm.DwmSetWindowAttribute(hwnd, 19, darkFlag.pointer, 4)
            // Windows 11 exact pure-black OLED caption bar & crisp text (COLORREF = 0x00BBGGRR)
            val captionColor = IntByReference(if (darkTheme) 0x00000000 else 0x00FAF8F7)
            val textColor = IntByReference(if (darkTheme) 0x00F7F3F2 else 0x00181311)
            val borderColor = IntByReference(if (darkTheme) 0x0026201E else 0x00E6DCD8)
            dwm.DwmSetWindowAttribute(hwnd, 35, captionColor.pointer, 4)
            dwm.DwmSetWindowAttribute(hwnd, 36, textColor.pointer, 4)
            dwm.DwmSetWindowAttribute(hwnd, 34, borderColor.pointer, 4)
        }
        os.contains("mac") -> runCatching {
            window.rootPane?.putClientProperty("apple.awt.fullWindowContent", true)
            window.rootPane?.putClientProperty("apple.awt.transparentTitleBar", true)
            window.rootPane?.putClientProperty("apple.awt.windowTitleVisible", false)
            window.rootPane?.putClientProperty(
                "apple.awt.windowAppearance",
                if (darkTheme) "NSAppearanceNameDarkAqua" else "NSAppearanceNameAqua",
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
