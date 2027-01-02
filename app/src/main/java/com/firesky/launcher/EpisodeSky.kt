package com.firesky.launcher

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/** A still illustration for new episodes, whose own picture could give something away. */
internal fun Modifier.episodeSky() = drawWithCache {
    val w = size.width
    val h = size.height
    val sky = Brush.verticalGradient(0f to Color(0xFF121D46), .48f to Color(0xFF655585), .76f to Color(0xFFFFAD7E))
    fun ridge(vararg heights: Float) = Path().apply {
        moveTo(0f, h)
        heights.forEachIndexed { i, y -> lineTo(i * w / heights.lastIndex, y * h) }
        lineTo(w, h)
        close()
    }
    val far = ridge(.61f, .55f, .58f, .51f, .59f, .65f, .61f, .69f, .66f, .71f, .63f, .69f, .62f)
    val near = ridge(.48f, .56f, .63f, .62f, .69f, .76f, .8f, .74f, .72f, .63f, .67f, .56f)
    val veil = Brush.horizontalGradient(listOf(Color(0xAC080F24), Color.Transparent))
    onDrawBehind {
        drawRect(sky)
        drawCircle(Color(0xFFFFE3BB), h * .087f, Offset(w * .8f, h * .32f))
        drawPath(far, Color(0xFF51476D))
        drawPath(near, Color(0xFF1B223F))
        drawRect(veil)
    }
}
