package com.par9uet.jm.ui.screens.readScreen

import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 4f
private const val RUBBER_MIN_ZOOM = 0.84f
private const val RUBBER_MAX_ZOOM = 4.65f
private const val ORIGINAL_SIZE_SNAP_THRESHOLD = 1.01f
internal const val DOUBLE_TAP_ZOOM = 2.2f
private const val ZOOM_ANIMATION_DURATION_MS = 240
private const val DOUBLE_TAP_WINDOW_MS = 210L
private const val MIN_FLING_VELOCITY_PX = 140f

@Stable
class ReaderZoomState {
    var scale by mutableFloatStateOf(MIN_ZOOM)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var viewportWidth by mutableIntStateOf(0)
    private var viewportHeight by mutableIntStateOf(0)
    private var animationJob: Job? = null
    private var animationTargetScale: Float? = null

    val isZoomed: Boolean
        get() = scale > ORIGINAL_SIZE_SNAP_THRESHOLD || offset != Offset.Zero

    /** 正在朝放大态过渡时，再次双击应立刻折返缩小而非重复放大。 */
    internal val shouldDoubleTapZoomOut: Boolean
        get() = (animationTargetScale ?: scale) > ORIGINAL_SIZE_SNAP_THRESHOLD || offset != Offset.Zero

    fun updateViewportSize(width: Int, height: Int) {
        viewportWidth = width
        viewportHeight = height
        offset = clampOffset(offset, scale)
    }

    fun applyTransform(
        zoomChange: Float,
        panChange: Offset,
        allowRubberBand: Boolean = false,
    ) {
        if (!zoomChange.isFinite() || zoomChange <= 0f) return
        cancelAnimation()

        val rawScale = scale * zoomChange
        val nextScale = if (allowRubberBand) {
            when {
                scale < MIN_ZOOM && zoomChange < 1f ->
                    (scale * (1f + (zoomChange - 1f) * 0.35f)).coerceAtLeast(RUBBER_MIN_ZOOM)
                scale > MAX_ZOOM && zoomChange > 1f ->
                    (scale * (1f + (zoomChange - 1f) * 0.32f)).coerceAtMost(RUBBER_MAX_ZOOM)
                scale >= MIN_ZOOM && rawScale < MIN_ZOOM ->
                    (MIN_ZOOM * (1f + (rawScale / MIN_ZOOM - 1f) * 0.35f)).coerceAtLeast(RUBBER_MIN_ZOOM)
                scale <= MAX_ZOOM && rawScale > MAX_ZOOM ->
                    (MAX_ZOOM * (1f + (rawScale / MAX_ZOOM - 1f) * 0.32f)).coerceAtMost(RUBBER_MAX_ZOOM)
                else -> rawScale.coerceIn(RUBBER_MIN_ZOOM, RUBBER_MAX_ZOOM)
            }
        } else {
            val clamped = rawScale.coerceIn(MIN_ZOOM, MAX_ZOOM)
            if (clamped <= ORIGINAL_SIZE_SNAP_THRESHOLD) MIN_ZOOM else clamped
        }
        scale = nextScale
        offset = if (nextScale <= ORIGINAL_SIZE_SNAP_THRESHOLD) {
            Offset.Zero
        } else {
            clampOffset(offset + panChange, nextScale)
        }
    }

    /** 双指/单指抬起后：超限捏合弹性回位，放大态拖拽按速度自然衰减惯性滑行。 */
    fun settleAfterGesture(scope: CoroutineScope, velocity: Velocity) {
        if (scale < MIN_ZOOM || scale > MAX_ZOOM) {
            val clampedScale = scale.coerceIn(MIN_ZOOM, MAX_ZOOM)
            val clampedOffset = if (clampedScale <= ORIGINAL_SIZE_SNAP_THRESHOLD) {
                Offset.Zero
            } else {
                clampOffset(offset, clampedScale)
            }
            animateTo(scope = scope, targetScale = clampedScale, targetOffset = clampedOffset)
            return
        }
        if (scale <= ORIGINAL_SIZE_SNAP_THRESHOLD) {
            if (scale != MIN_ZOOM || offset != Offset.Zero) {
                animateReset(scope)
            }
            return
        }
        val vx = velocity.x
        val vy = velocity.y
        if (abs(vx) < MIN_FLING_VELOCITY_PX && abs(vy) < MIN_FLING_VELOCITY_PX) return

        cancelAnimation()
        val lockedScale = scale
        val decay = FloatExponentialDecaySpec(frictionMultiplier = 2.2f)
        animationJob = scope.launch {
            try {
                var currentX = offset.x
                var currentY = offset.y
                val xJob = launch {
                    if (abs(vx) >= MIN_FLING_VELOCITY_PX) {
                        animateDecay(initialValue = currentX, initialVelocity = vx, animationSpec = decay) { value, _ ->
                            val clamped = clampOffset(Offset(value, currentY), lockedScale)
                            currentX = clamped.x
                            offset = Offset(currentX, currentY)
                        }
                    }
                }
                val yJob = launch {
                    if (abs(vy) >= MIN_FLING_VELOCITY_PX) {
                        animateDecay(initialValue = currentY, initialVelocity = vy, animationSpec = decay) { value, _ ->
                            val clamped = clampOffset(Offset(currentX, value), lockedScale)
                            currentY = clamped.y
                            offset = Offset(currentX, currentY)
                        }
                    }
                }
                xJob.join()
                yJob.join()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                animationJob = null
            }
        }
    }

    fun reset() {
        cancelAnimation()
        scale = MIN_ZOOM
        offset = Offset.Zero
    }

    internal fun doubleTapZoomIn(
        position: Offset,
        size: IntSize,
        targetScale: Float = DOUBLE_TAP_ZOOM,
    ) {
        cancelAnimation()
        if (size.width > 0 && size.height > 0) {
            viewportWidth = size.width
            viewportHeight = size.height
        }
        val clampedScale = targetScale.coerceIn(MIN_ZOOM, MAX_ZOOM)
        scale = clampedScale
        offset = computeDoubleTapZoomOffset(position, size, clampedScale)
    }

    fun animateTo(
        scope: CoroutineScope,
        targetScale: Float,
        targetOffset: Offset,
        durationMillis: Int = ZOOM_ANIMATION_DURATION_MS,
    ) {
        cancelAnimation()
        val finalScale = targetScale.coerceIn(MIN_ZOOM, MAX_ZOOM).let {
            if (it <= ORIGINAL_SIZE_SNAP_THRESHOLD) MIN_ZOOM else it
        }
        val finalOffset = if (finalScale == MIN_ZOOM) {
            Offset.Zero
        } else {
            clampOffset(targetOffset, finalScale)
        }
        val startScale = scale
        val startOffset = offset
        if (startScale == finalScale && startOffset == finalOffset) return

        animationTargetScale = finalScale
        animationJob = scope.launch {
            try {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.86f,
                        stiffness = 430f,
                    ),
                ) { fraction, _ ->
                    scale = lerp(startScale, finalScale, fraction)
                    offset = Offset(
                        x = lerp(startOffset.x, finalOffset.x, fraction),
                        y = lerp(startOffset.y, finalOffset.y, fraction),
                    )
                }
                scale = finalScale
                offset = finalOffset
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                animationTargetScale = null
                animationJob = null
            }
        }
    }

    fun animateDoubleTapZoomIn(
        scope: CoroutineScope,
        position: Offset,
        size: IntSize,
        targetScale: Float = DOUBLE_TAP_ZOOM,
    ) {
        if (size.width > 0 && size.height > 0) {
            viewportWidth = size.width
            viewportHeight = size.height
        }
        val clampedScale = targetScale.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val targetOffset = computeDoubleTapZoomOffset(position, size, clampedScale)
        animateTo(scope = scope, targetScale = clampedScale, targetOffset = targetOffset)
    }

    fun animateReset(scope: CoroutineScope) {
        animateTo(scope = scope, targetScale = MIN_ZOOM, targetOffset = Offset.Zero)
    }

    internal fun cancelAnimation() {
        animationJob?.cancel()
        animationJob = null
        animationTargetScale = null
    }

    private fun clampOffset(value: Offset, targetScale: Float): Offset =
        clampReaderOffset(value, targetScale, viewportWidth, viewportHeight)
}

internal fun clampReaderOffset(
    value: Offset,
    targetScale: Float,
    viewportWidth: Int,
    viewportHeight: Int,
): Offset {
    if (targetScale <= ORIGINAL_SIZE_SNAP_THRESHOLD || viewportWidth <= 0) {
        return Offset.Zero
    }
    val maxX = max(0f, viewportWidth * (targetScale - MIN_ZOOM) / 2f)
    val maxY = max(0f, viewportHeight * (targetScale - MIN_ZOOM) / 2f)
    return Offset(
        x = value.x.coerceIn(-maxX, maxX),
        y = value.y.coerceIn(-maxY, maxY),
    )
}

/**
 * 计算双击放大后的平移量：让被双击的画面焦点停留在手指位置（并钳位在视口边界内避免黑边）。
 */
internal fun computeDoubleTapZoomOffset(
    position: Offset,
    size: IntSize,
    targetScale: Float = DOUBLE_TAP_ZOOM,
): Offset {
    if (size.width <= 0 || size.height <= 0 || targetScale <= ORIGINAL_SIZE_SNAP_THRESHOLD) {
        return Offset.Zero
    }
    val centerX = size.width / 2f
    val centerY = size.height / 2f
    val rawOffset = Offset(
        x = (centerX - position.x) * (targetScale - MIN_ZOOM),
        y = (centerY - position.y) * (targetScale - MIN_ZOOM),
    )
    return clampReaderOffset(rawOffset, targetScale, size.width, size.height)
}

internal class ReaderGestureSession(
    private val startedZoomed: Boolean = false
) {
    var sawMultiplePointers: Boolean = false
        private set
    var ownsTransform: Boolean = false
        private set
    private var wasConsumed: Boolean = false

    fun observe(pointerCount: Int, consumed: Boolean = false) {
        if (pointerCount >= 2) {
            sawMultiplePointers = true
            ownsTransform = true
        }
        if (consumed) {
            wasConsumed = true
        }
    }

    fun claimSinglePointerPan() {
        if (startedZoomed) {
            ownsTransform = true
        }
    }

    fun canDispatchTap(distance: Float, maximumDistance: Float): Boolean =
        !sawMultiplePointers && !wasConsumed && distance < maximumDistance
}

internal class ReaderFreePanTracker(
    private val touchSlop: Float
) {
    private var accumulatedPan = Offset.Zero
    private var active = false

    fun add(panChange: Offset): Offset? {
        if (active) return panChange

        accumulatedPan += panChange
        val distance = accumulatedPan.getDistance()
        if (distance <= touchSlop) return null

        active = true
        val overSlopRatio = (distance - touchSlop) / distance
        return accumulatedPan * overSlopRatio
    }
}

internal fun isReaderCenter(position: Offset, size: IntSize): Boolean {
    if (size.width <= 0 || size.height <= 0) return false

    return position.x in size.width / 3f..size.width * 2f / 3f &&
        position.y in size.height / 3f..size.height * 2f / 3f
}

internal fun resetZoomFromCenterDoubleTap(
    zoomState: ReaderZoomState,
    position: Offset,
    size: IntSize
): Boolean {
    if (!zoomState.isZoomed || !isReaderCenter(position, size)) return false

    zoomState.reset()
    return true
}

@Composable
fun rememberReaderZoomState(): ReaderZoomState = remember { ReaderZoomState() }

@Composable
private fun Modifier.readerTransformHandling(zoomState: ReaderZoomState): Modifier {
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val coroutineScope = rememberCoroutineScope()

    return this
        .onSizeChanged { zoomState.updateViewportSize(it.width, it.height) }
        .pointerInput(zoomState, touchSlop) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial
                )
                val session = ReaderGestureSession(startedZoomed = zoomState.isZoomed)
                session.observe(1)
                val freePanTracker = ReaderFreePanTracker(touchSlop)
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(firstDown.uptimeMillis, firstDown.position)

                do {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    val pressedChanges = event.changes.filter { it.pressed }
                    session.observe(pressedChanges.size)

                    when {
                        pressedChanges.size >= 2 -> {
                            velocityTracker.resetTracking()
                            zoomState.applyTransform(
                                zoomChange = event.calculateZoom(),
                                panChange = event.calculatePan(),
                                allowRubberBand = true,
                            )
                        }

                        pressedChanges.size == 1 && session.sawMultiplePointers -> {
                            val change = pressedChanges.first()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            if (zoomState.isZoomed) {
                                zoomState.applyTransform(
                                    zoomChange = 1f,
                                    panChange = change.positionChange(),
                                    allowRubberBand = true,
                                )
                            }
                        }

                        pressedChanges.size == 1 && zoomState.isZoomed -> {
                            val change = pressedChanges.first()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val panChange = change.positionChange()
                            if (session.ownsTransform) {
                                zoomState.applyTransform(zoomChange = 1f, panChange = panChange)
                            } else {
                                freePanTracker.add(panChange)?.let { appliedPan ->
                                    session.claimSinglePointerPan()
                                    zoomState.applyTransform(
                                        zoomChange = 1f,
                                        panChange = appliedPan
                                    )
                                }
                            }
                        }
                    }

                    if (session.ownsTransform) {
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })

                if (session.ownsTransform) {
                    val velocity = if (session.sawMultiplePointers) {
                        Velocity.Zero
                    } else {
                        velocityTracker.calculateVelocity()
                    }
                    zoomState.settleAfterGesture(coroutineScope, velocity)
                }
            }
        }
        .graphicsLayer(
            scaleX = zoomState.scale,
            scaleY = zoomState.scale,
            translationX = zoomState.offset.x,
            translationY = zoomState.offset.y
        )
}

@Composable
private fun Modifier.readerTapHandling(
    zoomState: ReaderZoomState,
    requireUnconsumedDown: Boolean = true,
    onNormalTap: (position: Offset, size: IntSize) -> Unit,
    onZoomedCenterTap: () -> Unit
): Modifier {
    val currentNormalTap by rememberUpdatedState(onNormalTap)
    val currentZoomedCenterTap by rememberUpdatedState(onZoomedCenterTap)
    val coroutineScope = rememberCoroutineScope()

    // 统一在单条 pointerInput 中处理单击与双击，缩放态变化不会重置手势管道，
    // 连续双击放大/缩小都能平滑无缝衔接。
    return pointerInput(zoomState, requireUnconsumedDown) {
        val tapSlopPx = 10.dp.toPx()
        val doubleTapSlopPx = 48.dp.toPx()
        var pendingSingleTapJob: Job? = null
        var lastTapUpTimeMs = 0L
        var lastTapPosition = Offset.Zero

        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = requireUnconsumedDown && !zoomState.isZoomed,
                pass = PointerEventPass.Final
            )
            var lastPosition = down.position
            val gestureSession = ReaderGestureSession()

            do {
                val event = awaitPointerEvent(pass = PointerEventPass.Final)
                val pointerCount = event.changes.count { it.pressed || it.previousPressed }
                val consumed = event.changes.any { it.isConsumed }
                gestureSession.observe(
                    pointerCount = pointerCount,
                    consumed = consumed
                )
                event.changes.firstOrNull { it.id == down.id }?.let { primaryChange ->
                    lastPosition = primaryChange.position
                }
                if (pointerCount >= 2 || consumed || (lastPosition - down.position).getDistance() >= tapSlopPx) {
                    pendingSingleTapJob?.cancel()
                    pendingSingleTapJob = null
                }
            } while (event.changes.any { it.pressed })

            if (
                gestureSession.canDispatchTap(
                    distance = (lastPosition - down.position).getDistance(),
                    maximumDistance = tapSlopPx
                )
            ) {
                val now = System.currentTimeMillis()
                val isDoubleTap = pendingSingleTapJob?.isActive == true &&
                    (now - lastTapUpTimeMs) <= DOUBLE_TAP_WINDOW_MS &&
                    (lastPosition - lastTapPosition).getDistance() <= doubleTapSlopPx

                if (isDoubleTap) {
                    pendingSingleTapJob?.cancel()
                    pendingSingleTapJob = null
                    lastTapUpTimeMs = 0L
                    if (zoomState.shouldDoubleTapZoomOut) {
                        zoomState.animateReset(coroutineScope)
                    } else {
                        zoomState.animateDoubleTapZoomIn(
                            scope = coroutineScope,
                            position = lastPosition,
                            size = size,
                        )
                    }
                } else {
                    pendingSingleTapJob?.cancel()
                    lastTapUpTimeMs = now
                    lastTapPosition = lastPosition
                    val tapPosition = lastPosition
                    val viewportSize = size
                    val wasZoomedAtTap = zoomState.isZoomed
                    pendingSingleTapJob = coroutineScope.launch {
                        delay(DOUBLE_TAP_WINDOW_MS)
                        pendingSingleTapJob = null
                        if (wasZoomedAtTap) {
                            if (zoomState.isZoomed && isReaderCenter(tapPosition, viewportSize)) {
                                currentZoomedCenterTap()
                            }
                        } else if (!zoomState.isZoomed) {
                            currentNormalTap(tapPosition, viewportSize)
                        }
                    }
                }
            }
        }
    }
}

/** Canonical reader gesture entry used by every reading mode. */
@Composable
fun Modifier.readerGestures(
    zoomState: ReaderZoomState,
    requireUnconsumedDown: Boolean = true,
    onNormalTap: (position: Offset, size: IntSize) -> Unit,
    onZoomedCenterTap: () -> Unit,
): Modifier = readerTapHandling(
    zoomState = zoomState,
    requireUnconsumedDown = requireUnconsumedDown,
    onNormalTap = onNormalTap,
    onZoomedCenterTap = onZoomedCenterTap,
).readerTransformHandling(zoomState)
