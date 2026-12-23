package com.example.defterdar.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.defterdar.MainActivity
import com.example.defterdar.R

object NotificationHelper {
    const val CHANNEL_UPDATES = "defterdar_updates"
    const val CHANNEL_REMINDERS = "defterdar_reminders"
    const val EXTRA_OPEN_UPDATE = "extra_open_update"
    private const val NOTIF_ID_UPDATE = 1007
    private const val BRAND_NAVY_COLOR = 0xFF1E3A8A.toInt()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "Uygulama Güncellemeleri",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Yeni Defterdar sürümü yayınlandığında bildirim gönderir."
            enableLights(true)
            lightColor = BRAND_NAVY_COLOR
        }

        val remindersChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            "Finansal Hatırlatmalar",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Fatura, aidat ve dönem kapanış hatırlatmaları."
        }

        nm.createNotificationChannel(updatesChannel)
        nm.createNotificationChannel(remindersChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun showUpdateNotification(context: Context, release: AppReleaseInfo): Boolean {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return false
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannelCompat(CHANNEL_UPDATES)?.importance == NotificationManagerCompat.IMPORTANCE_NONE
        ) return false

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_UPDATE, true)
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, NOTIF_ID_UPDATE, launchIntent, pendingFlags)

        val shortNotes = release.releaseNotes
            .lineSequence()
            .map { it.trim().trimStart('-', '*', '•').trim() }
            .firstOrNull { it.isNotBlank() }
            ?: "Yeni iyileştirmeler ve hata düzeltmeleri hazır."

        val title = "Defterdar v${release.versionName} Hazır"
        val body = "$shortNotes İndirmek ve kurmak için dokunun."

        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_defterdar)
            .setColor(BRAND_NAVY_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_UPDATE, notification)
            true
        } catch (_: SecurityException) {
            false // Kullanıcı bildirim iznini sonradan kapattıysa sessizce geç
        }
    }

    private const val PREFS_NAME = "defterdar_prefs"
    private const val KEY_CYCLE_NOTIF_ENABLED = "cycle_summary_notif_enabled"
    private const val KEY_LAST_CLOSING_NOTIFIED = "last_closing_notified_label"
    private const val NOTIF_ID_CYCLE_SUMMARY = 1012

    fun isCycleSummaryEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_CYCLE_NOTIF_ENABLED, true)
    }

    fun setCycleSummaryEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CYCLE_NOTIF_ENABLED, enabled)
            .apply()
    }

    /** Dönem başı (15'i) kapanış özeti bildirimini her dönem için yalnızca 1 kez gönderir. */
    fun maybeShowCycleClosingNotification(
        context: Context,
        cycleLabel: String,
        totalText: String,
        ortakHalfText: String
    ) {
        if (cycleLabel.isBlank() || !isCycleSummaryEnabled(context)) return
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_CLOSING_NOTIFIED, "") == cycleLabel) return

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, NOTIF_ID_CYCLE_SUMMARY, launchIntent, pendingFlags)

        val title = "Dönem Kapanış Özeti • $cycleLabel"
        val body = "Toplam harcama: $totalText • Ortak hesap kalanı: $ortakHalfText"

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_defterdar)
            .setColor(BRAND_NAVY_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_CYCLE_SUMMARY, notification)
            prefs.edit().putString(KEY_LAST_CLOSING_NOTIFIED, cycleLabel).apply()
        } catch (_: SecurityException) {
            // İzin kapalıysa sessizce geç
        }
    }
}
