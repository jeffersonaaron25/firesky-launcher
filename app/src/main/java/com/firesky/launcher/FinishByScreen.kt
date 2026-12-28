package com.firesky.launcher

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

/** A still illustration for episodes. Both sizes use the same 16:9 composition. */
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

/** Never borrow a frame from the provider for an episode the viewer hasn't seen. */
private fun HomeState.thumbnail(c: Card, key: String?): ImageBitmap? {
    if (c.kind == Kind.KODI && kodi?.path != c.link) return null
    return thumbs[c.key] ?: key?.let { thumbs["t-$it"] }
}

/** Take a snapshot per visit, independent of later metadata, cache fills and clock ticks.
 * Only the opening match can be blank, with a separate deadline so a slow read can finish. */
@Composable
private fun previewLogo(s: HomeState, f: FinishBy, now: Long, act: Actions): Logo {
    fun path(choice: Choice) = s.detailKey(choice.card)?.let(s.details::get)?.logo
    val pick = f.selected
    val opening = f.opening
    SideEffect { f.opening = false }
    val initialPath = remember(f, pick) { pick?.let(::path) }
    var form by remember(f, pick) {
        val cached = initialPath?.let(act::cachedLogo) ?: Logo.Text
        mutableStateOf(if (cached == Logo.Unloaded && !opening) Logo.Text else cached)
    }
    if (form == Logo.Unloaded) LaunchedEffect(f, pick) {
        delay(130) // Leave a frame for the text to draw within 150 ms.
        if (form == Logo.Unloaded) form = Logo.Text
    }

    // One reader per open chooser. Let an in-flight decode finish, then skip obsolete
    // neighbours. Only background work waits for a pause in key repeats.
    val wanted by rememberUpdatedState(f.index to f.nearby(now).mapNotNull(::path).distinct())
    LaunchedEffect(f, act) {
        var first = opening
        snapshotFlow { wanted }.conflate().collect { request ->
            if (!first) delay(120)
            first = false
            for (path in request.second) {
                if (request != wanted) break
                val image = when (val cached = act.cachedLogo(path)) {
                    Logo.Unloaded -> act.logo(path, cachedOnly = true)
                    is Logo.Ready -> cached.image
                    Logo.Text -> null
                }
                // Only the first visit's reserved space can still take a result.
                if (path == initialPath && form == Logo.Unloaded) form = image?.let(Logo::Ready) ?: Logo.Text
            }
        }
    }
    return form
}

@Composable
private fun PreviewTitle(c: Card, logo: Logo) {
    val z = LocalDz.current
    val long = c.title.length > 26
    val size = when {
        long -> 41f
        c.title.length > 20 -> 51f
        else -> 62f
    }
    Box(Modifier.height(z.d(if (long) 104 else 84)), contentAlignment = Alignment.CenterStart) {
        when (logo) {
            is Logo.Ready -> TitleLogo(logo.image, c.title, 480f, 78f)
            Logo.Text -> T(c.title, size, 600, spacing = -.03f, lines = if (long) 2 else 1)
            Logo.Unloaded -> Unit
        }
    }
}

/** Just enough to choose. The runtime always belongs to this choice, never to the show's overview. */
@Composable
private fun MatchPreview(s: HomeState, pick: Choice, end: Long, logo: Logo, warm: Color) {
    val z = LocalDz.current
    val c = pick.card
    val key = s.detailKey(c)
    val info = key?.let(s.details::get)
    val unstarted = c.unstartedEpisode
    val thumb = if (unstarted) null else s.thumbnail(c, key)
    val genres = info?.genres.orEmpty().filter { it.isNotBlank() }.take(2)
    val label = s.saved[c.hideId]?.label(Passed.today()) ?: if (c.saved) "Film" else c.label
    val tags = listOfNotNull(label, pick.episode?.takeUnless { unstarted }) + genres
    val story = when {
        unstarted -> if (info?.overview.isNullOrBlank()) "" else "Press OK for the series description"
        else -> info?.overview.orEmpty().ifBlank { c.why.ifBlank { c.sub } }
    }
    val mins = (pick.ms + 59_999) / 60_000
    val left = if (c.progress != null) " left" else ""
    // Keep the actions and time strip anchored when the synopsis, picture or lettering changes.
    Row(Modifier.fillMaxWidth().height(z.d(292)), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(tags.joinToString("  ·  "), 22f, 500, color = warm)
            Spacer(Modifier.height(z.d(6)))
            PreviewTitle(c, logo)
            Spacer(Modifier.height(z.d(6)))
            T("$mins min$left  ·  Ends around ${timeAt(end)}", 26f, 500)
            if (story.isNotBlank()) {
                Spacer(Modifier.height(z.d(14)))
                Box(Modifier.widthIn(max = z.d(690))) { Synopsis(story, height = 1.26f) }
            }
        }
        if (thumb != null || unstarted) {
            Spacer(Modifier.width(z.d(56)))
            val frame = RoundedCornerShape(z.d(20))
            val picture = Modifier.size(z.d(400), z.d(225)).clip(frame).border(z.d(1), Color(0x40FFFFFF), frame)
            if (thumb != null) Image(thumb, null, picture, contentScale = ContentScale.Crop)
            else Box(picture.episodeSky().padding(z.d(30)), contentAlignment = Alignment.CenterStart) {
                T(pick.episode.orEmpty(), 54f, 500, spacing = -.025f)
            }
        }
    }
}

/** Only this screen uses the time at the end of the title. The clock still says what time it is. */
@Composable
internal fun FinishByScreen(s: HomeState, f: FinishBy, now: Long, act: Actions) {
    val z = LocalDz.current
    val pick = f.selected
    val logo = previewLogo(s, f, now, act)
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
        Column(Modifier.align(Alignment.CenterStart).padding(bottom = z.d(if (pick == null) 44 else 88))) {
            if (pick != null && end != null) {
                MatchPreview(s, pick, end, logo, warm)
                Spacer(Modifier.height(z.d(16)))
            } else {
                T("Tonight", 25f, 500, color = warm)
                Spacer(Modifier.height(z.d(6)))
                val title = if (f.shortest == null) "No known running times" else "No match by ${timeAt(f.deadline)}"
                T(title, 73f, 600, spacing = -.03f)
                Spacer(Modifier.height(z.d(10)))
                val timing = if (f.shortest != null) "Earliest finish around ${timeAt(now + f.shortest)}"
                    else "Try again when an app shares a running time."
                T(timing, 27f, 400, .95f)
                Spacer(Modifier.height(z.d(32)))
            }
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
                    Row(Modifier.widthIn(max = z.d(540)).background(Color(0xDB111C31), pill)
                        .border(z.d(1), Color(0x4DFFFFFF), pill).padding(z.d(25), z.d(16)),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(14))) {
                        ButtonIcon(RemoteSymbol.PLAY_PAUSE, 25)
                        T(s.playbackLabel(pick.card), 24f, 500)
                    }
                }
                f.position(now)?.let { position ->
                    T("↑ ↓   $position", 24f, 500, modifier = Modifier
                        .semantics { contentDescription = "Match $position. Up for previous, down for next." }
                        .background(Color(0xDB111C31), pill).border(z.d(1), Color(0x4DFFFFFF), pill).padding(z.d(25), z.d(16)))
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter)) {
            val hint = when {
                pick != null && pick.fits(now, f.deadline) -> "${pick.spareMinutes(now, f.deadline)} min to spare"
                pick != null -> "This no longer fits"
                later != null -> "Choose a later time"
                else -> "Back to return"
            }
            T(hint, 23f, 500, modifier = Modifier.padding(horizontal = z.d(5), vertical = z.d(16)))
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
