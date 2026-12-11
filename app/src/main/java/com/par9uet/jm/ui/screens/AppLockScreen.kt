package com.par9uet.jm.ui.screens

import android.os.CancellationSignal
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionFilledTonalButton as FilledTonalButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.par9uet.jm.data.models.APP_LOCK_TYPE_PASSWORD
import com.par9uet.jm.data.models.APP_LOCK_TYPE_PATTERN
import com.par9uet.jm.security.BiometricAuthHelper
import com.par9uet.jm.ui.glass.GlassModal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot


/**
 * 应用锁全屏遮罩：纯系统生物识别（指纹/面容 + 系统锁屏凭据兜底），进入锁屏自动拉起系统验证。
 */
@Composable
fun AppLockScreen(
    onUnlock: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var activeSignal by remember { mutableStateOf<CancellationSignal?>(null) }

    fun launchBiometricPrompt() {
        activeSignal?.cancel()
        errorMessage = null
        activeSignal = BiometricAuthHelper.authenticate(
            context = context,
            title = "解锁 Hitonsee",
            subtitle = "验证指纹、面容或系统锁屏密码",
            onSuccess = {
                activeSignal = null
                onUnlock()
            },
            onError = { msg ->
                activeSignal = null
                errorMessage = msg
            },
            onCancel = {
                activeSignal = null
            },
        )
    }

    // 进入锁屏页后延迟极短一帧自动唤起系统生物识别，避免窗口焦点未就绪被系统忽略。
    LaunchedEffect(Unit) {
        delay(120)
        launchBiometricPrompt()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && activeSignal == null && !BiometricAuthHelper.isPromptInFlight) {
                launchBiometricPrompt()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            activeSignal?.cancel()
            activeSignal = null
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.widthIn(max = 360.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .clickable { launchBiometricPrompt() },
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Fingerprint,
                            contentDescription = "生物识别解锁",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(42.dp),
                        )
                    }
                }
                Text(
                    text = "Hitonsee 已锁定",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = errorMessage ?: "使用系统指纹、面容或锁屏密码解锁",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (errorMessage != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                FilledTonalButton(onClick = { launchBiometricPrompt() }) {
                    Text("点击验证解锁")
                }
            }
        }
    }
}

/**
 * 密码锁输入：[passwordLength] 位数字 PIN，带数字键盘与圆点进度，错误时抖动。
 */
@Composable
fun PasswordLockInput(
    title: String,
    correctPassword: String?,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    onInputComplete: ((String) -> Unit)? = null,
    passwordLength: Int = 4,
) {
    val len = passwordLength.coerceIn(4, 8)
    val scope = rememberCoroutineScope()
    val digits = remember { mutableStateListOf<Int>() }
    var isError by remember { mutableStateOf(false) }
    val shakeOffset = remember { Animatable(0f) }

    fun triggerShake() {
        scope.launch {
            shakeOffset.animateTo(0f)
            val values = listOf(-10f, 10f, -8f, 8f, -5f, 5f, 0f)
            for (v in values) {
                shakeOffset.snapTo(v)
                kotlinx.coroutines.delay(40)
            }
        }
    }

    fun pushDigit(d: Int) {
        if (isError) {
            isError = false
            digits.clear()
        }
        if (digits.size >= len) return
        digits.add(d)
        if (digits.size == len) {
            val pwd = digits.joinToString("")
            if (onInputComplete != null) {
                onInputComplete(pwd)
                digits.clear()
            } else if (pwd == correctPassword) {
                onUnlock()
            } else {
                isError = true
                triggerShake()
            }
        }
    }

    fun deleteDigit() {
        if (isError) {
            isError = false
            digits.clear()
            return
        }
        if (digits.isNotEmpty()) digits.removeAt(digits.size - 1)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = if (isError) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(24.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.offset { IntOffset(x = shakeOffset.value.dp.roundToPx(), y = 0) }
        ) {
            repeat(len) { index ->
                val filled = index < digits.size
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(
                            if (isError) MaterialTheme.colorScheme.error
                            else if (filled) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant
                        )
                )
            }
        }
        Spacer(modifier = Modifier.height(40.dp))
        NumericKeypad(
            onDigit = ::pushDigit,
            onDelete = ::deleteDigit
        )
    }
}

@Composable
private fun NumericKeypad(
    onDigit: (Int) -> Unit,
    onDelete: () -> Unit
) {
    val keyColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val contentColor = MaterialTheme.colorScheme.onSurface

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            KeyButton(1, keyColor, contentColor, onDigit)
            KeyButton(2, keyColor, contentColor, onDigit)
            KeyButton(3, keyColor, contentColor, onDigit)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            KeyButton(4, keyColor, contentColor, onDigit)
            KeyButton(5, keyColor, contentColor, onDigit)
            KeyButton(6, keyColor, contentColor, onDigit)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            KeyButton(7, keyColor, contentColor, onDigit)
            KeyButton(8, keyColor, contentColor, onDigit)
            KeyButton(9, keyColor, contentColor, onDigit)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Spacer(modifier = Modifier.size(68.dp))
            KeyButton(0, keyColor, contentColor, onDigit)
            DeleteButton(keyColor, MaterialTheme.colorScheme.error, onDelete)
        }
    }
}

@Composable
private fun KeyButton(
    digit: Int,
    bgColor: Color,
    contentColor: Color,
    onDigit: (Int) -> Unit
) {
    Box(
        modifier = Modifier
            .size(68.dp)
            .clip(CircleShape)
            .background(bgColor)
            .clickable { onDigit(digit) },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = digit.toString(),
            fontSize = 26.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor
        )
    }
}

@Composable
private fun DeleteButton(
    bgColor: Color,
    contentColor: Color,
    onDelete: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(68.dp)
            .clip(CircleShape)
            .background(bgColor)
            .clickable { onDelete() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.Backspace,
            contentDescription = "删除",
            tint = contentColor,
            modifier = Modifier.size(26.dp)
        )
    }
}

/**
 * 图案锁输入：3x3 九宫格手势锁。
 * 图案为点序号(0-8)按连接顺序拼接的字符串，例如 "01246"。
 */
@Composable
fun PatternLockInput(
    title: String,
    correctPassword: String?,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    onInputComplete: ((String) -> Unit)? = null,
) {
    val selectedDots = remember { mutableStateListOf<Int>() }
    var currentTouch by remember { mutableStateOf<Offset?>(null) }
    var isError by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 28.dp.toPx() }
    // 图案锁区域固定为 280dp，提前计算像素尺寸以避免依赖 PointerInputScope.size 类型不一致
    val gridSizePx = with(density) { 280.dp.toPx() }
    val gridSize = androidx.compose.ui.geometry.Size(gridSizePx, gridSizePx)
    val scope = rememberCoroutineScope()
    val shakeOffset = remember { Animatable(0f) }

    fun triggerShake() {
        scope.launch {
            shakeOffset.animateTo(0f)
            val values = listOf(-10f, 10f, -8f, 8f, -5f, 5f, 0f)
            for (v in values) {
                shakeOffset.snapTo(v)
                kotlinx.coroutines.delay(40)
            }
        }
    }

    fun tryAddDot(position: Offset) {
        val dotCenters = computeDotCenters(gridSize)
        for (index in 0 until 9) {
            if (index in selectedDots) continue
            val center = dotCenters[index]
            if (hypot(position.x - center.x, position.y - center.y) <= hitRadiusPx) {
                selectedDots.add(index)
                break
            }
        }
    }

    fun complete() {
        val pattern = selectedDots.joinToString("")
        if (pattern.isBlank()) return
        currentTouch = null
        if (onInputComplete != null) {
            onInputComplete(pattern)
            selectedDots.clear()
        } else if (pattern == correctPassword) {
            onUnlock()
        } else {
            isError = true
            triggerShake()
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = if (isError) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .size(280.dp)
                .offset { IntOffset(x = shakeOffset.value.dp.roundToPx(), y = 0) }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            isError = false
                            selectedDots.clear()
                            currentTouch = offset
                            tryAddDot(offset)
                        },
                        onDrag = { change, _ ->
                            currentTouch = change.position
                            tryAddDot(change.position)
                            change.consume()
                        },
                        onDragEnd = { complete() },
                        onDragCancel = {
                            currentTouch = null
                            selectedDots.clear()
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawPattern(
                    selectedDots = selectedDots.toList(),
                    currentTouch = currentTouch,
                    isError = isError
                )
            }
        }
    }
}

private fun computeDotCenters(size: androidx.compose.ui.geometry.Size): List<Offset> {
    val w = size.width
    val h = size.height
    val xs = listOf(w * 0.2f, w * 0.5f, w * 0.8f)
    val ys = listOf(h * 0.2f, h * 0.5f, h * 0.8f)
    val centers = ArrayList<Offset>(9)
    for (row in 0..2) {
        for (col in 0..2) {
            centers.add(Offset(xs[col], ys[row]))
        }
    }
    return centers
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPattern(
    selectedDots: List<Int>,
    currentTouch: Offset?,
    isError: Boolean
) {
    val centers = computeDotCenters(size)
    val accent = Color(0xFF6750A4)
    val lineColor = if (isError) Color.Red else accent
    val dotFillColor = if (isError) Color.Red else accent
    val dotEmptyColor = Color(0xFF9E9E9E)

    // 连接线
    if (selectedDots.isNotEmpty()) {
        for (i in 0 until selectedDots.size - 1) {
            val start = centers[selectedDots[i]]
            val end = centers[selectedDots[i + 1]]
            drawLine(
                color = lineColor,
                start = start,
                end = end,
                strokeWidth = 8f
            )
        }
        // 从最后一个点到当前触摸位置的引导线
        currentTouch?.let { touch ->
            val last = centers[selectedDots.last()]
            drawLine(
                color = lineColor.copy(alpha = 0.5f),
                start = last,
                end = touch,
                strokeWidth = 8f
            )
        }
    }

    // 绘制 9 个点
    for (index in 0..8) {
        val center = centers[index]
        val selected = index in selectedDots
        if (selected) {
            drawCircle(
                color = dotFillColor,
                radius = 18f,
                center = center
            )
            drawCircle(
                color = dotFillColor,
                radius = 9f,
                center = center,
                style = Stroke(width = 6f)
            )
        } else {
            drawCircle(
                color = dotEmptyColor,
                radius = 9f,
                center = center
            )
        }
    }
}

/**
 * 设置应用锁密码弹窗：要求用户输入两次相同密码/图案后确认。
 * 密码长度通过 [passwordLength] 指定（仅对密码类型生效）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetAppLockPasswordDialog(
    lockType: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    passwordLength: Int = 4,
    visible: Boolean = true,
) {
    var firstInput by remember { mutableStateOf<String?>(null) }
    var secondInput by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(visible) {
        if (visible) {
            firstInput = null
            secondInput = null
            error = null
        }
    }

    val title = if (firstInput == null) {
        "请设置${if (lockType == APP_LOCK_TYPE_PATTERN) "图案" else "密码"}"
    } else {
        "请再次输入以确认"
    }

    GlassModal(
        visible = visible,
        onDismissRequest = onDismiss,
        surfaceId = "app-lock-${lockType}-glass-modal",
        modifier = Modifier.widthIn(max = 400.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            error?.let {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            if (lockType == APP_LOCK_TYPE_PATTERN) {
                PatternLockInput(
                    title = "",
                    correctPassword = null,
                    onUnlock = {},
                    onInputComplete = { pattern ->
                        if (firstInput == null) {
                            firstInput = pattern
                            error = null
                        } else {
                            secondInput = pattern
                            if (secondInput == firstInput) {
                                onConfirm(pattern)
                            } else {
                                error = "两次输入不一致，请重新设置"
                                firstInput = null
                                secondInput = null
                            }
                        }
                    }
                )
            } else {
                PasswordLockInput(
                    title = "",
                    correctPassword = null,
                    onUnlock = {},
                    passwordLength = passwordLength,
                    onInputComplete = { pwd ->
                        if (firstInput == null) {
                            firstInput = pwd
                            error = null
                        } else {
                            secondInput = pwd
                            if (secondInput == firstInput) {
                                onConfirm(pwd)
                            } else {
                                error = "两次输入不一致，请重新设置"
                                firstInput = null
                                secondInput = null
                            }
                        }
                    }
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    }
}
