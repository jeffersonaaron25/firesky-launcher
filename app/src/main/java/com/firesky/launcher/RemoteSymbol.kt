package com.firesky.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform

/** The same two marks are printed on the remote and shown beside actions. */
internal enum class RemoteSymbol(val description: String) {
    PLAY_PAUSE("Play/Pause"), MENU("Menu")
}

@Composable
internal fun ButtonIcon(symbol: RemoteSymbol, width: Int, color: Color = Color.White) {
    val z = LocalDz.current
    Canvas(Modifier.size(z.d(width), z.d(width * .75f)), contentDescription = symbol.description) {
        drawButtonIcon(symbol, color, center, size.width)
    }
}

// One 28 × 20 drawing, independent of which glyphs the TV's fonts support.
private val triangle = Path().apply {
    moveTo(-14f, -10f)
    lineTo(-1f, 0f)
    lineTo(-14f, 10f)
    close()
}

internal fun DrawScope.drawButtonIcon(symbol: RemoteSymbol, color: Color, at: Offset, width: Float) {
    withTransform({
        translate(at.x, at.y)
        scale(width / 28f, width / 28f, Offset.Zero)
    }) {
        when (symbol) {
            RemoteSymbol.PLAY_PAUSE -> {
                drawPath(triangle, color)
                drawLine(color, Offset(4f, -10f), Offset(4f, 10f), 4f)
                drawLine(color, Offset(12f, -10f), Offset(12f, 10f), 4f)
            }
            RemoteSymbol.MENU -> {
                for (y in -8..8 step 8) {
                    drawLine(color, Offset(-11f, y.toFloat()), Offset(11f, y.toFloat()), 3.5f, StrokeCap.Round)
                }
            }
        }
    }
}
