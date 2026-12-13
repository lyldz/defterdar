package com.example.defterdar.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.theme.DefterdarMotion
import com.example.defterdar.ui.theme.LocalReducedMotion
import kotlin.math.abs

/**
 * Bakiye rakamı 400 ms akarak değişir; gizli moddayken ([privacyMode]) veya
 * sistem animasyonları kapalıyken ([LocalReducedMotion]) akmadan anında güncellenir.
 */
@Composable
fun AnimatedBalanceText(
    amount: Double,
    privacyMode: Boolean,
    currency: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotion.current
    val animated = remember { Animatable(amount.toFloat()) }
    var wasPrivacy by remember { mutableStateOf(privacyMode) }

    LaunchedEffect(amount, privacyMode, reducedMotion) {
        val target = amount.toFloat()
        if (privacyMode || reducedMotion || wasPrivacy || abs(animated.value - target) < 0.01f) {
            animated.snapTo(target)
        } else {
            animated.animateTo(
                targetValue = target,
                animationSpec = DefterdarMotion.balanceSpec(reducedMotion = false)
            )
        }
        wasPrivacy = privacyMode
    }

    val displayValue = if (privacyMode || reducedMotion) amount else animated.value.toDouble()
    Text(
        text = formatMoney(displayValue, privacyMode, currency),
        style = style,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
