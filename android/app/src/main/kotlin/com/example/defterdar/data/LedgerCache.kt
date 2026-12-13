package com.example.defterdar.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CachedLedger(
    val snapshot: LedgerSnapshot,
    val savedAtMs: Long
)

/**
 * Son başarılı /api/ledger yanıtını cihazın özel filesDir alanında saklar.
 * İnternet veya Tailscale kesildiğinde salt-okunur çevrimdışı önizleme sağlar.
 */
object LedgerCache {
    private const val CACHE_FILE = "defterdar_ledger_cache.json"
    private const val PREFS_NAME = "defterdar_prefs"
    private const val KEY_CACHE_TS = "ledger_cache_ts"

    suspend fun save(context: Context, rawJson: String) = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(context.filesDir, CACHE_FILE)
            val tmp = File(context.filesDir, "$CACHE_FILE.tmp")
            tmp.writeText(rawJson, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(rawJson, Charsets.UTF_8)
                tmp.delete()
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_CACHE_TS, System.currentTimeMillis())
                .apply()
        }
    }

    suspend fun load(context: Context): CachedLedger? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(context.filesDir, CACHE_FILE)
            if (!file.exists() || file.length() <= 2L) return@runCatching null
            val raw = file.readText(Charsets.UTF_8)
            val snap = DefterdarApi.parseLedgerSnapshot(raw)
            val ts = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_CACHE_TS, file.lastModified())
            CachedLedger(snapshot = snap, savedAtMs = ts)
        }.getOrNull()
    }

    fun formatSavedTime(savedAtMs: Long): String {
        if (savedAtMs <= 0L) return ""
        return SimpleDateFormat("dd.MM HH:mm", Locale.forLanguageTag("tr-TR")).format(Date(savedAtMs))
    }
}
