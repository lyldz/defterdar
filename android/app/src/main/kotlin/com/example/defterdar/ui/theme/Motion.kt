package com.example.defterdar.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Defterdar hareket sabitleri:
 * - Sekme değişimi: 200 ms yumuşak geçiş, kayan gösterge
 * - Alttan paneller: yaylı, sekmesiz (zıplamasız)
 * - Bakiye: rakam 400 ms akarak değişir; gizli moddayken akmaz
 * - Grafikler: ilk açılışta bir kez çizilir
 * - Düğmeler: basınca hafif küçülme
 * - Telefonda animasyon kapalıysa: hepsi anında (0 ms / snap)
 */
object DefterdarMotion {
    const val InstantMs = 0
    const val PressMs = 100
    const val TabMs = 200
    const val BalanceMs = 400
    const val ChartMs = 450

    /** Düğmeye basıldığında hafif küçülme oranı. */
    const val ButtonPressedScale = 0.96f

    /** İşlem satırında sağa/sola kaydırma eşiği. */
    const val SwipeActionThresholdFraction = 0.28f

    /** Alttan paneller için sekmesiz (zıplamasız) yay parametreleri. */
    const val SheetDampingRatio = Spring.DampingRatioNoBouncy
    const val SheetStiffness = Spring.StiffnessMediumLow

    fun duration(ms: Int, reducedMotion: Boolean): Int =
        if (reducedMotion) InstantMs else ms

    fun <T> tabSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = TabMs, easing = FastOutSlowInEasing)

    fun <T> balanceSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = BalanceMs, easing = FastOutSlowInEasing)

    fun <T> chartSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = ChartMs, easing = FastOutSlowInEasing)

    fun <T> sheetSpringSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = SheetDampingRatio,
                stiffness = SheetStiffness
            )
        }

    fun <T> pressSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = PressMs, easing = FastOutSlowInEasing)
}

val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * Cihaz ayarlarında sistem animasyonları kapatılmışsa (`ANIMATOR_DURATION_SCALE == 0f`) true döner.
 */
fun isReducedMotionEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    ) == 0f
}.getOrDefault(false)

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { isReducedMotionEnabled(context) }
}
