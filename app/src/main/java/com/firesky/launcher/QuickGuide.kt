package com.firesky.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics

internal const val LEARN_FIRESKY = "Learn how to use FireSky"
private val gold = Color(0xFFFFD497)
private val mint = Color(0xFF9FEAD7)
private val lilac = Color(0xFFD2B8FF)
private val ink = Color(0xFF101427)

internal val HomeState.onHome get() = plain && brief == null && !settings && !guide && phoneUrl == null

/** Only offer unused directions at the first tile. Back still folds More or undoes Not tonight. */
internal fun HomeState.inviteAt(key: String?, first: String?) =
    offerGuide && homeReady && onHome && !browsing && !canUndo && key != null && key == first

@Composable
internal fun KeyHint(button: String, label: String) = KeyHint(label) { T(button, 15f, 600) }

@Composable
internal fun KeyHint(button: RemoteSymbol, label: String) = KeyHint(label) { ButtonIcon(button, 19) }

@Composable
private fun KeyHint(label: String, button: @Composable () -> Unit) {
    val z = LocalDz.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(8))) {
        Box(Modifier.height(z.d(22))
            .border(z.d(1.3f), Color.White.copy(alpha = .76f), RoundedCornerShape(z.d(6)))
            .padding(horizontal = z.d(7)), contentAlignment = Alignment.Center) { button() }
        T(label, 18f, 500, .94f)
    }
}

@Composable
internal fun GuideInvitation(s: HomeState, focused: State<String?>, first: String?, statusWidth: IntState, modifier: Modifier) {
    if (!s.inviteAt(focused.value, first)) return
    val z = LocalDz.current
    val pill = RoundedCornerShape(50)
    Row(
        Modifier.layout { measurable, constraints ->
            val hint = measurable.measure(constraints)
            layout(hint.width, hint.height) {
                // Leave room for both rain and a sky alert. Only placement changes when the clock widens.
                val fits = hint.width + statusWidth.intValue <= z.px(1280 - 72 - 60 - 40)
                hint.place(z.d(72).roundToPx(), z.d(if (fits) 49 else 106).roundToPx())
            }
        }.then(modifier).background(Color(0x66091021), pill).border(z.d(1), Color(0x40FFFFFF), pill)
            .padding(horizontal = z.d(20), vertical = z.d(11)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(24)),
    ) {
        KeyHint("Left", LEARN_FIRESKY)
        KeyHint("Back", "Dismiss")
    }
}

/** One page, readable at a distance. The remote is drawn only when the guide is open. */
@Composable
internal fun QuickGuide(fromHome: Boolean, glance: Boolean) {
    val z = LocalDz.current
    val sky = Brush.linearGradient(listOf(Color(0xFF101728), Color(0xFF242342), Color(0xFF554060)))
    Box(Modifier.fillMaxSize().background(sky).semantics { paneTitle = LEARN_FIRESKY }
        .padding(horizontal = z.d(88), vertical = z.d(58))) {
        Column {
            T("FIRESKY   /   REMOTE GUIDE", 17f, 600, .8f, .14f)
            Spacer(Modifier.height(z.d(14)))
            T("Your remote at a glance", 54f, 600, spacing = -.025f)
            Spacer(Modifier.height(z.d(38)))
            GuideRow(gold, "See title info",
                "Press OK again to watch. Move right to save a suggestion or choose Seen it to rate it.")
            GuideRow(mint, "Play or resume",
                "Some services open the title page or the app instead.", RemoteSymbol.PLAY_PAUSE)
            GuideRow(lilac, "See options for a tile",
                "Or hold OK. Try Finish by, Not tonight or Not interested. On Continue, choose Hide this.", RemoteSymbol.MENU)
            if (glance) GuideRow(lilac, "Open Glance while watching",
                "Check the time and weather, or switch apps.", RemoteSymbol.MENU, hold = true)
        }
        RemoteDiagram(Modifier.align(Alignment.CenterEnd).padding(end = z.d(38)))
        Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(z.d(24))) {
            Row(Modifier.background(Color.White, RoundedCornerShape(50)).padding(z.d(30), z.d(14)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(12))) {
                T("OK", 18f, 600, color = ink)
                T("Done", 24f, 600, color = ink)
            }
            KeyHint("Back", if (fromHome) "Maybe later" else "Close")
        }
    }
}

@Composable
private fun GuideRow(accent: Color, title: String, description: String, symbol: RemoteSymbol? = null, hold: Boolean = false) {
    val z = LocalDz.current
    Row(Modifier.height(z.d(100))) {
        Row(Modifier.width(z.d(158)).padding(end = z.d(54)), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(z.d(10), Alignment.End)) {
            if (hold) T("Hold", 21f, 600, color = accent)
            Box(Modifier.size(z.d(44)).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                if (symbol == null) T("OK", 19f, 600, color = ink) else ButtonIcon(symbol, 24, ink)
            }
        }
        Column(Modifier.width(z.d(650))) {
            T(title, 26f, 500)
            Spacer(Modifier.height(z.d(4)))
            T(description, 21f, 400, .82f, lines = 2)
        }
    }
}

@Composable
private fun RemoteDiagram(modifier: Modifier) {
    val z = LocalDz.current
    Canvas(modifier.size(z.d(204), z.d(490))) {
        scale(size.width / 204f, pivot = Offset.Zero) {
            val radius = CornerRadius(96f)
            // In drawing units. The canvas's own size is in pixels and would be scaled a second time.
            val body = Size(204f, 490f)
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF32344A), ink), endY = body.height), size = body, cornerRadius = radius)
            drawRoundRect(Color(0x4DFFFFFF), size = body, cornerRadius = radius, style = Stroke(1.5f))
            val ring = Offset(102f, 126f)
            drawCircle(ink, 84f, ring)
            drawCircle(Color(0xFF42465F), 64f, ring, style = Stroke(30f))
            drawCircle(gold, 43f, ring)
            drawCircle(ink, 6f, ring)
            for (y in listOf(260f, 326f)) {
                for (x in listOf(42f, 102f, 162f)) drawCircle(Color(0xFF404359), 26f, Offset(x, y))
            }
            drawCircle(lilac, 26f, Offset(162f, 260f))
            drawButtonIcon(RemoteSymbol.MENU, ink, Offset(162f, 260f), 28f)
            drawCircle(mint, 26f, Offset(102f, 326f))
            drawButtonIcon(RemoteSymbol.PLAY_PAUSE, ink, Offset(102f, 326f), 28f)
        }
    }
}
