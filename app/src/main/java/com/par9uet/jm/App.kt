package com.par9uet.jm

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import android.content.Context
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.navigation.RetainedMainNavigation
import com.par9uet.jm.ui.models.ComicDetailLoader
import com.par9uet.jm.ui.models.ComicDetailOpener
import com.par9uet.jm.ui.models.LocalComicDetailLoader
import com.par9uet.jm.ui.models.LocalComicDetailOpener
import com.par9uet.jm.ui.models.LocalRemoteImageHost
import com.par9uet.jm.ui.viewModel.ComicDetailViewModel
import coil.ImageLoader
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.repository.ComicRepository
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.startup.PostStartupCoordinator
import com.par9uet.jm.security.BiometricAuthHelper
import com.par9uet.jm.storage.LocalSettingManager
import com.par9uet.jm.storage.ReadHistoryManager
import com.par9uet.jm.storage.ReaderResumeManager
import com.par9uet.jm.storage.ReaderResumeSession
import com.par9uet.jm.storage.RemoteConfigPreferences
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.core.ToastManager
import com.par9uet.jm.ui.components.JmCoverImage
import com.par9uet.jm.ui.components.AppSnackbarHost
import com.par9uet.jm.ui.glass.GlassCaptureHost
import com.par9uet.jm.ui.glass.GlassModal
import com.par9uet.jm.ui.screens.AppLockScreen
import com.par9uet.jm.ui.screens.AppScreen
import com.par9uet.jm.ui.screens.NsfwWarningDialog
import com.par9uet.jm.ui.screens.ProvideTabletLayout
import com.par9uet.jm.ui.screens.SettingsUnavailableScreen
import com.par9uet.jm.ui.screens.TabletLayoutPromptDialog
import com.par9uet.jm.ui.screens.WelcomeScreen
import com.par9uet.jm.ui.models.LocalTabletLayoutPromptPending
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.koin.compose.getKoin
import org.koin.compose.viewmodel.koinActivityViewModel

@Composable
fun App(
    toastManager: ToastManager = getKoin().get(),
    localSettingManager: LocalSettingManager = getKoin().get(),
    postStartupCoordinator: PostStartupCoordinator = getKoin().get(),
    remoteConfigPreferences: RemoteConfigPreferences = getKoin().get(),
    connectionModeStatus: com.par9uet.jm.core.model.ConnectionModeStatus = getKoin().get(),
) {
    val appLock by localSettingManager.appLock.collectAsState()
    val securityLoadBlocked by localSettingManager.securityLoadBlocked.collectAsState()
    val onboardingCompleted by localSettingManager.onboardingCompleted.collectAsState()
    val nsfwWarningDismissed by localSettingManager.nsfwWarningDismissed.collectAsState()
    val miscSettings by localSettingManager.misc.collectAsState()
    // Temporary Keystore/storage outages must not look like a fresh unlocked install.
    // An enabled app lock always outranks onboarding: restoring a file that reopens onboarding
    // must not become a path around the existing credential (see applyLocalSetting).
    val showOnboarding = !onboardingCompleted && !securityLoadBlocked && !appLock.enabled
    var isLocked by remember { mutableStateOf(appLock.enabled || securityLoadBlocked) }
    // 仅当用户在「本次离开前台之后」完成解锁才允许继续用；回前台且仍启用锁则强制上锁。
    // 解决「回桌面再立刻点回来」时不完整投递 ON_PAUSE、或重组晚于 ON_RESUME 导致的漏锁。
    val unlockedAfterLeave = remember { mutableStateOf(false) }
    var sessionNsfwDismissed by remember { mutableStateOf(nsfwWarningDismissed) }

    // 这里只读选首屏所需的小块本地状态。网络、历史、图标入口、通知渠道与账号工作都等首帧
    // 交还给用户之后，由 PostStartupCoordinator 启动，不和首帧的 CPU/磁盘工作抢资源。
    // 同一作用域内先声明先启动：下面这个 effect 先于绘制完成回调与权限请求运行。
    LaunchedEffect(Unit) {
        withFrameNanos { }
        postStartupCoordinator.start()
    }

    LaunchedEffect(appLock.enabled) {
        if (!appLock.enabled && !securityLoadBlocked) {
            isLocked = false
        } else if (appLock.enabled && !unlockedAfterLeave.value) {
            // 存储后到：启用锁后仍须停在锁屏，不能因首帧时 enabled 尚未就绪而放行。
            isLocked = true
        }
    }
    LaunchedEffect(securityLoadBlocked) {
        if (securityLoadBlocked) isLocked = true
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val appLockEnabled = appLock.enabled
    val lockActivity = LocalContext.current.findActivity()
    DisposableEffect(lifecycleOwner, appLockEnabled, lockActivity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    if (BiometricAuthHelper.isPromptInFlight) return@LifecycleEventObserver
                    unlockedAfterLeave.value = false
                    if (appLockEnabled) isLocked = true
                }
                Lifecycle.Event.ON_RESUME, Lifecycle.Event.ON_START -> {
                    if (appLockEnabled && !unlockedAfterLeave.value) isLocked = true
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        lockActivity?.setOnWindowFocusLostListener {
            if (BiometricAuthHelper.isPromptInFlight) return@setOnWindowFocusLostListener
            // 窗口失焦（回桌面/多任务）与 pause 互补；系统对话框导致的短暂失焦
            // 不在此处理：仅当已离开 RESUMED 或即将 pause 时由生命周期分支兜底。
            if (lockActivity.lifecycle.currentState == Lifecycle.State.RESUMED) {
                // 仍 RESUMED 且失焦：多半是系统对话框，不加锁。
                return@setOnWindowFocusLostListener
            }
            unlockedAfterLeave.value = false
            if (appLockEnabled) isLocked = true
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            lockActivity?.setOnWindowFocusLostListener(null)
        }
    }

    // FLAG_SECURE only while actually locked. ON_PAUSE already flips isLocked before the
    // window freezes, so recents cannot capture unlocked content; unlocked usage may screenshot.
    val secureWindowContext = LocalContext.current
    DisposableEffect(isLocked) {
        val window = secureWindowContext.findActivity()?.window
        if (window != null) {
            if (isLocked) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        onDispose { }
    }

    val showAppLock = !securityLoadBlocked && appLock.enabled && isLocked
    val showNsfwDialog = !securityLoadBlocked && !showAppLock && !showOnboarding &&
        !sessionNsfwDismissed && !nsfwWarningDismissed

    // 首帧后上报绘制完成并请求通知权限。它与上面的启动 effect 同一作用域、后声明，
    // 因此在启动链开跑之后才执行；引导页与锁屏页不提权。
    val context = LocalContext.current
    var localModeColdNoticeShown by remember { mutableStateOf(false) }
    LaunchedEffect(showOnboarding, showAppLock, securityLoadBlocked) {
        withFrameNanos { }
        context.findActivity()?.let { activity ->
            activity.reportFullyDrawn()
            if (!showOnboarding && !showAppLock && !securityLoadBlocked) {
                activity.requestNotificationPermissionIfNeeded()
                if (!localModeColdNoticeShown && connectionModeStatus.isLocalMode) {
                    localModeColdNoticeShown = true
                    toastManager.showAsync("当前处于本地收藏模式")
                }
            }
        }
    }

    // Main content first, lock/onboarding/security overlay after: lock must win z-order
    // if a frame ever composes both (recents restore, HyperOS resume animation).
    ProvideTabletLayout(
        tabletLayoutEnabled = miscSettings.tabletLayoutEnabled,
        onSeedTabletLayout = { detected -> localSettingManager.seedTabletLayoutEnabled(detected) },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
        // 远端图片主机是 App 级环境值：在这里读一次，组件与页面只消费环境值，
        // 避免每个看图的地方各自依赖 storage 端口。
        val remoteImageHost by remoteConfigPreferences.remoteImageHost.collectAsState()
        val koin = getKoin()
        val detailLoader = remember(koin) {
            ComicDetailLoader { id ->
                withContext(Dispatchers.IO) {
                    val outcome = runCatching { koin.get<ComicRepository>().getComicDetail(id) }
                    // runCatching 会连 CancellationException 一起吞掉，把它当成"详情获取失败"
                    // 会让协程取消无法传播（经典坑）。必须原样抛出。
                    outcome.exceptionOrNull()?.let { error ->
                        if (error is CancellationException) throw error
                    }
                    when (val result = outcome.getOrNull()) {
                        is NetWorkResult.Success -> result.data
                        else -> null
                    }
                }
            }
        }
        val coverLoaderHolder = remember(koin) { koin.get<com.par9uet.jm.coil.CoverImageLoaderHolder>() }
        val coverHostResolver = remember(koin) { koin.get<com.par9uet.jm.coil.CoverImageHostResolver>() }
        val activeCoverLoader by coverLoaderHolder.loader.collectAsState()
        val coverNetworkGeneration by coverHostResolver.networkGeneration.collectAsState()
        val coverPipelineEnv = remember(
            activeCoverLoader,
            coverHostResolver,
            coverNetworkGeneration,
            coverLoaderHolder.foregroundWork,
        ) {
            com.par9uet.jm.ui.components.CoverPipelineEnvironment(
                imageLoader = activeCoverLoader,
                resolver = coverHostResolver,
                networkGeneration = coverNetworkGeneration,
                foregroundWork = coverLoaderHolder.foregroundWork,
            )
        }
        CompositionLocalProvider(
            LocalRemoteImageHost provides remoteImageHost,
            LocalComicDetailLoader provides detailLoader,
            com.par9uet.jm.ui.components.LocalCoverPipelineEnvironment provides coverPipelineEnv,
        ) {
            RetainedMainNavigation(visible = !showOnboarding && !showAppLock && !securityLoadBlocked) { mainNavController ->
                // 在根上准备"打开详情"的编排：先用列表项预置详情状态，再导航。
                // ui/components 只读 CompositionLocal，不依赖 ViewModel。
                val comicDetailViewModel: ComicDetailViewModel = koinActivityViewModel()
                val detailOpener = remember(mainNavController, comicDetailViewModel) {
                    ComicDetailOpener { comic ->
                        comicDetailViewModel.prepareDetail(comic)
                        mainNavController.navigate("comicDetail/${comic.id}")
                    }
                }
                CompositionLocalProvider(LocalComicDetailOpener provides detailOpener) {
                    MainAppContent(
                        mainNavController = mainNavController,
                        localSettingManager = localSettingManager,
                        toastManager = toastManager,
                        showNsfwDialog = showNsfwDialog,
                        onNsfwDismissed = { sessionNsfwDismissed = true },
                    )
                }
            }
        }
        when {
            securityLoadBlocked -> SettingsUnavailableScreen(
                onRetry = { localSettingManager.reloadSettings() }
            )

            showOnboarding -> WelcomeScreen(
                onComplete = {
                    val enabled = localSettingManager.appLock.value.enabled
                    isLocked = enabled
                    unlockedAfterLeave.value = !enabled
                }
            )

            showAppLock -> AppLockScreen(
                onUnlock = {
                    isLocked = false
                    unlockedAfterLeave.value = true
                }
            )
        }
        }
    }
}

@Composable
private fun MainAppContent(
    mainNavController: NavHostController,
    localSettingManager: LocalSettingManager,
    toastManager: ToastManager,
    showNsfwDialog: Boolean,
    onNsfwDismissed: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val appScope = rememberCoroutineScope()
    val koin = getKoin()

    val readerResumeManager = remember(koin) { koin.get<ReaderResumeManager>() }
    var pendingResumeSession by remember { mutableStateOf<ReaderResumeSession?>(null) }
    var pendingResumeTitle by remember { mutableStateOf<String?>(null) }
    val currentBackStackEntry by mainNavController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route

    // 阅读中途进程退出或被系统回收后，冷启动不再强制跳转阅读器，而是展示轻量的可选恢复浮条。
    LaunchedEffect(Unit) {
        withFrameNanos { }
        kotlinx.coroutines.delay(260)
        val route = mainNavController.currentDestination?.route
        if (route != null && !route.startsWith("tab")) return@LaunchedEffect
        val session = readerResumeManager.peekResumable() ?: return@LaunchedEffect
        val resolvedTitle = session.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: runCatching {
                koin.get<ReadHistoryManager>().seriesComicForChapter(session.chapterId)?.name
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        pendingResumeTitle = resolvedTitle
        pendingResumeSession = session
    }

    // 用户开始浏览其他页面（详情、阅读、搜索等）后，自动收起并清除旧的恢复提示。
    LaunchedEffect(currentRoute) {
        val activeSession = pendingResumeSession ?: return@LaunchedEffect
        if (currentRoute != null && !currentRoute.startsWith("tab")) {
            pendingResumeSession = null
            pendingResumeTitle = null
            readerResumeManager.clearIfChapter(activeSession.chapterId, activeSession.localOnly)
        }
    }

    // 已移除剪贴板自动检测：避免前台自动读取系统剪贴板带来系统提示打扰与误识别，
    // 需提取车牌号时由用户在搜索页点击「提取编码」手动触发。
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        toastManager.message.collect { text ->
            // Central transient-feedback policy: every message is visible for ~5 seconds.
            // Indefinite duration keeps the current snackbar on screen until the timeout
            // cancels it, so queued messages display in order without overwriting.
            withTimeoutOrNull(5_000L) {
                snackbarHostState.showSnackbar(
                    message = text,
                    actionLabel = null,
                    duration = SnackbarDuration.Indefinite,
                )
            }
        }
    }

    // 夜间 401 引导进本地模式。
    val nightLocalModePrompt: com.par9uet.jm.session.NightLocalModePrompt = getKoin().get()
    val localModeCoordinator: com.par9uet.jm.session.LocalModeCoordinator = getKoin().get()
    val localModeStatus: com.par9uet.jm.core.model.ConnectionModeStatus = getKoin().get()
    LaunchedEffect(localModeCoordinator, localModeStatus) {
        localModeStatus.isLocalModeFlow.collect { isLocal ->
            if (isLocal) {
                while (localModeStatus.isLocalMode) {
                    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        localModeCoordinator.exitLocalModeIfOffPeak()
                    }
                    kotlinx.coroutines.delay(60_000L)
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner, localModeCoordinator) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appScope.launch { localModeCoordinator.exitLocalModeIfOffPeak() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var nightLocalModePromptAccountId by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        nightLocalModePrompt.prompt.collect { accountId ->
            if (localModeCoordinator.isCurrentAccount(accountId)) nightLocalModePromptAccountId = accountId
        }
    }
    // 冷启动静默检查有结果且非新装/锁屏时，引导去「检查更新」下载。
    val autoUpdateChecker: com.par9uet.jm.update.AutoUpdateChecker = getKoin().get()
    val pendingAutoUpdate by autoUpdateChecker.prompt.collectAsState()
    val pendingRelease = pendingAutoUpdate
    // 新装平板：等 NSFW 提示处理完后再问，避免两层弹窗叠在一起。
    val tabletPromptPending = LocalTabletLayoutPromptPending.current

    // App 级弹窗必须落在 GlassCaptureHost 的 overlay 内：GlassSurface 只有在 registry
    // 作用域里才会注册成 native 玻璃背板，放在宿主外面会静默退化成纯色面板。
    // source 是当前页面，弹窗才能采样到真实内容做高斯模糊。
    // GlassCaptureHost 从 LocalMainNavController 取导航并转发进独立 overlay 组合，
    // 这里必须先提供（AppScreen 内部的提供对宿主不可见）。
    CompositionLocalProvider(LocalMainNavController provides mainNavController) {
        GlassCaptureHost(
            modifier = Modifier.fillMaxSize(),
            sourceContent = {
                Box(modifier = Modifier.fillMaxSize()) {
                    AppScreen(externalNavController = mainNavController, listPositionMemory = koin.get())
                    val resumeSession = pendingResumeSession
                    val showResumeBar = resumeSession != null &&
                        (currentRoute == null || currentRoute.startsWith("tab")) &&
                        !showNsfwDialog &&
                        !tabletPromptPending
                    AnimatedVisibility(
                        visible = showResumeBar,
                        enter = slideInVertically(
                            initialOffsetY = { it / 2 },
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 480f),
                        ) + fadeIn(),
                        exit = slideOutVertically(
                            targetOffsetY = { it / 2 },
                            animationSpec = spring(dampingRatio = 0.92f, stiffness = 560f),
                        ) + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 72.dp),
                    ) {
                        val session = resumeSession ?: return@AnimatedVisibility
                        ReaderResumeBanner(
                            title = pendingResumeTitle,
                            onResume = {
                                AppHaptics.tick()
                                pendingResumeSession = null
                                pendingResumeTitle = null
                                val target = if (session.localOnly) {
                                    "localComicRead/${session.chapterId}"
                                } else {
                                    "comicRead/${session.chapterId}"
                                }
                                runCatching { mainNavController.navigate(target) }
                            },
                            onDismiss = {
                                AppHaptics.tick()
                                pendingResumeSession = null
                                pendingResumeTitle = null
                                readerResumeManager.clearIfChapter(session.chapterId, session.localOnly)
                            },
                        )
                    }
                    val snackbarBottomPadding by animateDpAsState(
                        targetValue = if (showResumeBar) 136.dp else 80.dp,
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 500f),
                        label = "snackbar-bottom-padding",
                    )
                    AppSnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = snackbarBottomPadding)
                            .imePadding()
                    )
                }
            },
            overlayContent = {
                Box(modifier = Modifier.fillMaxSize()) {
                    com.par9uet.jm.ui.glass.GlassConfirmDialog(
                        visible = nightLocalModePromptAccountId != null,
                        title = "登录态频繁失效",
                        message = "夜间风控可能导致登录被踢。可切换到本地收藏模式，继续使用收藏与历史（仅存本地）。",
                        confirmText = "进入本地收藏模式",
                        dismissText = "暂不",
                        onConfirm = {
                            val accountId = nightLocalModePromptAccountId
                            nightLocalModePromptAccountId = null
                            if (accountId != null) localModeCoordinator.enterLocalMode(accountId)
                        },
                        onDismiss = { nightLocalModePromptAccountId = null },
                        surfaceId = "night-local-mode-prompt",
                    )
                    if (showNsfwDialog) {
                        NsfwWarningDialog(
                            visible = showNsfwDialog,
                            onAccept = { dontShowAgain ->
                                if (dontShowAgain) localSettingManager.dismissNsfwWarning()
                                onNsfwDismissed()
                            },
                            onDismiss = onNsfwDismissed,
                        )
                    }

                    if (tabletPromptPending && !showNsfwDialog) {
                        TabletLayoutPromptDialog(
                            visible = true,
                            onEnable = { localSettingManager.setTabletLayoutEnabled(true) },
                            onDisable = { localSettingManager.setTabletLayoutEnabled(false) },
                        )
                    }

                    if (pendingRelease != null && !showNsfwDialog && !tabletPromptPending) {
                        com.par9uet.jm.ui.glass.GlassConfirmDialog(
                            visible = true,
                            title = "发现新版本",
                            message = "当前 ${BuildConfig.VERSION_NAME}，最新为 ${pendingRelease.version}。是否前往下载更新？",
                            confirmText = "更新",
                            dismissText = "取消",
                            onConfirm = {
                                autoUpdateChecker.dismiss()
                                mainNavController.navigate("checkUpdate")
                            },
                            onDismiss = { autoUpdateChecker.dismiss() },
                            surfaceId = "auto-update-prompt",
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun ReaderResumeBanner(
    title: String?,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onResume),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = "继续上次阅读",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (!title.isNullOrBlank()) {
                    Text(
                        text = title,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClick = onResume)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "继续",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭恢复提示",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): MainActivity? {
    return when (this) {
        is MainActivity -> this
        is android.content.ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
