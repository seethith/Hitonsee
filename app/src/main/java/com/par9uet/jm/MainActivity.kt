package com.par9uet.jm

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.par9uet.jm.coil.CoverImageLoaderHolder
import com.par9uet.jm.reader.ReaderImagePipeline
import com.par9uet.jm.ui.theme.AppTheme
import com.par9uet.jm.utils.log
import org.koin.core.context.GlobalContext

class MainActivity : ComponentActivity() {
    // 手机锁屏后强制退到后台：解锁回到桌面，而不是直接回到本应用前台。
    // 仅在 onStart..onStop 前台窗口期内注册，并校验当前屏幕确实处于熄屏状态，
    // 彻底避免应用在后台被系统冻结期间积压的延迟 ACTION_SCREEN_OFF 在重新打开时补发导致闪退回桌面。
    private var screenOffReceiverRegistered = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_OFF) return
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            val powerManager = getSystemService(PowerManager::class.java)
            if (powerManager?.isInteractive == true) {
                log("MainActivity", "ignored stale ACTION_SCREEN_OFF while screen is interactive")
                return
            }
            log("MainActivity", "screen off while foreground -> moveTaskToBack")
            moveTaskToBack(true)
        }
    }

    /**
     * 应用锁：窗口失焦即上锁。部分机型上「回桌面再立刻点回来」可能不完整投递
     * ON_PAUSE，或状态尚未重组；失焦比生命周期更早、更稳。
     */
    private var onWindowFocusLost: (() -> Unit)? = null
    private var volumeKeyHandler: ((KeyEvent) -> Boolean)? = null
    private var volumeKeyHandlerOwner: Any? = null

    fun setOnWindowFocusLostListener(listener: (() -> Unit)?) {
        onWindowFocusLost = listener
    }

    fun setVolumeKeyHandler(handler: ((KeyEvent) -> Boolean)?) {
        volumeKeyHandlerOwner = null
        volumeKeyHandler = handler
    }

    fun setVolumeKeyHandler(owner: Any, handler: (KeyEvent) -> Boolean) {
        volumeKeyHandlerOwner = owner
        volumeKeyHandler = handler
    }

    fun clearVolumeKeyHandler(owner: Any) {
        if (volumeKeyHandlerOwner === owner) {
            volumeKeyHandlerOwner = null
            volumeKeyHandler = null
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            volumeKeyHandler?.invoke(event) == true
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) onWindowFocusLost?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 进程被系统回收后，传入过期 savedInstanceState 会在嵌套 GlassCaptureHost + NavHost 恢复链上
        // 引发闪退或进入依赖内存 ViewModel 的空白子页；阅读进度已由 ReaderResumeManager 持久化，
        // 丢弃旧状态并以干净冷启动恢复阅读会话更稳定。
        if (savedInstanceState != null) {
            log("MainActivity", "discarded stale savedInstanceState after process recreation")
        }
        super.onCreate(null)

        enableEdgeToEdge()
        setContent {
            AppTheme {
                CompositionLocalProvider(
                    LocalMinimumInteractiveComponentSize provides Dp.Unspecified
                ) {
                    App()
                }
            }
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        // onCreate 已显式丢弃过期 savedInstanceState；这里同样拦截，避免 ActivityThread 在
        // onStart 之后仍把旧进程的 viewHierarchyState 强行恢复到新 Compose/Glass 视图树。
        log("MainActivity", "ignored stale savedInstanceState in onRestoreInstanceState")
    }

    override fun onRestoreInstanceState(
        savedInstanceState: Bundle?,
        persistentState: PersistableBundle?,
    ) {
        log("MainActivity", "ignored stale savedInstanceState in persistent onRestoreInstanceState")
    }

    override fun onStart() {
        super.onStart()
        if (!screenOffReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            screenOffReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        super.onStop()
        if (!isChangingConfigurations) {
            // 退入后台后主动释放可从本地磁盘毫秒重建的位图内存缓存，显著降低后台被系统 LMK 杀进程的概率。
            GlobalContext.getOrNull()?.let { koin ->
                runCatching { koin.getOrNull<ReaderImagePipeline>()?.clearMemoryCache() }
                runCatching { koin.getOrNull<CoverImageLoaderHolder>()?.clearMemoryCache() }
            }
        }
    }

    override fun onDestroy() {
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        super.onDestroy()
    }

    internal fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            1001
        )
    }
}
