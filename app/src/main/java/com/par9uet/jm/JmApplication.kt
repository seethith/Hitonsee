package com.par9uet.jm

import android.app.Application
import android.os.Looper
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import com.par9uet.jm.di.appModule
import com.par9uet.jm.di.cacheModule
import com.par9uet.jm.di.coilModule
import com.par9uet.jm.di.comicModule
import com.par9uet.jm.di.databaseModule
import com.par9uet.jm.di.favoriteModule
import com.par9uet.jm.di.retrofitModule
import com.par9uet.jm.di.userModule
import com.par9uet.jm.image.JmImageHostHealthManager
import com.par9uet.jm.network.DeviceWebViewUserAgent
import com.par9uet.jm.network.DohManager
import com.par9uet.jm.network.EmbeddedClientManager
import com.par9uet.jm.network.registerDefaultNetworkChanges
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.utils.CrashLogRecorder
import okhttp3.ConnectionPool
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.context.startKoin

private val moduleList = listOf(
    appModule,
    coilModule,
    comicModule,
    retrofitModule,
    userModule,
    com.par9uet.jm.di.dinnerModule,
    com.par9uet.jm.di.notificationModule,
    databaseModule,
    favoriteModule,
    cacheModule,
)

class JmApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        CrashLogRecorder.install(this)
        AppHaptics.install(this)

        val koin = startKoin {
            androidContext(this@JmApplication)
            workManagerFactory()
            modules(moduleList)
        }.koin

        // WebSettings.getDefaultUserAgent() 会初始化系统 Chromium/WebView，必须在主线程执行；
        // 延后到主线程首个空闲帧再预热，避免进程重建首帧卡顿或遇到后台更新中的 WebView 引发冷启崩。
        // 预热完成前所有请求层都会通过 currentOrChromeFallback() 使用统一 Chrome UA。
        runCatching {
            Looper.getMainLooper().queue.addIdleHandler {
                DeviceWebViewUserAgent.warmUp(this)
                false
            }
        }

        registerDefaultNetworkChanges(this) {
            koin.get<DohManager>().onNetworkChanged()
            koin.get<ConnectionPool>().evictAll()
            koin.get<EmbeddedClientManager>().onNetworkChanged()
            koin.get<JmImageHostHealthManager>().onNetworkChanged()
        }
    }

    /**
     * 默认全局 ImageLoader 只服务阅读器加载动画等零散请求（首个使用者才触发创建）。
     * 封面管线走 CoverImageLoaderHolder 的独立实例（自建缓存上限与 OkHttp 连接池），
     * 不经过这里，两者互不影响。
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(ImageDecoderDecoder.Factory()) }
        .build()
}
