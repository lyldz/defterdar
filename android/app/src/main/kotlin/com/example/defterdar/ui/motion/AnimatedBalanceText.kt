package com.example.defterdar.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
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
 *
 * Float hassasiyet kaybını ve ilk kare sıçramasını önlemek için yalnız 0..1 ilerleme anime edilir:
 * - Tutar değiştiğinde [LaunchedEffect] çalışana dek önceki [toAmount] korunur (ilk kare sıçraması yok).
 * - Ara kareler Double olarak hesaplanır.
 * - Animasyon durduğunda (`progress == 1f` ve hedef güncel) daima gerçek [amount] gösterilir.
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
    val progress = remember { Animatable(1f) }
    var fromAmount by remember { mutableDoubleStateOf(amount) }
    var toAmount by remember { mutableDoubleStateOf(amount) }
    var wasPrivacy by remember { mutableStateOf(privacyMode) }

    LaunchedEffect(amount, privacyMode, reducedMotion) {
        if (privacyMode || reducedMotion || wasPrivacy || abs(toAmount - amount) < 0.005) {
            fromAmount = amount
            toAmount = amount
            progress.snapTo(1f)
        } else {
            val currentDisplayed = fromAmount + (toAmount - fromAmount) * progress.value.toDouble()
            fromAmount = currentDisplayed
            toAmount = amount
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = DefterdarMotion.balanceSpec(reducedMotion = false)
            )
            fromAmount = amount
        }
        wasPrivacy = privacyMode
    }

    val isSettledOnTarget = progress.value >= 1f && abs(toAmount - amount) < 0.005
    val displayValue = if (privacyMode || reducedMotion || isSettledOnTarget) {
        amount
    } else {
        fromAmount + (toAmount - fromAmount) * progress.value.toDouble()
    }

    Text(
        text = formatMoney(displayValue, privacyMode, currency),
        style = style,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
