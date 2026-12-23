package com.example.defterdar.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Parmak izi / Yüz tanıma (BiometricPrompt) yardımcı sınıfı.
 * Tüm çağrılar runCatching ile sarılıdır; donanım desteklemeyen cihazlarda sessizce PIN'e düşer.
 */
object BiometricHelper {
    private const val PREFS_NAME = "defterdar_prefs"
    private const val KEY_BIO_ENABLED = "biometric_enabled"
    private const val KEY_BIO_PIN = "biometric_pin"

    fun isDeviceSupported(context: Context): Boolean = runCatching {
        val bm = BiometricManager.from(context)
        bm.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BIO_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BIO_ENABLED, enabled)
        if (!enabled) editor.remove(KEY_BIO_PIN)
        editor.apply()
    }

    fun savePinIfEnabled(context: Context, pin: String) {
        if (!isEnabled(context) || pin.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BIO_PIN, pin)
            .apply()
    }

    fun clearSavedPin(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove(KEY_BIO_PIN).apply()
    }

    fun getSavedPin(context: Context): String? {
        if (!isEnabled(context)) return null
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BIO_PIN, null)
            ?.takeIf { it.isNotBlank() }
    }

    fun authenticate(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        runCatching {
            val executor = ContextCompat.getMainExecutor(activity)
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
            val prompt = BiometricPrompt(activity, executor, callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Defterdar Biyometrik Giriş")
                .setSubtitle("Devam etmek için parmak izinizi veya yüzünüzü doğrulayın")
                .setNegativeButtonText("PIN Kullan")
                .build()
            prompt.authenticate(info)
        }.onFailure {
            onError("Biyometrik doğrulama başlatılamadı.")
        }
    }
}
