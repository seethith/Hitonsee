package com.par9uet.jm.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.ui.interaction.motionEnabled
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import com.par9uet.jm.ui.viewModel.HomeBrowseGenre
import com.par9uet.jm.ui.viewModel.HomeDiscoverMode
import com.par9uet.jm.ui.viewModel.HomeRankingBoard
import com.par9uet.jm.ui.viewModel.HomeViewModel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val PROMOTE_ARROW_NOISE_REGEX = Regex("(→|->|»|>>).*$")
private val COMIKET_PREFIX_REGEX = Regex("^(C\\d{2,4})", RegexOption.IGNORE_CASE)

/** 清洗 JM `/promote` 官方专题冗长后缀，用于搜索栏提示和拨盘读数显示。 */
internal fun sanitizePromoteTitle(raw: String): String {
    var s = raw.trim()
    s = PROMOTE_ARROW_NOISE_REGEX.replace(s, "").trim()
    s = s.replace("&推薦本本", "推荐")
        .replace("&推荐本本", "推荐")
        .replace("推薦本本", "推荐")
        .replace("推荐本本", "推荐")
        .replace("禁漫去碼&全彩化", "去码全彩")
        .replace("禁漫去码&全彩化", "去码全彩")
        .replace("去碼&全彩化", "去码全彩")
        .replace("禁漫漢化組", "禁漫汉化")
        .replace("禁漫汉化组", "禁漫汉化")
        .replace("連載更新", "连载更新")
        .replace("韓漫更新", "韩漫更新")
        .replace("單本", "单本")
        .replace("短篇", "短篇")
        .replace("其他更新", "其他更新")
        .replace("&", "·")
        .trim()
    return s.ifEmpty { raw.trim().ifEmpty { "官方专题" } }
}

/** 生成 2~4 字折扇扇格短标签，保证弧形扇片内排版利落。 */
internal fun shortenDialLabel(cleanTitle: String): String {
    val comiket = COMIKET_PREFIX_REGEX.find(cleanTitle)?.groupValues?.getOrNull(1)
    if (!comiket.isNullOrBlank()) return comiket.uppercase()
    return when {
        cleanTitle.contains("连载") || cleanTitle.contains("連載") -> "连载"
        cleanTitle.contains("去码") || cleanTitle.contains("去碼") || cleanTitle.contains("全彩") -> "去码"
        cleanTitle.contains("汉化") || cleanTitle.contains("漢化") -> "汉化"
        cleanTitle.contains("韩漫") || cleanTitle.contains("韓漫") -> "韩漫"
        cleanTitle.contains("美漫") -> "美漫"
        cleanTitle.contains("其他") -> "其他"
        cleanTitle.contains("热门") || cleanTitle.contains("熱門") -> "热门"
        cleanTitle.contains("最新") -> "最新"
        else -> cleanTitle.take(4)
    }
}

/** 生成首页搜索框内低饱和度频道提示文本（例如 `排行榜 · 总榜`、`C108推荐`、`分类 · 韩漫`）。 */
internal fun resolveMinimalHomeTopTitle(
    homeState: HomeViewModel.HomeUIState,
    promoteSections: List<HomeViewModel.HomeCategoryInfo>,
): String {
    val selectedId = homeState.selectedCategoryId ?: return "Hitonsee"
    if (selectedId.startsWith("net_")) {
        val section = promoteSections.firstOrNull { it.id == selectedId }
        return if (section != null) sanitizePromoteTitle(section.title) else "官方专题"
    }
    return when (selectedId) {
        HomeViewModel.CATEGORY_LATEST -> "最新上架"
        HomeViewModel.CATEGORY_RANKING -> "排行榜 · ${homeState.rankingBoard.label}"
        HomeViewModel.CATEGORY_BROWSE -> {
            if (homeState.browseGenre == HomeBrowseGenre.ALL) {
                "全部分类"
            } else {
                "分类 · ${homeState.browseGenre.label}"
            }
        }
        HomeViewModel.CATEGORY_DISCOVER -> {
            if (homeState.discoverMode == HomeDiscoverMode.RANDOM) "随机推荐" else "猜你喜欢"
        }
        else -> resolveHomeCategoryTitle(homeState.categories, selectedId)
    }
}

/** 单色光学工业表盘配色（全无彩度纯黑曜石 + 磨砂钛银 + 光学纯白）。 */
internal object OpticalMonoDialPalette {
    val scrimInner = Color(0xD8050506)
    val scrimOuter = Color(0x66000000)
    val chassisInner = Color(0xFF09090A)
    val chassisOuter = Color(0xFF151517)
    val grooveBlack = Color(0xFF050506)
    val bezelFill = Color(0xFF0C0C0E)
    val bezelRimHighlight = Color(0x2EFFFFFF)
    val innerWedgeIdle = Color(0xFF121214)
    val innerWedgeSelected = Color(0xFF242428)
    val innerWedgeHover = Color(0xFF323238)
    val outerWedgeIdle = Color(0xFF161619)
    val outerWedgeSelected = Color(0xFF2A2A2F)
    val outerWedgeHover = Color(0xFFEBE9E4)
    val wedgeTopBevel = Color(0x42FFFFFF)
    val hubFill = Color(0xFF09090A)
    val hubRim = Color(0x36FFFFFF)
    val accent = Color(0xFFF2F0EB)
    val tickMinor = Color(0x22FFFFFF)
    val tickMajor = Color(0x62FFFFFF)
    val textIdleInner = Color(0xFF8A8A90)
    val textIdleOuter = Color(0xFFB5B5BC)
    val textSelected = Color(0xFFFFFFFF)
    val textHover = Color(0xFF0B0B0D)
}

/** 双环机械镜头 · 内环固定 4 大核心模式（100% 正交不混杂，纯中文极简）。 */
internal enum class HomeDialMode(
    val label: String,
) {
    TOPICS("专题"),
    RANKING("排行"),
    BROWSE("分类"),
    EXPLORE("探索"),
}

internal sealed interface HomeDialAction {
    data class SelectCategory(val categoryId: String) : HomeDialAction
    data class SelectRankingBoard(val board: HomeRankingBoard) : HomeDialAction
    data class SelectBrowseGenre(val genre: HomeBrowseGenre) : HomeDialAction
    data class SelectDiscover(val mode: HomeDiscoverMode) : HomeDialAction
    data object OpenWeekly : HomeDialAction
    data object OpenDinner : HomeDialAction
}

internal data class DialSectorSlot<T>(
    val id: String,
    val shortLabel: String,
    val fullTitle: String,
    val code: String,
    val startDeg: Float,
    val endDeg: Float,
    val isActive: Boolean,
    val payload: T,
) {
    val midDeg: Float get() = (startDeg + endDeg) * 0.5f
}

internal fun resolveDialModeForState(
    homeState: HomeViewModel.HomeUIState,
    hasPromoteSections: Boolean,
): HomeDialMode = when (homeState.selectedCategoryId) {
    HomeViewModel.CATEGORY_RANKING -> HomeDialMode.RANKING
    HomeViewModel.CATEGORY_BROWSE -> HomeDialMode.BROWSE
    HomeViewModel.CATEGORY_LATEST,
    HomeViewModel.CATEGORY_DISCOVER -> HomeDialMode.EXPLORE
    else -> if (hasPromoteSections) HomeDialMode.TOPICS else HomeDialMode.EXPLORE
}

internal fun buildInnerModeSectors(
    selectedMode: HomeDialMode,
    hasPromoteSections: Boolean,
): List<DialSectorSlot<HomeDialMode>> {
    val modes = if (hasPromoteSections) {
        HomeDialMode.entries
    } else {
        listOf(HomeDialMode.RANKING, HomeDialMode.BROWSE, HomeDialMode.EXPLORE)
    }
    val spanHalf = 74f
    val gapDeg = 2.0f
    val totalSweep = spanHalf * 2f
    val sliceSweep = (totalSweep - gapDeg * (modes.size - 1)) / modes.size
    return modes.mapIndexed { idx, mode ->
        val start = -spanHalf + idx * (sliceSweep + gapDeg)
        DialSectorSlot(
            id = "mode_${mode.name}",
            shortLabel = mode.label,
            fullTitle = mode.label,
            code = "",
            startDeg = start,
            endDeg = start + sliceSweep,
            isActive = mode == selectedMode,
            payload = mode,
        )
    }
}

internal fun buildOuterOptionSectors(
    mode: HomeDialMode,
    homeState: HomeViewModel.HomeUIState,
    promoteSections: List<HomeViewModel.HomeCategoryInfo>,
): List<DialSectorSlot<HomeDialAction>> {
    data class Draft(
        val id: String,
        val shortLabel: String,
        val fullTitle: String,
        val isActive: Boolean,
        val action: HomeDialAction,
    )

    val selectedId = homeState.selectedCategoryId
    val drafts: List<Draft> = when (mode) {
        HomeDialMode.TOPICS -> {
            if (promoteSections.isNotEmpty()) {
                promoteSections.take(7).map { sec ->
                    val clean = sanitizePromoteTitle(sec.title)
                    Draft(
                        id = "topic_${sec.id}",
                        shortLabel = shortenDialLabel(clean),
                        fullTitle = clean,
                        isActive = selectedId == sec.id,
                        action = HomeDialAction.SelectCategory(sec.id),
                    )
                }
            } else {
                listOf(
                    Draft(
                        id = "topic_fallback_latest",
                        shortLabel = "最新",
                        fullTitle = "最新上架",
                        isActive = selectedId == HomeViewModel.CATEGORY_LATEST,
                        action = HomeDialAction.SelectCategory(HomeViewModel.CATEGORY_LATEST),
                    ),
                )
            }
        }

        HomeDialMode.RANKING -> HomeRankingBoard.entries.map { board ->
            Draft(
                id = "rank_${board.key}",
                shortLabel = board.label,
                fullTitle = "排行榜 · ${board.label}",
                isActive = selectedId == HomeViewModel.CATEGORY_RANKING && homeState.rankingBoard == board,
                action = HomeDialAction.SelectRankingBoard(board),
            )
        }

        HomeDialMode.BROWSE -> HomeBrowseGenre.entries.map { genre ->
            val short = if (genre == HomeBrowseGenre.COSPLAY) "Cos" else genre.label
            Draft(
                id = "genre_${genre.key}",
                shortLabel = short,
                fullTitle = if (genre == HomeBrowseGenre.ALL) "全部分类" else "分类 · ${genre.label}",
                isActive = selectedId == HomeViewModel.CATEGORY_BROWSE && homeState.browseGenre == genre,
                action = HomeDialAction.SelectBrowseGenre(genre),
            )
        }

        HomeDialMode.EXPLORE -> listOf(
            Draft(
                id = "explore_latest",
                shortLabel = "最新",
                fullTitle = "最新上架",
                isActive = selectedId == HomeViewModel.CATEGORY_LATEST,
                action = HomeDialAction.SelectCategory(HomeViewModel.CATEGORY_LATEST),
            ),
            Draft(
                id = "explore_for_you",
                shortLabel = "猜你",
                fullTitle = "猜你喜欢",
                isActive = selectedId == HomeViewModel.CATEGORY_DISCOVER && homeState.discoverMode == HomeDiscoverMode.FOR_YOU,
                action = HomeDialAction.SelectDiscover(HomeDiscoverMode.FOR_YOU),
            ),
            Draft(
                id = "explore_random",
                shortLabel = "随机",
                fullTitle = "随机推荐",
                isActive = selectedId == HomeViewModel.CATEGORY_DISCOVER && homeState.discoverMode == HomeDiscoverMode.RANDOM,
                action = HomeDialAction.SelectDiscover(HomeDiscoverMode.RANDOM),
            ),
            Draft(
                id = "explore_weekly",
                shortLabel = "周刊",
                fullTitle = "每周必看",
                isActive = false,
                action = HomeDialAction.OpenWeekly,
            ),
            Draft(
                id = "explore_dinner",
                shortLabel = "食堂",
                fullTitle = "绅夜食堂",
                isActive = false,
                action = HomeDialAction.OpenDinner,
            ),
        )
    }

    val spanHalf = if (drafts.size >= 8) 79f else 75f
    val gapDeg = if (drafts.size >= 8) 1.1f else 1.5f
    val totalSweep = spanHalf * 2f
    val sliceSweep = (totalSweep - gapDeg * (drafts.size - 1)) / drafts.size.coerceAtLeast(1)
    return drafts.mapIndexed { idx, draft ->
        val start = -spanHalf + idx * (sliceSweep + gapDeg)
        DialSectorSlot(
            id = draft.id,
            shortLabel = draft.shortLabel,
            fullTitle = draft.fullTitle,
            code = String.format("%02d", idx + 1),
            startDeg = start,
            endDeg = start + sliceSweep,
            isActive = draft.isActive,
            payload = draft.action,
        )
    }
}

internal sealed interface DialHitResult {
    data object Hub : DialHitResult
    data class Inner(val sector: DialSectorSlot<HomeDialMode>) : DialHitResult
    data class Outer(val sector: DialSectorSlot<HomeDialAction>) : DialHitResult
    data object Outside : DialHitResult
}

internal fun hitTestAnnularDial(
    pointer: Offset,
    pivot: Offset,
    hubRadiusPx: Float,
    innerInnerR: Float,
    innerOuterR: Float,
    outerInnerR: Float,
    outerOuterR: Float,
    extraOuterSlopPx: Float,
    innerSectors: List<DialSectorSlot<HomeDialMode>>,
    outerSectors: List<DialSectorSlot<HomeDialAction>>,
): DialHitResult {
    val dx = pointer.x - pivot.x
    val dy = pointer.y - pivot.y
    val r = hypot(dx, dy)
    if (r <= hubRadiusPx) return DialHitResult.Hub
    if (r > outerOuterR + extraOuterSlopPx) return DialHitResult.Outside

    val angleDeg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
    if (abs(angleDeg) > 87f) return DialHitResult.Outside

    val ringBoundary = (innerOuterR + outerInnerR) * 0.5f
    return if (r < ringBoundary) {
        val hit = innerSectors.firstOrNull { angleDeg in (it.startDeg - 2f)..(it.endDeg + 2f) }
            ?: innerSectors.minByOrNull { abs(it.midDeg - angleDeg) }?.takeIf { abs(it.midDeg - angleDeg) <= 18f }
        if (hit != null) DialHitResult.Inner(hit) else DialHitResult.Outside
    } else {
        val hit = outerSectors.firstOrNull { angleDeg in (it.startDeg - 1.5f)..(it.endDeg + 1.5f) }
            ?: outerSectors.minByOrNull { abs(it.midDeg - angleDeg) }?.takeIf { abs(it.midDeg - angleDeg) <= 14f }
        if (hit != null) DialHitResult.Outer(hit) else DialHitResult.Outside
    }
}

private fun buildAnnularWedgePath(
    pivot: Offset,
    innerR: Float,
    outerR: Float,
    startDeg: Float,
    endDeg: Float,
): Path {
    val sweep = endDeg - startDeg
    val outerRect = Rect(pivot.x - outerR, pivot.y - outerR, pivot.x + outerR, pivot.y + outerR)
    val innerRect = Rect(pivot.x - innerR, pivot.y - innerR, pivot.x + innerR, pivot.y + innerR)
    return Path().apply {
        arcTo(rect = outerRect, startAngleDegrees = startDeg, sweepAngleDegrees = sweep, forceMoveTo = true)
        arcTo(rect = innerRect, startAngleDegrees = endDeg, sweepAngleDegrees = -sweep, forceMoveTo = false)
        close()
    }
}

/** 跨 HomeScreen（右滑手势发起）与 TabScreen Overlay（双环机械表盘渲染与结算）的共享状态。 */
@Stable
internal class HomeArcDialState {
    var isOpen by mutableStateOf(false)
        private set
    var selectedMode by mutableStateOf(HomeDialMode.TOPICS)
        private set
    var originFractionY by mutableFloatStateOf(0.52f)
        private set
    var isLiveScrubbing by mutableStateOf(false)
        private set
    var livePointer by mutableStateOf<Offset?>(null)
        private set
    var hoveredInnerMode by mutableStateOf<HomeDialMode?>(null)
        private set
    var hoveredOuterId by mutableStateOf<String?>(null)
        private set
    var hoveredOuterAction by mutableStateOf<HomeDialAction?>(null)
        private set

    private var openedAtMillis by mutableLongStateOf(0L)
    private var lastPointer by mutableStateOf<Offset?>(null)
    private var postOpenTravelPx by mutableFloatStateOf(0f)

    fun openFromButton(initialMode: HomeDialMode) {
        selectedMode = initialMode
        originFractionY = 0.52f
        isLiveScrubbing = false
        livePointer = null
        hoveredInnerMode = null
        hoveredOuterId = null
        hoveredOuterAction = null
        postOpenTravelPx = 0f
        openedAtMillis = System.currentTimeMillis()
        isOpen = true
        AppHaptics.confirm()
    }

    fun startRightSwipeScrub(
        initialMode: HomeDialMode,
        originYFraction: Float,
        pointerInWindow: Offset,
    ) {
        selectedMode = initialMode
        originFractionY = originYFraction.coerceIn(0.38f, 0.64f)
        isLiveScrubbing = true
        livePointer = pointerInWindow
        lastPointer = pointerInWindow
        hoveredInnerMode = null
        hoveredOuterId = null
        hoveredOuterAction = null
        postOpenTravelPx = 0f
        openedAtMillis = System.currentTimeMillis()
        isOpen = true
        AppHaptics.confirm()
    }

    fun updateLiveScrub(pointerInWindow: Offset) {
        if (!isOpen || !isLiveScrubbing) return
        lastPointer?.let { prev ->
            postOpenTravelPx += hypot(pointerInWindow.x - prev.x, pointerInWindow.y - prev.y)
        }
        lastPointer = pointerInWindow
        livePointer = pointerInWindow
    }

    fun selectMode(mode: HomeDialMode) {
        if (selectedMode != mode) {
            selectedMode = mode
            hoveredOuterId = null
            hoveredOuterAction = null
            AppHaptics.tick()
        }
    }

    fun updateHover(hit: DialHitResult) {
        when (hit) {
            is DialHitResult.Inner -> {
                hoveredInnerMode = hit.sector.payload
                hoveredOuterId = null
                hoveredOuterAction = null
                // 划过内环大类时立即齿轮联动切出对应外环，支持一笔画两级盲操
                if (selectedMode != hit.sector.payload) {
                    selectedMode = hit.sector.payload
                    AppHaptics.tick()
                }
            }

            is DialHitResult.Outer -> {
                hoveredInnerMode = null
                val newId = hit.sector.id
                hoveredOuterAction = hit.sector.payload
                if (hoveredOuterId != newId) {
                    hoveredOuterId = newId
                    AppHaptics.tick()
                }
            }

            DialHitResult.Hub,
            DialHitResult.Outside -> {
                hoveredInnerMode = null
                hoveredOuterId = null
                hoveredOuterAction = null
            }
        }
    }

    fun clearHover() {
        hoveredInnerMode = null
        hoveredOuterId = null
        hoveredOuterAction = null
    }

    fun canCommitOnScrubRelease(minTravelPx: Float): Boolean {
        if (!isLiveScrubbing || hoveredOuterAction == null) return false
        val heldMs = System.currentTimeMillis() - openedAtMillis
        return heldMs >= 180L || postOpenTravelPx >= minTravelPx
    }

    fun finishLiveScrub(shouldClose: Boolean) {
        isLiveScrubbing = false
        livePointer = null
        lastPointer = null
        hoveredInnerMode = null
        hoveredOuterId = null
        hoveredOuterAction = null
        postOpenTravelPx = 0f
        if (shouldClose) {
            isOpen = false
        }
    }

    fun dismiss() {
        isOpen = false
        isLiveScrubbing = false
        livePointer = null
        lastPointer = null
        hoveredInnerMode = null
        hoveredOuterId = null
        hoveredOuterAction = null
        postOpenTravelPx = 0f
    }
}

@Composable
internal fun rememberHomeArcDialState(): HomeArcDialState = remember { HomeArcDialState() }

/** 搜索框左端的相机双环微标：两段纤细同心弧 + 当前工业配色点睛圆点。 */
@Composable
internal fun HomeDialTriggerIcon(
    tint: Color,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(19.dp)) {
        val pivot = Offset(x = size.width * 0.16f, y = size.height * 0.5f)
        val outerR = size.width * 0.72f
        val innerR = size.width * 0.43f
        drawArc(
            color = tint.copy(alpha = 0.80f),
            startAngle = -64f,
            sweepAngle = 128f,
            useCenter = false,
            topLeft = Offset(pivot.x - outerR, pivot.y - outerR),
            size = Size(outerR * 2f, outerR * 2f),
            style = Stroke(width = 1.45.dp.toPx(), cap = StrokeCap.Round),
        )
        drawArc(
            color = tint.copy(alpha = 0.42f),
            startAngle = -54f,
            sweepAngle = 108f,
            useCenter = false,
            topLeft = Offset(pivot.x - innerR, pivot.y - innerR),
            size = Size(innerR * 2f, innerR * 2f),
            style = Stroke(width = 1.15.dp.toPx(), cap = StrokeCap.Round),
        )
        drawCircle(
            color = accentColor,
            radius = 2.4.dp.toPx(),
            center = pivot,
        )
    }
}

/**
 * 暗黑工业双环实体机械拨盘（Leica / Halide / 高级机械表工艺）：
 * - 一体成型哑光半圆盘体 + 滚花防滑外圈 + 真正弧形扇片（负空间刻槽切分，彻底告别浮动矩形）；
 * - 内环 4 大核心模式（专题 / 排行 / 分类 / 探索）× 外环齿轮联动子项；
 * - 支持「轻划驻留点选」与「按住跨环一笔画盲操」双模式；
 * - 零 AI 蓝紫，支持设置中实时切换三套工业配色（徕卡红 / 腕表香槟金 / 单色光学）。
 */
@Composable
internal fun HomeArcRadialWheelOverlay(
    state: HomeArcDialState,
    homeState: HomeViewModel.HomeUIState,
    promoteSections: List<HomeViewModel.HomeCategoryInfo>,
    onAction: (HomeDialAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = motionEnabled()
    val openProgress = remember { Animatable(0f) }
    val outerMorphProgress = remember { Animatable(1f) }

    LaunchedEffect(state.isOpen, motion) {
        if (state.isOpen) {
            if (motion) {
                openProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 460f),
                )
            } else {
                openProgress.snapTo(1f)
            }
        } else {
            if (motion) {
                openProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 155, easing = FastOutSlowInEasing),
                )
            } else {
                openProgress.snapTo(0f)
            }
        }
    }

    LaunchedEffect(state.selectedMode, motion) {
        if (state.isOpen && motion) {
            outerMorphProgress.snapTo(0.25f)
            outerMorphProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 540f),
            )
        } else {
            outerMorphProgress.snapTo(1f)
        }
    }

    if (!state.isOpen && openProgress.value <= 0.005f) return

    HierarchicalBackHandler(enabled = state.isOpen) {
        state.dismiss()
    }

    val palette = OpticalMonoDialPalette
    val hasPromotes = promoteSections.isNotEmpty()
    val innerSectors = remember(state.selectedMode, hasPromotes) {
        buildInnerModeSectors(state.selectedMode, hasPromotes)
    }
    val outerSectors = remember(
        state.selectedMode,
        homeState.selectedCategoryId,
        homeState.rankingBoard,
        homeState.browseGenre,
        homeState.discoverMode,
        promoteSections,
    ) {
        buildOuterOptionSectors(state.selectedMode, homeState, promoteSections)
    }

    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val pivotX = with(density) { (-6).dp.toPx() }

        // 严格按屏幕宽度缩放，确保外圈滚花表圈右侧始终留有呼吸边距
        val outerOuterR = (widthPx - pivotX - with(density) { 46.dp.toPx() })
            .coerceIn(with(density) { 196.dp.toPx() }, with(density) { 236.dp.toPx() })
        val bezelOuterR = outerOuterR + with(density) { 13.dp.toPx() }
        val outerInnerR = outerOuterR * 0.625f
        val innerOuterR = outerInnerR - with(density) { 4.dp.toPx() }
        val innerInnerR = outerOuterR * 0.275f
        val hubRadiusPx = innerInnerR - with(density) { 3.5.dp.toPx() }
        val extraOuterSlopPx = with(density) { 30.dp.toPx() }

        val minPivotY = bezelOuterR + with(density) { 18.dp.toPx() }
        val maxPivotY = (heightPx - bezelOuterR - with(density) { 18.dp.toPx() }).coerceAtLeast(minPivotY)
        val pivotY = (heightPx * state.originFractionY).coerceIn(minPivotY, maxPivotY)
        val pivot = Offset(pivotX, pivotY)

        // 实时跟踪外部右滑不松手的双环指针命中
        LaunchedEffect(
            state.isLiveScrubbing,
            state.livePointer,
            innerSectors,
            outerSectors,
            pivot,
            outerOuterR,
        ) {
            if (!state.isLiveScrubbing) return@LaunchedEffect
            val ptr = state.livePointer ?: return@LaunchedEffect
            val hit = hitTestAnnularDial(
                pointer = ptr,
                pivot = pivot,
                hubRadiusPx = hubRadiusPx,
                innerInnerR = innerInnerR,
                innerOuterR = innerOuterR,
                outerInnerR = outerInnerR,
                outerOuterR = outerOuterR,
                extraOuterSlopPx = extraOuterSlopPx,
                innerSectors = innerSectors,
                outerSectors = outerSectors,
            )
            state.updateHover(hit)
        }

        val focusedOuter = remember(outerSectors, state.hoveredOuterId) {
            outerSectors.firstOrNull { it.id == state.hoveredOuterId }
                ?: outerSectors.firstOrNull { it.isActive }
        }
        val focusedInner = remember(innerSectors, state.selectedMode) {
            innerSectors.firstOrNull { it.payload == state.selectedMode }
        }

        val targetBezelAngle = focusedOuter?.midDeg ?: focusedInner?.midDeg ?: 0f
        val animatedBezelAngle by animateFloatAsState(
            targetValue = targetBezelAngle,
            animationSpec = if (motion) {
                spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)
            } else {
                tween(0)
            },
            label = "industrial-bezel-index-angle",
        )

        val progress = openProgress.value
        val morph = outerMorphProgress.value
        val swipeDismissPx = with(density) { 46.dp.toPx() }

        // 驻留态手势：点内环切模式、点外环即选中收起、点圆心或空白/左划收起；也支持按下直接跨环划选
        val interactiveModifier = if (state.isOpen && !state.isLiveScrubbing) {
            Modifier.pointerInput(
                state,
                innerSectors,
                outerSectors,
                pivot,
                outerOuterR,
                onAction,
            ) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    var moved = false
                    var scrubbing = false
                    var swipingLeftToClose = false
                    var lastHit: DialHitResult = hitTestAnnularDial(
                        pointer = startPos,
                        pivot = pivot,
                        hubRadiusPx = hubRadiusPx,
                        innerInnerR = innerInnerR,
                        innerOuterR = innerOuterR,
                        outerInnerR = outerInnerR,
                        outerOuterR = outerOuterR,
                        extraOuterSlopPx = extraOuterSlopPx,
                        innerSectors = innerSectors,
                        outerSectors = outerSectors,
                    )
                    if (lastHit is DialHitResult.Outer) {
                        state.updateHover(lastHit)
                    }

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break

                        if (!change.pressed) {
                            if (!swipingLeftToClose) {
                                when (val hit = lastHit) {
                                    is DialHitResult.Inner -> {
                                        state.selectMode(hit.sector.payload)
                                        state.clearHover()
                                    }
                                    is DialHitResult.Outer -> {
                                        AppHaptics.confirm()
                                        onAction(hit.sector.payload)
                                        state.dismiss()
                                    }
                                    DialHitResult.Hub,
                                    DialHitResult.Outside -> {
                                        if (!scrubbing) {
                                            state.dismiss()
                                        } else {
                                            state.clearHover()
                                        }
                                    }
                                }
                            }
                            break
                        }

                        val dx = change.position.x - startPos.x
                        val dy = change.position.y - startPos.y
                        if (!moved && hypot(dx, dy) > viewConfiguration.touchSlop) {
                            moved = true
                            if (dx < -viewConfiguration.touchSlop && abs(dx) > abs(dy) * 1.3f && lastHit is DialHitResult.Outside) {
                                swipingLeftToClose = true
                            } else {
                                scrubbing = true
                            }
                        }

                        if (swipingLeftToClose) {
                            change.consume()
                            if (dx < -swipeDismissPx) {
                                state.dismiss()
                                break
                            }
                        } else if (scrubbing) {
                            change.consume()
                            lastHit = hitTestAnnularDial(
                                pointer = change.position,
                                pivot = pivot,
                                hubRadiusPx = hubRadiusPx,
                                innerInnerR = innerInnerR,
                                innerOuterR = innerOuterR,
                                outerInnerR = outerInnerR,
                                outerOuterR = outerOuterR,
                                extraOuterSlopPx = extraOuterSlopPx,
                                innerSectors = innerSectors,
                                outerSectors = outerSectors,
                            )
                            state.updateHover(lastHit)
                        }
                    }
                }
            }
        } else {
            Modifier
        }

        val hubLabel = remember(focusedOuter, state.hoveredOuterId, state.selectedMode, homeState, promoteSections) {
            when {
                state.hoveredOuterId != null && focusedOuter != null -> focusedOuter.shortLabel
                else -> state.selectedMode.label
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(interactiveModifier),
        ) {
            // 1. 实体金属双环表盘 Canvas（滚花外圈 + 真正弧形扇片 + 负空间刻槽 + 机械游标）
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress.coerceIn(0f, 1f) },
            ) {
                // 克制径向暗场，保留下方漫画封面微弱存在感
                drawRect(
                    brush = Brush.radialGradient(
                        0.0f to palette.scrimInner,
                        0.68f to Color(0x9E000000),
                        1.0f to palette.scrimOuter,
                        center = pivot,
                        radius = (widthPx * 1.05f).coerceAtLeast(1f),
                    ),
                )

                val scale = 0.78f + 0.22f * progress
                val sBezelR = bezelOuterR * scale
                val sOuterOuterR = outerOuterR * scale
                val sOuterInnerR = outerInnerR * scale
                val sInnerOuterR = innerOuterR * scale
                val sInnerInnerR = innerInnerR * scale
                val sHubR = hubRadiusPx * scale

                // 柔和外投影光晕，让实体表盘物理浮起于封面之上
                drawCircle(
                    brush = Brush.radialGradient(
                        0.82f to Color(0x96000000),
                        0.94f to Color(0x45000000),
                        1.0f to Color.Transparent,
                        center = pivot,
                        radius = sBezelR + 22.dp.toPx(),
                    ),
                    radius = sBezelR + 22.dp.toPx(),
                    center = pivot,
                )

                // 表盘底盘（阳极氧化暗黑金属基体）
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to palette.chassisInner,
                        0.58f to palette.chassisOuter,
                        1.0f to palette.bezelFill,
                        center = pivot,
                        radius = sBezelR,
                    ),
                    radius = sBezelR,
                    center = pivot,
                )

                // 滚花防滑外圈（73 道精密径向齿纹，每 2.5° 一道，每 15° 加长主刻度）
                val knurlInner = sOuterOuterR + 3.dp.toPx()
                val knurlOuter = sBezelR - 2.dp.toPx()
                var deg = -87.5f
                while (deg <= 87.5f) {
                    val isMajor = abs(deg % 15f) < 0.01f
                    val rad = deg * PI / 180.0
                    val c = cos(rad).toFloat()
                    val s = sin(rad).toFloat()
                    val startR = if (isMajor) knurlInner - 1.dp.toPx() else knurlInner + 2.dp.toPx()
                    drawLine(
                        color = if (isMajor) palette.tickMajor else palette.tickMinor,
                        start = Offset(pivot.x + startR * c, pivot.y + startR * s),
                        end = Offset(pivot.x + knurlOuter * c, pivot.y + knurlOuter * s),
                        strokeWidth = if (isMajor) 1.05.dp.toPx() else 0.65.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    deg += 2.5f
                }

                // 最外缘 0.75dp 金属切削高光倒角
                drawCircle(
                    color = palette.bezelRimHighlight,
                    radius = sBezelR,
                    center = pivot,
                    style = Stroke(width = 0.8.dp.toPx()),
                )

                // 外环扇片（真正弧形环段，负空间黑沟切分 + 镜筒微旋展开与切环齿轮旋切）
                val barrelSpin = (1f - progress) * -8f
                val outerAngleOffset = barrelSpin + (1f - morph) * -12f
                outerSectors.forEach { sector ->
                    val isHover = sector.id == state.hoveredOuterId
                    val isSelected = sector.isActive
                    val wedgePath = buildAnnularWedgePath(
                        pivot = pivot,
                        innerR = sOuterInnerR,
                        outerR = sOuterOuterR,
                        startDeg = sector.startDeg + outerAngleOffset,
                        endDeg = sector.endDeg + outerAngleOffset,
                    )
                    val baseFill = when {
                        isHover -> palette.outerWedgeHover
                        isSelected -> palette.outerWedgeSelected
                        else -> palette.outerWedgeIdle
                    }
                    drawPath(
                        path = wedgePath,
                        color = baseFill,
                    )
                    // 激活或悬停扇片的外沿微金属反光 + 精密卡榫刻条
                    if (isHover || isSelected) {
                        val arcRect = Rect(
                            pivot.x - sOuterOuterR + 0.6.dp.toPx(),
                            pivot.y - sOuterOuterR + 0.6.dp.toPx(),
                            pivot.x + sOuterOuterR - 0.6.dp.toPx(),
                            pivot.y + sOuterOuterR - 0.6.dp.toPx(),
                        )
                        drawArc(
                            color = if (isHover) palette.accent.copy(alpha = 0.88f) else palette.wedgeTopBevel,
                            startAngle = sector.startDeg + outerAngleOffset + 0.5f,
                            sweepAngle = (sector.endDeg - sector.startDeg - 1f).coerceAtLeast(1f),
                            useCenter = false,
                            topLeft = arcRect.topLeft,
                            size = arcRect.size,
                            style = Stroke(width = if (isHover) 1.5.dp.toPx() else 0.9.dp.toPx()),
                        )

                        // 外沿中央 2.5mm 机械卡榫短标（像镜头光圈刻度红点）
                        val midRad = (sector.midDeg + outerAngleOffset) * PI / 180.0
                        val mc = cos(midRad).toFloat()
                        val ms = sin(midRad).toFloat()
                        drawLine(
                            color = palette.accent,
                            start = Offset(
                                pivot.x + (sOuterOuterR - 7.dp.toPx()) * mc,
                                pivot.y + (sOuterOuterR - 7.dp.toPx()) * ms,
                            ),
                            end = Offset(
                                pivot.x + (sOuterOuterR - 1.5.dp.toPx()) * mc,
                                pivot.y + (sOuterOuterR - 1.5.dp.toPx()) * ms,
                            ),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // 双环之间的同心机械沟槽 + 极淡金属反光丝
                drawCircle(
                    color = palette.grooveBlack,
                    radius = (sInnerOuterR + sOuterInnerR) * 0.5f,
                    center = pivot,
                    style = Stroke(width = (sOuterInnerR - sInnerOuterR).coerceAtLeast(2.dp.toPx())),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.08f),
                    radius = sOuterInnerR,
                    center = pivot,
                    style = Stroke(width = 0.6.dp.toPx()),
                )

                // 内环 4 大核心模式扇片（随镜筒微旋展开）
                innerSectors.forEach { sector ->
                    val isHover = sector.payload == state.hoveredInnerMode
                    val isSelected = sector.isActive
                    val wedgePath = buildAnnularWedgePath(
                        pivot = pivot,
                        innerR = sInnerInnerR,
                        outerR = sInnerOuterR,
                        startDeg = sector.startDeg + barrelSpin,
                        endDeg = sector.endDeg + barrelSpin,
                    )
                    val baseFill = when {
                        isHover -> palette.innerWedgeHover
                        isSelected -> palette.innerWedgeSelected
                        else -> palette.innerWedgeIdle
                    }
                    drawPath(path = wedgePath, color = baseFill)

                    if (isSelected || isHover) {
                        val arcRect = Rect(
                            pivot.x - sInnerOuterR + 0.6.dp.toPx(),
                            pivot.y - sInnerOuterR + 0.6.dp.toPx(),
                            pivot.x + sInnerOuterR - 0.6.dp.toPx(),
                            pivot.y + sInnerOuterR - 0.6.dp.toPx(),
                        )
                        drawArc(
                            color = if (isSelected) palette.accent.copy(alpha = 0.72f) else palette.wedgeTopBevel,
                            startAngle = sector.startDeg + barrelSpin + 0.8f,
                            sweepAngle = (sector.endDeg - sector.startDeg - 1.6f).coerceAtLeast(1f),
                            useCenter = false,
                            topLeft = arcRect.topLeft,
                            size = arcRect.size,
                            style = Stroke(width = 1.3.dp.toPx()),
                        )
                        // 内环激活机械卡点（紧贴双环沟槽边缘）
                        val midRad = (sector.midDeg + barrelSpin) * PI / 180.0
                        drawCircle(
                            color = palette.accent,
                            radius = 2.2.dp.toPx(),
                            center = Offset(
                                pivot.x + (sInnerOuterR - 5.5.dp.toPx()) * cos(midRad).toFloat(),
                                pivot.y + (sInnerOuterR - 5.5.dp.toPx()) * sin(midRad).toFloat(),
                            ),
                        )
                    }
                }

                // 滚花外圈精密机械游标三角（顺外缘滑动，永不穿过文字！）
                val idxRad = (animatedBezelAngle + barrelSpin) * PI / 180.0
                val ic = cos(idxRad).toFloat()
                val isin = sin(idxRad).toFloat()
                val perpX = -isin
                val perpY = ic
                val tipR = sOuterOuterR + 1.5.dp.toPx()
                val baseR = sBezelR + 1.5.dp.toPx()
                val halfW = 4.2.dp.toPx()
                val indexTriangle = Path().apply {
                    moveTo(pivot.x + tipR * ic, pivot.y + tipR * isin)
                    lineTo(
                        pivot.x + baseR * ic + perpX * halfW,
                        pivot.y + baseR * isin + perpY * halfW,
                    )
                    lineTo(
                        pivot.x + baseR * ic - perpX * halfW,
                        pivot.y + baseR * isin - perpY * halfW,
                    )
                    close()
                }
                drawPath(path = indexTriangle, color = palette.accent)

                // 下陷式哑光陶瓷圆心中枢（点圆心即可收起）
                drawCircle(
                    color = palette.grooveBlack,
                    radius = sHubR + 3.5.dp.toPx(),
                    center = pivot,
                )
                drawCircle(
                    color = palette.hubFill,
                    radius = sHubR,
                    center = pivot,
                )
                drawCircle(
                    color = palette.hubRim,
                    radius = sHubR,
                    center = pivot,
                    style = Stroke(width = 0.85.dp.toPx()),
                )
            }

            // 2. 中枢纯中文读数（居中放置，零英文冗余）
            val scale = 0.78f + 0.22f * progress
            var hubTextSize by remember { mutableStateOf(IntSize.Zero) }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = ((pivot.x + hubRadiusPx * scale) * 0.5f - hubTextSize.width / 2f)
                                .coerceAtLeast(with(density) { 8.dp.toPx() })
                                .roundToInt(),
                            y = (pivotY - hubTextSize.height / 2f).roundToInt(),
                        )
                    }
                    .onSizeChanged { hubTextSize = it }
                    .widthIn(max = 52.dp)
                    .graphicsLayer { alpha = progress.coerceIn(0f, 1f) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = hubLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textSelected,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 3. 内环 4 大模式纯中文蚀刻文字（随镜筒微旋展开，无数字编号、无方框）
            val barrelSpin = (1f - progress) * -8f
            val innerMidR = ((innerInnerR + innerOuterR) * 0.5f - with(density) { 2.dp.toPx() }) * scale
            innerSectors.forEach { sector ->
                val isHover = sector.payload == state.hoveredInnerMode
                val isSelected = sector.isActive
                val rad = (sector.midDeg + barrelSpin) * PI / 180.0
                val cx = pivot.x + innerMidR * cos(rad).toFloat()
                val cy = pivot.y + innerMidR * sin(rad).toFloat()
                var size by remember { mutableStateOf(IntSize.Zero) }

                Text(
                    text = sector.shortLabel,
                    fontSize = 13.5.sp,
                    fontWeight = if (isSelected || isHover) FontWeight.Bold else FontWeight.Medium,
                    letterSpacing = 0.4.sp,
                    color = when {
                        isHover -> palette.textSelected
                        isSelected -> palette.textSelected
                        else -> palette.textIdleInner
                    },
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (cx - size.width / 2f).roundToInt(),
                                y = (cy - size.height / 2f).roundToInt(),
                            )
                        }
                        .onSizeChanged { size = it }
                        .graphicsLayer { alpha = progress.coerceIn(0f, 1f) },
                )
            }

            // 4. 外环联动子项蚀刻文字（无任何矩形壳，直接落在对应弧形金属扇片重心）
            val outerMidR = ((outerInnerR + outerOuterR) * 0.5f - with(density) { 2.dp.toPx() }) * scale
            val outerFontSp = if (outerSectors.size >= 8) 11.5.sp else 12.5.sp
            val outerAngleOffset = barrelSpin + (1f - morph) * -12f
            outerSectors.forEach { sector ->
                val isHover = sector.id == state.hoveredOuterId
                val isSelected = sector.isActive
                val rad = (sector.midDeg + outerAngleOffset) * PI / 180.0
                val cx = pivot.x + outerMidR * cos(rad).toFloat()
                val cy = pivot.y + outerMidR * sin(rad).toFloat()
                var size by remember { mutableStateOf(IntSize.Zero) }

                Text(
                    text = sector.shortLabel,
                    fontSize = outerFontSp,
                    fontWeight = if (isSelected || isHover) FontWeight.Bold else FontWeight.Medium,
                    letterSpacing = 0.2.sp,
                    color = when {
                        isHover -> palette.textHover
                        isSelected -> palette.textSelected
                        else -> palette.textIdleOuter
                    },
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (cx - size.width / 2f).roundToInt(),
                                y = (cy - size.height / 2f).roundToInt(),
                            )
                        }
                        .onSizeChanged { size = it }
                        .graphicsLayer {
                            alpha = (progress * morph).coerceIn(0f, 1f)
                        },
                )
            }
        }
    }
}
