package com.firesky.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

/** Only this screen uses the time at the end of the title. The clock still says what time it is. */
@Composable
internal fun FinishByScreen(s: HomeState, f: FinishBy, now: Long) {
    val z = LocalDz.current
    val pick = f.selected
    val end = pick?.let { now + it.ms }
    val later = f.later(now)
    val dark = Color(0xFF10182B)
    val warm = Color(0xFFFFE7BD)
    val pill = RoundedCornerShape(50)
    val edge = RoundedCornerShape(z.d(24))
    val left = Brush.horizontalGradient(0f to Color(0xC0071025), .5f to Color(0x66071025), .82f to Color.Transparent)
    val bottom = Brush.verticalGradient(0f to Color(0x66071025), .25f to Color.Transparent, .56f to Color.Transparent, 1f to Color(0xE6071025))
    Box(Modifier.fillMaxSize().background(left).background(bottom).padding(horizontal = z.d(66), vertical = z.d(48))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T("Finish by", 34f, 500, spacing = -.02f)
            Spacer(Modifier.weight(1f))
            T("Now   ${timeAt(now)}", 29f, 500)
        }
        Column(Modifier.align(Alignment.CenterStart).padding(bottom = z.d(44)).widthIn(max = z.d(930))) {
            val tag = pick?.let { listOfNotNull(it.card.label, it.episode).joinToString("  ·  ") }
            T(tag ?: "Tonight", 25f, 500, color = warm)
            Spacer(Modifier.height(z.d(6)))
            val title = pick?.card?.title ?: if (f.shortest == null) "No known running times" else "No match by ${timeAt(f.deadline)}"
            T(title, if (title.length > 22) 52f else 73f, 600, spacing = -.03f, lines = 2)
            Spacer(Modifier.height(z.d(10)))
            val timing = when {
                pick != null && end != null -> {
                    val mins = (pick.ms + 59_999) / 60_000
                    val left = if (pick.card.progress != null) " left" else ""
                    "$mins min$left  ·  Ends around ${timeAt(end)}"
                }
                f.shortest != null -> "Earliest finish around ${timeAt(now + f.shortest)}"
                else -> "Try again when an app shares a running time."
            }
            T(timing, 27f, 400, .95f)
            Spacer(Modifier.height(z.d(32)))
            Row(horizontalArrangement = Arrangement.spacedBy(z.d(18)), verticalAlignment = Alignment.CenterVertically) {
                val action = when {
                    pick != null && !pick.fits(now, f.deadline) -> "Check again"
                    pick != null -> "Info"
                    later != null -> "Try ${timeAt(f.times[later])}"
                    else -> "Back to Home"
                }
                T("OK   $action", 24f, 600, color = dark,
                    modifier = Modifier.background(Color.White, pill).padding(z.d(25), z.d(16)))
                if (pick != null && pick.fits(now, f.deadline)) {
                    T("Play/Pause   ${s.playbackLabel(pick.card)}", 24f, 500, modifier = Modifier.widthIn(max = z.d(540))
                        .background(Color(0xDB111C31), pill).border(z.d(1), Color(0x4DFFFFFF), pill).padding(z.d(25), z.d(16)))
                }
                if (f.another(now)) T("↓   Another", 24f, 500, modifier = Modifier
                    .background(Color(0xDB111C31), pill).border(z.d(1), Color(0x4DFFFFFF), pill).padding(z.d(25), z.d(16)))
            }
        }
        Column(Modifier.align(Alignment.BottomCenter)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = z.d(5), vertical = z.d(16))) {
                val hint = when {
                    end != null && pick.fits(now, f.deadline) -> "${pick.spareMinutes(now, f.deadline)} min to spare"
                    end != null -> "This no longer fits"
                    later != null -> "Choose a later time"
                    else -> "Back to return"
                }
                T(hint, 23f, 500)
                Spacer(Modifier.weight(1f))
                if (end != null) T("Sky at ${timeAt(end)}", 23f, 500, color = warm)
            }
            Row(Modifier.fillMaxWidth().background(glass, edge).border(z.d(1), rim, edge).padding(z.d(10)),
                horizontalArrangement = Arrangement.spacedBy(z.d(8)), verticalAlignment = Alignment.CenterVertically) {
                val start = (f.index - 2).coerceIn(0, f.times.size - 5)
                for (i in start until start + 5) {
                    val on = i == f.index
                    Box(Modifier.weight(1f).height(z.d(70)).semantics { selected = on }
                        .background(if (on) Color.White else Color.Transparent, RoundedCornerShape(z.d(15))),
                        contentAlignment = Alignment.Center) {
                        T(timeAt(f.times[i]), 28f, if (on) 600 else 500, color = if (on) dark else Color.White)
                    }
                }
            }
        }
    }
}
