package com.example.defterdar.ui

import android.content.Context
import com.example.defterdar.data.PreviousClosing

/**
 * Dönem başı uyarısı tarihe bağlı değildir: önceki dönemin kapanışı varsa ve kullanıcı
 * aynı dönem için kapatmadıysa gösterilir (dönem değişiminden günler sonra açan da görür).
 */
internal fun shouldShowClosingBanner(
    enabled: Boolean,
    previous: PreviousClosing?,
    dismissedCycleEnd: String?
): Boolean {
    if (!enabled || previous == null) return false
    if (previous.cycleEnd.isBlank() || previous.cycleEnd == dismissedCycleEnd) return false
    return previous.cycleTotal > 0.0 || previous.cycleIncome > 0.0
}

/** Kapatılan dönemin bitiş tarihini cihazda saklar; sonraki dönem için uyarı yeniden çıkar. */
object ClosingBannerStore {
    private const val PREFS_NAME = "defterdar_prefs"
    private const val KEY_DISMISSED_END = "closing_banner_dismissed_cycle_end"

    fun dismissedCycleEnd(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_DISMISSED_END, null)

    fun dismiss(context: Context, cycleEnd: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_DISMISSED_END, cycleEnd).apply()
    }
}
