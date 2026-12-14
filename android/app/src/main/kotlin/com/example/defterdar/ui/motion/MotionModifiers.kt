package com.example.defterdar.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.defterdar.ui.theme.DefterdarMotion
import com.example.defterdar.ui.theme.LocalReducedMotion
import kotlinx.coroutines.launch

/**
 * Düğme basıldığında hafif küçülme efekti ([DefterdarMotion.ButtonPressedScale]).
 * Sistem animasyonları kapalıysa ([LocalReducedMotion]) ölçek sabit 1f kalır.
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true
): Modifier = composed {
    val reducedMotion = LocalReducedMotion.current
    val isPressed by interactionSource.collectIsPressedAsState()
    val targetScale = if (enabled && !reducedMotion && isPressed) {
        DefterdarMotion.ButtonPressedScale
    } else {
        1f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = DefterdarMotion.pressSpec(reducedMotion),
        label = "pressScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Alttan açılan panel içeriği için sekmesiz (zıplamasız) yaylı giriş.
 * Sistem animasyonları kapalıysa anında son konumda görünür.
 */
@Composable
fun SheetSpringEnter(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val reducedMotion = LocalReducedMotion.current
    val initialOffsetPx = with(LocalDensity.current) { 24.dp.toPx() }
    val offsetY = remember { Animatable(if (reducedMotion) 0f else initialOffsetPx) }
    val alpha = remember { Animatable(if (reducedMotion) 1f else 0.85f) }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            offsetY.snapTo(0f)
            alpha.snapTo(1f)
        } else {
            val spec = DefterdarMotion.sheetSpringSpec<Float>(reducedMotion = false)
            launch { offsetY.animateTo(0f, animationSpec = spec) }
            launch { alpha.animateTo(1f, animationSpec = spec) }
        }
    }

    Box(
        modifier = modifier.graphicsLayer {
            translationY = offsetY.value
            this.alpha = alpha.value
        }
    ) {
        content()
    }
}
