package com.par9uet.jm.security

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.par9uet.jm.utils.log

/**
 * 原生系统生物识别认证封装（minSdk = 30，无需引入额外 FragmentActivity / biometric 依赖）。
 *
 * 允许强/弱生物识别（屏下指纹、侧边指纹、面容）并自动回退系统锁屏凭据（PIN/图案/密码），
 * 用户无需在应用内单独维护密码或九宫格。
 */
object BiometricAuthHelper {
    private const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    /**
     * 系统生物识别或锁屏凭据弹窗活跃期间置 true，避免在设置页开关应用锁验证时
     * 触发 ON_PAUSE 误把应用重新锁住。
     */
    @Volatile
    var isPromptInFlight: Boolean = false
        private set

    fun canAuthenticate(context: Context): Boolean {
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        return runCatching {
            manager.canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }

    fun unavailableReason(context: Context): String {
        val manager = context.getSystemService(BiometricManager::class.java)
            ?: return "当前设备不支持系统生物识别验证"
        val status = runCatching { manager.canAuthenticate(ALLOWED_AUTHENTICATORS) }
            .getOrDefault(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE)
        return when (status) {
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                "请先在手机系统设置中录入指纹、面容或锁屏密码"
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                "当前设备不支持生物识别或锁屏验证"
            else ->
                "系统生物识别暂时不可用，请稍后重试"
        }
    }

    fun authenticate(
        context: Context,
        title: String = "验证身份以解锁 Hitonsee",
        subtitle: String = "使用系统指纹、面容或锁屏密码",
        onSuccess: () -> Unit,
        onError: (String) -> Unit = {},
        onCancel: () -> Unit = {},
    ): CancellationSignal? {
        if (!canAuthenticate(context)) {
            onError(unavailableReason(context))
            return null
        }

        val cancellationSignal = CancellationSignal()
        val executor = ContextCompat.getMainExecutor(context)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                isPromptInFlight = false
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                isPromptInFlight = false
                val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                if (cancelled) {
                    onCancel()
                } else {
                    log("BiometricAuth", "auth error($errorCode): $errString")
                    onError(errString.toString().ifBlank { "身份验证失败，请重试" })
                }
            }

            override fun onAuthenticationFailed() {
                // 单次指纹不匹配由系统弹窗提示重试，不关闭弹窗也不清 isPromptInFlight。
            }
        }

        return runCatching {
            isPromptInFlight = true
            val prompt = BiometricPrompt.Builder(context)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
                .build()
            prompt.authenticate(cancellationSignal, executor, callback)
            cancellationSignal
        }.getOrElse { error ->
            isPromptInFlight = false
            log("BiometricAuth", "launch failed: ${error.message}")
            onError("无法调起系统生物识别，请检查系统锁屏设置")
            null
        }
    }
}
