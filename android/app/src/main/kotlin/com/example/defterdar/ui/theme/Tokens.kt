package com.example.defterdar.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Defterdar boşluk ölçeği: 4, 8, 12, 16, 24 dp.
 */
object DefterdarSpacing {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 24.dp
}

/**
 * Defterdar köşe yuvarlaklıkları: 12 dp ve 20 dp.
 */
object DefterdarCorners {
    val Small = 12.dp
    val Large = 20.dp

    val CardShape = RoundedCornerShape(Small)
    val SheetShape = RoundedCornerShape(Large)
    val TopSheetShape = RoundedCornerShape(topStart = Large, topEnd = Large)
}

/**
 * Yüzey, ayırıcı çizgi, gölge ve dokunma alanı sabitleri:
 * - Kutu içinde kutu yok; liste satırları ince çizgiyle ayrılır.
 * - Gölge yalnız + düğmesi ve panellerde kullanılır.
 * - Dokunma alanı en az 48 dp.
 */
object DefterdarSurface {
    val DividerThickness = 1.dp
    val FlatElevation = 0.dp
    val FabElevation = 6.dp
    val SheetElevation = 8.dp
    val MinTouchTarget = 48.dp
}

val DefterdarMaterialShapes = Shapes(
    extraSmall = DefterdarCorners.CardShape,
    small = DefterdarCorners.CardShape,
    medium = DefterdarCorners.CardShape,
    large = DefterdarCorners.SheetShape,
    extraLarge = DefterdarCorners.SheetShape
)
