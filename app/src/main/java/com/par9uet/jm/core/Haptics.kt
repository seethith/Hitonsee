package com.par9uet.jm.core

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.MainThread

/**
 * 全站统一三级极简机械触觉反馈（系统关震动时静默 no-op）：
 * - [tick]：极轻刻度（切频道、筛选、进度条跨页、滑块刻度）；
 * - [confirm]：干脆确认（下拉刷新过阈值、边界拉拽翻章触发、多选勾选）；
 * - [success]：双拍确认（收藏成功、缓存开始）；
 * - [deleteMulti]：沉稳多段警示（批量删除等破坏性操作）。
 */
object AppHaptics {
    @Volatile
    private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    private fun vibratorOrNull(): Vibrator? {
        val context = appContext ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(VibratorManager::class.java)
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun canVibrate(): Boolean {
        val vibrator = vibratorOrNull() ?: return false
        return vibrator.hasVibrator()
    }

    /** 极轻机械刻度：高频切换与进度条跨页不累手。 */
    @MainThread
    fun tick() {
        if (!canVibrate()) return
        val vibrator = vibratorOrNull() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(8L, 38))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(8L)
        }
    }

    /** 干脆单拍确认：下拉阈值、边缘翻章就绪、多选勾选。 */
    @MainThread
    fun confirm() {
        if (!canVibrate()) return
        val vibrator = vibratorOrNull() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(14L, 92))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(14L)
        }
    }

    /** 收藏成功：轻盈双拍确认震动。 */
    @MainThread
    fun success() {
        if (!canVibrate()) return
        val vibrator = vibratorOrNull() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 12L, 24L, 16L),
                    intArrayOf(0, 75, 0, 140),
                    -1,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(32L)
        }
    }

    /** 删除漫画：由轻到重的多层次震动。 */
    @MainThread
    fun deleteMulti() {
        if (!canVibrate()) return
        val vibrator = vibratorOrNull() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 16L, 28L, 24L, 40L, 36L),
                    intArrayOf(0, 70, 0, 140, 0, 220),
                    -1,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(longArrayOf(0L, 16L, 28L, 24L, 40L, 36L), -1)
        }
    }
}
