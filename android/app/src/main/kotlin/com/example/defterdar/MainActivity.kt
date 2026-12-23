package com.example.defterdar

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.example.defterdar.ui.DefterdarApp
import com.example.defterdar.ui.theme.DefterdarTheme
import com.example.defterdar.update.NotificationHelper
import com.example.defterdar.update.UpdateCheckJobService
import com.example.defterdar.widget.DefterdarWidgetProvider

class MainActivity : FragmentActivity() {
  private var openUpdateSignal by mutableIntStateOf(0)
  private var quickEntryMode by mutableIntStateOf(-1)
  private var quickEntrySignal by mutableIntStateOf(0)
  private var themeMode by mutableStateOf("system") // "system", "light", "dark"

  private fun consumeWidgetIntent(src: Intent?) {
    if (src == null) return
    val mode = src.getIntExtra(DefterdarWidgetProvider.EXTRA_QUICK_ENTRY_MODE, -1)
    if (mode >= 0) {
      quickEntryMode = mode
      quickEntrySignal += 1
      src.removeExtra(DefterdarWidgetProvider.EXTRA_QUICK_ENTRY_MODE)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val prefs = getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE)
    themeMode = prefs.getString("theme_mode", "light") ?: "light"

    // Arka plan 6 saatlik sessiz güncelleme kontrolünü ve bildirim kanallarını güvenli şekilde başlat
    runCatching { UpdateCheckJobService.schedulePeriodic(applicationContext) }
    if (intent?.getBooleanExtra(NotificationHelper.EXTRA_OPEN_UPDATE, false) == true) {
      openUpdateSignal += 1
      intent.removeExtra(NotificationHelper.EXTRA_OPEN_UPDATE)
    }
    consumeWidgetIntent(intent)

    setContent {
      val systemDark = isSystemInDarkTheme()
      val isDark = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark
      }

      LaunchedEffect(isDark) {
        val barStyle = if (isDark) {
          SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
          SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
      }

      DefterdarTheme(darkTheme = isDark) {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background
        ) {
          DefterdarApp(
            openUpdateSignal = openUpdateSignal,
            quickEntryMode = quickEntryMode,
            quickEntrySignal = quickEntrySignal,
            themeMode = themeMode,
            onThemeModeChange = { next ->
              themeMode = next
              prefs.edit().putString("theme_mode", next).apply()
            }
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (intent.getBooleanExtra(NotificationHelper.EXTRA_OPEN_UPDATE, false)) {
      openUpdateSignal += 1
      intent.removeExtra(NotificationHelper.EXTRA_OPEN_UPDATE)
    }
    consumeWidgetIntent(intent)
  }
}
