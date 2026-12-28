package com.firesky.launcher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.util.Calendar
import kotlin.math.roundToInt

/** What a title's page can do, in the order its tiles sit. */
enum class DetailAct { PLAY, TRAILER, SAVE, SEEN, LIKED, DISLIKED }

/** The answer choices occupy the same bar. Keep the main buttons so Back can restore
 * Seen it, even if a trailer arrived while the question was open. */
class Detail(
    val card: Card, val info: Details.Info, private val buttons: List<DetailAct>,
    val index: Int = 0, val asking: Boolean = false,
) {
    val acts get() = if (asking) answers else buttons
    val selected get() = acts[index]

    fun at(i: Int) = Detail(card, info, buttons, i.coerceIn(0, acts.lastIndex), asking).alreadyUp(this)
    fun ask() = Detail(card, info, buttons, asking = true)
    fun back() = if (asking) Detail(card, info, buttons, buttons.indexOf(DetailAct.SEEN)) else null

    fun updated(info: Details.Info, youtube: Boolean): Detail {
        val items = acts(card, info, youtube)
        val position = if (asking) index else items.indexOf(selected).coerceAtLeast(0)
        return Detail(card, info, items, position, asking).alreadyUp(this)
    }

    // An answer needs its own short press on a visible button. The remote can deliver
    // a held OK without repeats, or both halves of a quick double tap in one frame.
    private var visibleAt = Long.MAX_VALUE
    private var pressed: Key? = null

    fun shown() { if (visibleAt == Long.MAX_VALUE) visibleAt = android.os.SystemClock.uptimeMillis() }

    /** The same question with its highlight moved isn't a new one, so a quick OK after Right still counts. */
    private fun alreadyUp(before: Detail) = apply { visibleAt = before.visibleAt }

    fun answer(e: KeyEvent): Boolean {
        val native = e.nativeKeyEvent
        val down = pressed
        pressed = null
        if (native.downTime <= visibleAt || native.repeatCount != 0 || native.isCanceled || native.isLongPress) return false
        if (e.type == KeyEventType.KeyDown) pressed = e.key
        return e.type == KeyEventType.KeyUp && down == e.key && native.eventTime - native.downTime in 0L until 520L
    }

    companion object {
        private val answers = listOf(DetailAct.LIKED, DetailAct.DISLIKED)

        fun acts(card: Card, info: Details.Info, youtube: Boolean): List<DetailAct> {
            val offered = card.hideId?.startsWith("title:") == true
            return listOfNotNull(
                DetailAct.PLAY,
                DetailAct.TRAILER.takeIf { info.trailer != null && youtube },
                DetailAct.SAVE.takeIf { offered },
                DetailAct.SEEN.takeIf { offered },
            )
        }
    }
}

/** Play always takes the selected title's best link. From the dock, resume the first unfinished one. */
fun playKey(s: HomeState, act: Actions, e: KeyEvent): Boolean {
    if (!isPlay(e)) return false
    // On the music's card, Play is the music's: it goes on to the app playing it.
    if (s.current == HomeState.MUSIC_CARD && s.music != null) { s.playDown = null; return false }
    if (s.allApps || s.launchPending) { s.playDown = null; return true }
    val row = s.rows.getOrNull(1).orEmpty()
    val selected = row.firstOrNull { it.key == s.current }
    val going = selected?.takeIf { it.kind == Kind.TITLE || it.continuing } ?: row.firstOrNull { it.continuing }
    if (e.type == KeyEventType.KeyDown) {
        if (e.nativeKeyEvent.repeatCount == 0) s.playDown = going
    } else if (e.type == KeyEventType.KeyUp) {
        val down = s.playDown
        s.playDown = null
        if (going == null) Sfx.edge()
        else if (down?.key == going.key && down.pkg == going.pkg && down.hideId == going.hideId) {
            Sfx.select()
            act.open(going)
        }
    }
    return true
}

/** The keys on a title's page: left and right along the tiles, OK to press one, Play to play, Back to close. */
fun detailKey(s: HomeState, act: Actions, d: Detail, e: KeyEvent): Boolean {
    val up = e.type == KeyEventType.KeyUp
    when {
        e.key == Key.DirectionLeft || e.key == Key.DirectionRight -> if (!up) {
            val to = d.at(d.index + if (e.key == Key.DirectionLeft) -1 else 1)
            if (to.index == d.index) Sfx.edge() else { s.detail = to; Sfx.move(to.index + 3) }
        }
        e.key == Key.Back -> if (up) { s.detail = d.back(); Sfx.back() }
        isOk(e) && d.asking && !d.answer(e) -> return true
        isOk(e) || isPlay(e) -> if (up && !s.launchPending) {
            Sfx.select()
            when (if (isPlay(e)) DetailAct.PLAY else d.selected) {
                // Keep this page and its selection until the provider accepts the launch.
                DetailAct.PLAY -> {
                    val chooser = s.finishBy
                    if (chooser != null) chooser.confirm(s, System.currentTimeMillis(), act::open)
                    else act.open(d.card)
                }
                // The page stays, so Back from the trailer comes back to it.
                DetailAct.TRAILER -> d.info.trailerLink?.let { act.trailer(d.card, it) }
                DetailAct.SAVE -> s.toggleSaved(d.card)
                DetailAct.SEEN -> s.detail = d.ask()
                DetailAct.LIKED, DetailAct.DISLIKED -> s.seenIt(d.card, d.selected == DetailAct.LIKED)
            }
        }
    }
    return true
}

/**
 * The page over the home screen. It fades in while the title's picture rises behind the mountains,
 * the way the day does. The picture starts as the card's own and sharpens once the full one is read.
 */
@Composable
fun DetailLayer(s: HomeState, act: Actions) {
    val d = s.detail
    // Details can arrive while the viewer is reading. A new Trailer mustn't move OK onto a different action.
    if (d != null) {
        if (d.asking) LaunchedEffect(d) {
            withFrameNanos { }
            d.shown()
        }
        val info = s.detailKey(d.card)?.let(s.details::get)
        if (info != null && info !== d.info) SideEffect {
            val page = s.detail
            if (page != null && page.card == d.card) {
                s.detail = page.updated(info, s.app(YOUTUBE) != null)
            }
        }
    }
    // The page that's closing keeps its words while it fades.
    var last by remember { mutableStateOf(d) }
    SideEffect { if (d != null) last = d }
    AnimatedVisibility(d != null, enter = fadeIn(tween(260)), exit = fadeOut(tween(200))) {
        val p = d ?: last ?: return@AnimatedVisibility
        val art by produceState(s.thumbs[p.card.key], p.card.key) { act.art(p.card)?.let { value = it } }
        // Lettering already read is there from the first frame, as it was in Finish by.
        val path = p.info.logo
        val logo by key(path) {
            val known = remember { path?.let(act::cachedLogo) ?: Logo.Text }
            produceState((known as? Logo.Ready)?.image) { if (path != null && known == Logo.Unloaded) value = act.logo(path) }
        }
        val rise = remember(p.card.key) { Animatable(0f) }
        LaunchedEffect(p.card.key) { rise.animateTo(1f, tween(RISE_MS, easing = FastOutSlowInEasing)) }
        DetailPage(p, art, s.playbackLabel(p.card), s.wx?.sun ?: Sky.DEFAULT_SUN, rise.value, lift = s.live?.lift ?: 0f, logo = logo,
            saved = p.card.hideId in s.saved,
            timing = s.newEpisode(p.card)?.first?.let { n -> s.episodeTiming(p.card, System.currentTimeMillis())?.let { "$n · $it if you start now" } })
    }
}

private const val RISE_MS = 750
/** The most room a title's lettering takes: as tall as the name in type, and about half the screen wide. */
private const val LOGO_W = 600f
private const val LOGO_H = 116f
private const val W = 1280f
private const val H = 720f
private val WARM = Color(0xFFFFC27A)

/** Keep the title's proportions, whether on a full page or beside a preview. */
@Composable
internal fun TitleLogo(logo: ImageBitmap, title: String, maxWidth: Float, maxHeight: Float) {
    val z = LocalDz.current
    val aspect = logo.width.toFloat() / logo.height.coerceAtLeast(1)
    val w = minOf(maxWidth, maxHeight * aspect)
    Image(logo, title, Modifier.size(z.d(w), z.d(w / aspect)), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
}

@Composable
internal fun Synopsis(text: String, height: Float = 1.38f) {
    val z = LocalDz.current
    BasicText(
        text,
        style = TextStyle(
            color = Color.White.copy(alpha = .9f), fontSize = z.sp(22f), fontFamily = Outfit,
            fontWeight = FontWeight.Normal, lineHeight = z.sp(22f * height),
        ),
        maxLines = 3, overflow = TextOverflow.Ellipsis,
    )
}

private fun minuteNow() = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) + it.get(Calendar.SECOND) / 60f }

/**
 * The same place as the home screen, with the title's picture for a sky. The land is the land its
 * card had, in the same colour, and it stands in front of the picture as it does in front of the
 * real sky; where the hour has water, the picture is mirrored in it. [rise] brings the picture up
 * from behind the ridges, 0 to 1. [story] is the place the title itself is set, when its keywords
 * say: it takes the place of the usual one, so a film at sea stands on water.
 */
@Composable
private fun TitleSky(art: ImageBitmap?, land: String?, hue: Color, sun: Sun, rise: Float, minute: Float?, lift: Float, story: String? = null) {
    // The place the settings choose, as the home screen shows it for this app, unless the story has
    // its own; null for mountains.
    val place = remember(land, sun, story) { if (story != null) Places.land(story, land) else Places.current(land, sun) }
    val space = place?.kind == Places.SPACE
    // The hour's own light, washed with the title's colour exactly as the backdrop washes it for the card.
    val v = remember(hue, sun, minute, space) {
        FloatArray(Sky.N).also {
            Sky.pack(minute ?: minuteNow(), sun, it)
            if (space) Sky.space(it)
            Sky.tint(it, floatArrayOf(hue.red * 255, hue.green * 255, hue.blue * 255))
        }
    }
    // The backdrop's camera sets the land a little up or down the screen; the page's land sits where the backdrop's does.
    val hz = H * v[Sky.HZ] + lift
    val ridges = remember(land, hz) {
        val shape = Sky.shape(land ?: "all")
        List(4) { i ->
            val base = hz - (3 - i) * 30
            Path().apply {
                moveTo(0f, H)
                for (j in 0 until POINTS) lineTo(j / (POINTS - 1f) * W, base - shape[i][j])
                lineTo(W, H); close()
            }
        }
    }
    fun col(o: Int, a: Float = 1f) = Color(v[o] / 255f, v[o + 1] / 255f, v[o + 2] / 255f, a)
    // Out in space, stars where the picture gives way to the sky at the top.
    val stars = remember(space) { if (!space) null else Rng(41).let { r -> List(140) { floatArrayOf((r.next() * W).toFloat(), (r.next() * 230).toFloat(), (.4 + r.next() * 1.1).toFloat(), (.3 + r.next() * .6).toFloat()) } } }
    val layers = remember(place, hz) {
        place?.let { pl ->
            List(4) { i ->
                val base = hz + pl.base[i]
                if (base > H + 100) null else Path().apply {
                    moveTo(0f, H)
                    for (j in 0 until Places.DETAIL) lineTo(j * W / (Places.DETAIL - 1), base - pl.height[i][j])
                    lineTo(W, H); close()
                }
            }
        }
    }
    val lit = Places.lit(minute ?: minuteNow(), sun)
    val windows = remember(place, hz, lit) { place?.let { windowsOf(it, hz, lit) } }
    val wl = if (place != null) place.water?.let { hz + it } else if (v[Sky.WATER] > .5f) hz else null
    Canvas(Modifier.fillMaxSize()) {
        fun DrawScope.scene(upto: Int) {
            val horizon = if (place != null) wl ?: hz else hz
            drawRect(Brush.verticalGradient(0f to col(0), .55f * horizon / H to col(3), horizon / H to col(6), startY = 0f, endY = H), size = Size(W, H))
            art?.let {
                drawImage(it, dstOffset = IntOffset(0, ((1 - rise) * 56).roundToInt()), dstSize = IntSize(W.toInt(), H.toInt()), alpha = rise)
                // The picture gives way to the hour's own sky at the top, where the readings sit.
                drawRect(Brush.verticalGradient(0f to col(0, .92f), 1f to col(0, 0f), startY = 0f, endY = 190f), size = Size(W, 190f))
            }
            stars?.forEach { st -> drawCircle(Color.White.copy(alpha = st[3] * (1f - st[1] / 230f)), st[2], Offset(st[0], st[1])) }
            for (i in 0 until upto) {
                if (place != null) {
                    layers?.get(i)?.let { drawPath(it, col(9 + i * 3)) }
                    windows?.get(i)?.let { drawPath(it, WINDOW) }
                    if (place.haze[i] > 0f) {
                        val y0 = hz + place.base[i] - place.haze[i]
                        drawRect(Brush.verticalGradient(0f to col(21, 0f), 1f to col(21, v[24]), startY = y0, endY = H), Offset(0f, y0), Size(W, H - y0))
                    }
                } else {
                    drawPath(ridges[i], col(9 + i * 3))
                    if (i < 3) {
                        val y0 = hz - (3 - i) * 30 - (200f - i * 38)
                        drawRect(Brush.verticalGradient(0f to col(21, 0f), 1f to col(21, v[24]), startY = y0, endY = H), Offset(0f, y0), Size(W, H - y0))
                    }
                }
            }
        }
        scale(size.width / W, size.height / H, pivot = Offset.Zero) {
            val front = place?.front ?: 4
            clipRect(0f, 0f, W, wl ?: H) { scene(4) }
            if (wl != null) clipRect(0f, wl, W, H) {
                scale(1f, -1f, pivot = Offset(W / 2, wl)) { scene(front) }
                drawRect(Color(0xFF040810).copy(alpha = .4f), Offset(0f, wl), Size(W, H - wl))
                // Rocks and the like stand in front of the water.
                for (i in front until 4) layers?.get(i)?.let { drawPath(it, col(9 + i * 3)) }
            }
            // The same shades the backdrop paints in behind the home screen's words.
            drawRect(Brush.radialGradient(.35f / .95f to Color.Transparent, 1f to Color.Black.copy(alpha = .45f), center = Offset(W / 2, H / 2), radius = H * .95f), size = Size(W, H))
            drawRect(Brush.verticalGradient(.42f to Color.Transparent, 1f to Color.Black.copy(alpha = .8f), startY = 0f, endY = H), size = Size(W, H))
            drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .68f), .7f to Color.Transparent, startX = 0f, endX = W), size = Size(W, H))
        }
    }
}

/** A lit window, as the backdrop lights them but quieter, since the page's words sit over them. */
private val WINDOW = Color(0x80FFD08A)

/**
 * The lit windows of a place's buildings, in the same grid as the backdrop's: the same share lit
 * for the hour, kept off the walls and below any spire or mast.
 */
private fun windowsOf(p: Places.Land, hz: Float, lit: Float): List<Path?> = List(4) { i ->
    if (p.windows[i] <= 0f || lit <= 0f) return@List null
    val big = p.windows[i] > 1.5f
    val cw = if (big) 8f else 5f; val ch = if (big) 11f else 7f
    val base = hz + p.base[i]
    Path().apply {
        var gx = 0
        while ((gx + 1) * cw < W) {
            val x0 = gx * cw; val mid = (x0 + cw * .5f).roundToInt().coerceIn(3, Places.DETAIL - 4)
            val id = p.seed[i][mid]
            if (id > 0f && p.seed[i][mid - 3] == id && p.seed[i][mid + 3] == id) {
                val top = base - p.wall[i][mid] + 6f
                var gy = 0
                while (true) {
                    val y1 = base - (gy + .3f) * ch; val y0 = base - (gy + .78f) * ch
                    if (y0 < top) break
                    val h = ((gx * 73856093) xor (gy * 19349663) xor (id * 1e6f).toInt() * 83492791).let { (it ushr 8) and 0xFFFF } / 65535f
                    if (y1 < base - 5f && h < lit) addRect(androidx.compose.ui.geometry.Rect(x0 + cw * .3f, y0, x0 + cw * .68f, y1))
                    gy++
                }
            }
            gx++
        }
    }
}

/**
 * A title's own page. It is the home screen leaning in rather than a screen of its own: the title
 * stays exactly where the home screen had it, its picture becomes the sky, its score hangs where
 * the clock was, as a moon as full as the score is high, and the dock becomes what you can do.
 *
 * [action] says where OK on the first button goes. [minute] fixes the hour's light,
 * for tests; left out, it's now.
 */
@Composable
fun DetailPage(
    d: Detail, art: ImageBitmap?, action: String, sun: Sun = Sky.DEFAULT_SUN, rise: Float = 1f, minute: Float? = null, lift: Float = 0f,
    logo: ImageBitmap? = null, saved: Boolean = false, timing: String? = null,
) {
    val z = LocalDz.current
    val i = d.info
    val c = d.card
    val land = when (c.kind) { Kind.PS5 -> "ps5"; Kind.SETTINGS -> "settings"; Kind.ALL -> "all"; else -> c.pkg }
    val story = remember(i.keywords) { Places.story(i.keywords) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        TitleSky(art, land, c.hue, sun, rise, minute, lift, story)

        Details.score(i)?.let { score ->
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = z.d(42), end = z.d(60)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(14)),
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    T("TMDB", 14f, 600, .7f, .16f)
                    T(Details.votes(i), 17f, 400, .7f)
                }
                Canvas(Modifier.size(z.d(40))) { moonDisc(center, size.minDimension / 2, (i.score / 10).toFloat().coerceIn(0f, 1f), true) }
                T(score, 54f, 200)
            }
        }

        // Where the home screen has it, to the pixel, so opening the page moves nothing you were reading.
        Column(Modifier.offset(z.d(72), z.d(176))) {
            val label = when {
                saved -> if (c.saved) c.label else "Saved"
                c.saved -> ""
                else -> c.label
            }
            Box(Modifier.height(z.d(20))) { if (label.isNotEmpty()) T(label.uppercase(), 14f, 600, .7f, .16f) }
            Box(Modifier.height(z.d(116)).widthIn(max = z.d(1130)), contentAlignment = Alignment.CenterStart) {
                // The title's own lettering once it's read, faded in over the name set in type.
                Crossfade(logo, animationSpec = tween(320), label = "logo") { l ->
                    if (l == null) T(i.title, 74f, 600, spacing = -.025f)
                    else TitleLogo(l, i.title, LOGO_W, LOGO_H)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(14))) {
                if (i.rated.isNotEmpty()) {
                    Box(Modifier.border(z.d(1.3f), Color.White.copy(alpha = .5f), RoundedCornerShape(z.d(5))).padding(horizontal = z.d(8), vertical = z.d(1))) {
                        T(i.rated, 19f, 500, .86f)
                    }
                }
                val facts = Details.facts(i).ifEmpty { if (c.continuing) "" else c.meta }
                if (facts.isNotEmpty()) T(facts, 26f, 400, .82f)
            }
            Column(Modifier.width(z.d(700)).graphicsLayer { alpha = rise; translationY = z.px(14f) * (1 - rise) }) {
                if (i.overview.isNotEmpty()) {
                    Spacer(Modifier.height(z.d(26)))
                    Synopsis(i.overview)
                }
                // Partway through a show, the card already knows where you are and when this episode ends.
                val going = c.meta.takeIf { c.continuing && it.isNotEmpty() }
                    ?.let { m -> listOf(m, c.sub.substringBefore(" · ")).filter { it.isNotEmpty() }.joinToString(" · ") }
                (going ?: timing ?: Details.tonight(i, System.currentTimeMillis()))?.let {
                    Spacer(Modifier.height(z.d(16)))
                    T(it, 20f, 500, color = WARM)
                }
                val people = listOfNotNull(i.cast.takeIf { it.isNotEmpty() }?.let { "With ${it.joinToString(", ")}" }, i.by.ifEmpty { null })
                if (people.isNotEmpty()) {
                    Spacer(Modifier.height(z.d(6)))
                    people.forEach { T(it, 19f, 400, .6f) }
                }
            }
        }

        // The dock, become what you can do with this title.
        val bar = RoundedCornerShape(z.d(28))
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = z.d(14), bottom = z.d(26))
                .background(Color.White.copy(alpha = .10f), bar).border(1.dp, Color.White.copy(alpha = .15f), bar)
                .padding(z.d(16)),
            horizontalArrangement = Arrangement.spacedBy(z.d(12)), verticalAlignment = Alignment.CenterVertically,
        ) {
            d.acts.forEachIndexed { n, act ->
                ActTile(
                    when (act) {
                        DetailAct.PLAY -> action
                        DetailAct.TRAILER -> "Trailer"
                        DetailAct.SAVE -> if (saved) "Unsave" else SAVE_LABEL
                        DetailAct.SEEN -> "Seen it"
                        DetailAct.LIKED -> "Liked it"
                        DetailAct.DISLIKED -> "Didn't like it"
                    },
                    n == d.index,
                    bookmark = saved.takeIf { act == DetailAct.SAVE },
                    widest = SAVE_LABEL.takeIf { act == DetailAct.SAVE },
                )
            }
        }
    }
}

private const val SAVE_LABEL = "Save for later"

@Composable
private fun ActTile(label: String, picked: Boolean, bookmark: Boolean?, widest: String? = null) {
    val z = LocalDz.current
    // The picked tile turns white and stays its size, so the bar's edges stay even around it.
    val ink = if (picked) Color(0xFF0B0E15) else Color.White
    Box(
        Modifier
            .background(if (picked) Color.White else Color.White.copy(alpha = .09f), RoundedCornerShape(z.d(14)))
            .height(z.d(56)).padding(horizontal = z.d(24)),
        contentAlignment = Alignment.Center,
    ) {
        // Saving swaps the label. The tile keeps the longer one's width, so the tiles beside it stay put.
        if (widest != null && widest != label) {
            ActLabel(widest, ink, bookmark, picked, Modifier.alpha(0f).clearAndSetSemantics { })
        }
        ActLabel(label, ink, bookmark, picked)
    }
}

@Composable
private fun ActLabel(label: String, ink: Color, bookmark: Boolean?, picked: Boolean, modifier: Modifier = Modifier) {
    val z = LocalDz.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(10))) {
        if (bookmark != null) Bookmark(if (bookmark && !picked) WARM else ink, bookmark)
        T(label, 21f, 600, color = ink)
    }
}

@Composable
internal fun Bookmark(ink: Color, filled: Boolean) {
    val z = LocalDz.current
    Canvas(Modifier.size(z.d(14), z.d(19))) {
        val flag = Path().apply {
            lineTo(size.width, 0f)
            lineTo(size.width, size.height)
            lineTo(size.width / 2, size.height * .76f)
            lineTo(0f, size.height)
            close()
        }
        drawPath(flag, ink, style = androidx.compose.ui.graphics.drawscope.Stroke(z.px(2),
            join = androidx.compose.ui.graphics.StrokeJoin.Round))
        if (filled) drawPath(flag, ink)
    }
}
