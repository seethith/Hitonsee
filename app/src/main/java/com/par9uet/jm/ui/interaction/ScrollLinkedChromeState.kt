package com.par9uet.jm.ui.interaction

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 1:1 像素跟手推拉顶/底栏状态机（Safari / EhViewer 级物理手感）：
 * - [collapseFraction] = `0f` 表示完全展开，`1f` 表示完全收起；
 * - 拖动期间零协程分配、零重组，直接在 `graphicsLayer` 绘制期读取；
 * - 松手/惯性停止后按过半阈值以轻量弹簧自动吸合到 `0f` 或 `1f`，绝不卡在半截。
 */
@Stable
internal class ScrollLinkedChromeState(
    private val scope: CoroutineScope,
) {
    var collapseFraction by mutableFloatStateOf(0f)
        private set

    private var settleJob: Job? = null

    val isMostlyVisible: Boolean
        get() = collapseFraction < 0.55f

    /**
     * 消费原始垂直滚动像素增量：
     * - [availableY] < 0（上推浏览下方内容）→ 推高 [collapseFraction] 向 `1f` 收起；
     * - [availableY] > 0（下拉回看上方内容）→ 拉低 [collapseFraction] 向 `0f` 浮现。
     */
    fun onScrollDelta(
        availableY: Float,
        travelPx: Float,
        allowCollapse: Boolean,
    ) {
        if (travelPx <= 0f || abs(availableY) < 0.25f) return
        settleJob?.cancel()
        settleJob = null
        if (!allowCollapse) {
            if (availableY > 0f || collapseFraction > 0f) {
                collapseFraction = (collapseFraction - availableY / travelPx).coerceIn(0f, 1f)
            }
            return
        }
        collapseFraction = (collapseFraction - availableY / travelPx).coerceIn(0f, 1f)
    }

    /** 手指离开或滑动停止后吸合到最近整态。 */
    fun settle(forceReveal: Boolean = false, animate: Boolean = true) {
        val target = if (forceReveal || collapseFraction < 0.45f) 0f else 1f
        if (abs(collapseFraction - target) < 0.004f) {
            settleJob?.cancel()
            settleJob = null
            collapseFraction = target
            return
        }
        settleJob?.cancel()
        if (!animate) {
            collapseFraction = target
            return
        }
        val start = collapseFraction
        settleJob = scope.launch {
            val anim = Animatable(start)
            anim.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 520f),
            ) {
                collapseFraction = value
            }
            collapseFraction = target
        }
    }

    fun reveal(animate: Boolean = true) {
        settle(forceReveal = true, animate = animate)
    }

    fun dispose() {
        settleJob?.cancel()
        settleJob = null
    }
}
