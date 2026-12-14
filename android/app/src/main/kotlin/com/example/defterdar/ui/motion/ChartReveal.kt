package com.example.defterdar.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.example.defterdar.ui.theme.DefterdarMotion
import com.example.defterdar.ui.theme.LocalReducedMotion

/**
 * Grafikler ilk açılışta bir kez çizilir; sistem animasyonu kapalıysa anında 1f döner.
 */
@Composable
fun rememberChartRevealProgress(): Float {
    val reducedMotion = LocalReducedMotion.current
    val progress = remember { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (reducedMotion) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = DefterdarMotion.chartSpec(reducedMotion = false)
            )
        }
    }

    return progress.value
}
