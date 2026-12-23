package com.example.defterdar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.defterdar.MainActivity
import com.example.defterdar.R
import com.example.defterdar.ui.formatMoney

/**
 * Defterdar Ana Ekran Widget'ı: Kalan net bakiyeyi (gizli mod uyumlu) ve
 * tek dokunuşla Fiş Tara / Hızlı Harcama kısayollarını sunar.
 */
class DefterdarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id)
        }
    }

    companion object {
        private const val PREFS_NAME = "defterdar_prefs"
        private const val KEY_WIDGET_BALANCE = "widget_balance_text"
        private const val KEY_WIDGET_CYCLE = "widget_cycle_label"
        private const val KEY_WIDGET_AMOUNT = "widget_balance_amount"
        private const val KEY_WIDGET_CURRENCY = "widget_balance_currency"
        const val EXTRA_QUICK_ENTRY_MODE = "extra_quick_entry_mode"

        fun saveAndRefresh(context: Context, balance: Double, currency: String, cycleLabel: String, privacyMode: Boolean) {
            runCatching {
                val text = formatMoney(balance, privacyMode, currency)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_WIDGET_BALANCE, text)
                    .putString(KEY_WIDGET_CYCLE, cycleLabel)
                    .putString(KEY_WIDGET_AMOUNT, balance.toString())
                    .putString(KEY_WIDGET_CURRENCY, currency)
                    .apply()

                refreshAll(context)
            }
        }

        private fun refreshAll(context: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context)
                for (id in mgr.getAppWidgetIds(ComponentName(context, DefterdarWidgetProvider::class.java))) {
                    updateSingleWidget(context, mgr, id)
                }
            }
        }

        /** Gizlilik değişince yalnız maskeyi günceller; ekranda eski dönem açık olsa da bakiye değişmez. */
        fun setPrivacy(context: Context, privacyMode: Boolean) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val balance = prefs.getString(KEY_WIDGET_AMOUNT, null)?.toDoubleOrNull()
            if (balance == null) {
                // Tutar henüz saklanmamış: gizlenecekse yazıyı maskele, açılacaksa yenilemeyi bekle
                if (privacyMode && prefs.contains(KEY_WIDGET_BALANCE)) {
                    prefs.edit().putString(KEY_WIDGET_BALANCE, formatMoney(0.0, true, "TRY")).apply()
                    refreshAll(context)
                }
                return
            }
            saveAndRefresh(
                context, balance, prefs.getString(KEY_WIDGET_CURRENCY, "TRY") ?: "TRY",
                prefs.getString(KEY_WIDGET_CYCLE, "") ?: "", privacyMode
            )
        }

        private fun updateSingleWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val balanceText = prefs.getString(KEY_WIDGET_BALANCE, "Defterdar'ı aç") ?: "Defterdar'ı aç"
            val cycleText = prefs.getString(KEY_WIDGET_CYCLE, "") ?: ""

            val views = RemoteViews(context.packageName, R.layout.widget_defterdar)
            views.setTextViewText(R.id.widget_balance, balanceText)
            views.setTextViewText(R.id.widget_cycle, cycleText)

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 300, openAppIntent, flags))

            val scanIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_QUICK_ENTRY_MODE, 0)
            }
            views.setOnClickPendingIntent(R.id.widget_btn_scan, PendingIntent.getActivity(context, 301, scanIntent, flags))

            val addIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_QUICK_ENTRY_MODE, 1)
            }
            views.setOnClickPendingIntent(R.id.widget_btn_add, PendingIntent.getActivity(context, 302, addIntent, flags))

            mgr.updateAppWidget(widgetId, views)
        }
    }
}
