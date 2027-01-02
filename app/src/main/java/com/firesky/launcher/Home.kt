package com.firesky.launcher

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

interface Actions {
    fun open(c: Card)
    fun amazonHome()
    /** A setting changed on the TV; [key] says which. */
    fun changed(key: String) {}
    /** Opens or closes the phone page for the TMDB key. */
    fun phone(open: Boolean) {}
    /** Installs the downloaded release, or looks for one. */
    fun update() {}
    /** Plays a title's trailer, for [c]'s page. */
    fun trailer(c: Card, link: String) {}
    /** The full-size picture for a title's page. Null leaves the card's own smaller one. */
    suspend fun art(c: Card): ImageBitmap? = null
    /** Memory only. A rejected image is a known text choice, distinct from a cache miss. */
    fun cachedLogo(path: String): Logo = Logo.Unloaded
    /** A title's own lettering, from its TMDB [path]. Null keeps the name in type. */
    suspend fun logo(path: String, cachedOnly: Boolean = false): ImageBitmap? = null
}

/** Everything is laid out in the mock's 1280x720 design units and scaled to the screen. */
class Dz(private val u: Float, private val density: Density, val widthPx: Int) {
    fun d(v: Number): Dp = (v.toFloat() * u).dp
    fun sp(v: Number): TextUnit = with(density) { (v.toFloat() * u).dp.toSp() }
    fun px(v: Number): Float = with(density) { (v.toFloat() * u).dp.toPx() }
}

val LocalDz = staticCompositionLocalOf<Dz> { error("Dz not provided") }

@OptIn(ExperimentalTextApi::class)
val Outfit = FontFamily(
    listOf(200, 300, 400, 500, 600, 700, 800).map { w ->
        Font(R.font.outfit, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

@Composable
fun T(
    text: String, size: Float, weight: Int = 400, alpha: Float = 1f, spacing: Float = 0f,
    color: Color = Color.White, modifier: Modifier = Modifier, lines: Int = 1, centred: Boolean = false,
) {
    val z = LocalDz.current
    BasicText(
        text, modifier,
        style = TextStyle(
            color = color.copy(alpha = color.alpha * alpha),
            fontSize = z.sp(size), fontFamily = Outfit, fontWeight = FontWeight(weight),
            letterSpacing = spacing.em, textAlign = if (centred) TextAlign.Center else TextAlign.Unspecified,
        ),
        maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Home(s: HomeState, act: Actions) {
    val fm = LocalFocusManager.current
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { handleKey(s, act, it, fm) },
    ) {
        val density = LocalDensity.current
        val w = constraints.maxWidth
        val z = remember(w, density) { Dz(maxWidth.value / 1280f, density, w) }
        CompositionLocalProvider(LocalDz provides z) {
            Box(if (s.quickGuide) Modifier.clearAndSetSemantics {} else Modifier) { Screen(s, act) }
            if (s.quickGuide) QuickGuide(fromHome = !s.settings, glance = s.homeReady && Prefs.glance)
        }
    }
}

internal fun isOk(e: KeyEvent) = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
internal fun isPlay(e: KeyEvent) = e.key == Key.MediaPlayPause || e.key == Key.MediaPlay
private const val LEAVE_IDLE_WAIT_MS = 200
private val MEDIA = setOf(Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause, Key.MediaStop, Key.MediaNext, Key.MediaPrevious, Key.MediaFastForward, Key.MediaRewind)
private fun isMedia(e: KeyEvent) = e.key in MEDIA

private fun handleKey(s: HomeState, act: Actions, e: KeyEvent, fm: FocusManager): Boolean {
    s.lastInput = SystemClock.uptimeMillis()
    // A quick Right, OK can arrive together when Home replays the remote. Don't open the old card.
    s.reveal?.let {
        // Go by when the press was made. Laying out the opened row can hold up the main thread for
        // half a second just after FireSky starts, so even the release of the Right that opened
        // it can be handled late. Counted as late, it would cancel the move to the pick.
        if (it.fresh(e.nativeKeyEvent.eventTime)) {
            it.presses.add(android.view.KeyEvent(e.nativeKeyEvent))
            return true
        }
        // The next pick never came in time. Don't hold the remote hostage: this press counts as usual.
        HomeKey.note("the next pick took too long to appear; ${it.presses.size} key events dropped")
        s.reveal = null
    }
    if (e.type == KeyEventType.KeyDown) s.live?.poke()
    val up = e.type == KeyEventType.KeyUp
    if (s.canUndo && e.key == Key.Back) {
        if (up) { s.undoTonight(); Sfx.back() }
        return true
    }
    if (!up) s.endUndo()
    if (s.idle) {
        // With music playing, OK opens its app, as the button says, and the remote's play keys go on to the music.
        if (s.music != null) {
            if (isMedia(e)) return false
            if (isOk(e)) {
                if (up) {
                    s.idle = false
                    s.music?.let { s.app(it.pkg) }?.let { Sfx.select(); act.open(s.appCard(it)) }
                }
                return true
            }
        }
        if (up) s.idle = false
        return true
    }
    if (!up) s.glance()
    if (s.brief != null) {
        val choice = s.briefPress.key(e.nativeKeyEvent, s.nextAction())
        if (up) {
            s.briefPress.clear()
            s.brief = null
            if (choice != null && !s.launchPending && !HomeKey.covering) act.open(choice)
        }
        return true
    }
    // The app you picked is still opening, so another OK would open it twice.
    if (isOk(e) && s.launchPending) return true
    // Once the viewer is navigating again a late report mustn't pull them back.
    if (!up && !isMedia(e)) s.stopFollowing()
    if (s.quickGuide) {
        if (up) when {
            isOk(e) -> { s.dismissGuide(); Sfx.select() }
            e.key == Key.Back -> { s.quickGuide = false; Sfx.back() }
        }
        return true
    }
    // The QR pages close with Back (or OK); under them, FireSky's settings have keys of their own.
    if (s.phoneUrl != null || s.guide) {
        if (up && (e.key == Key.Back || e.key == Key.Menu || isOk(e))) { if (s.phoneUrl != null) act.phone(false); s.guide = false; Sfx.back() }
        return true
    }
    if (s.settings || s.managingPhones) return settingsKey(s, act, e)
    s.detail?.let { return detailKey(s, act, it, e) }
    s.finishBy?.let { f ->
        val now = System.currentTimeMillis()
        when {
            e.key == Key.Back || e.key == Key.Menu -> if (up) { s.finishBy = null; Sfx.back() }
            e.key == Key.DirectionLeft || e.key == Key.DirectionRight -> if (!up) {
                val i = f.index + if (e.key == Key.DirectionLeft) -1 else 1
                if (i in f.times.indices) { f.choose(i, now); Sfx.move(i + 3) } else Sfx.edge()
            }
            e.key == Key.DirectionUp || e.key == Key.DirectionDown -> if (!up) {
                if (f.cycle(now, previous = e.key == Key.DirectionUp)) Sfx.move(4) else Sfx.edge()
            }
            isOk(e) || (isPlay(e) && f.selected != null) -> if (!up) {
                if (e.nativeKeyEvent.repeatCount == 0) f.armed = e.key
            } else if (f.armed == e.key && !s.launchPending) {
                f.armed = null
                Sfx.select()
                f.confirm(s, now, if (isOk(e)) s::showInfo else act::open)
            }
            isMedia(e) -> return false
        }
        return true
    }
    s.menu?.let { return menuKey(s, act, it, e) }
    s.moving?.let { return moveKey(s, it, e) }
    if (s.panel) {
        if (up && (e.key == Key.Back || e.key == Key.Menu || isOk(e))) { s.panel = false; Sfx.back() }
        return true
    }
    // Menu is the options button, as on Amazon's home: the same choices as holding OK on a tile.
    // (Fire TV's own quick settings only open for Amazon's apps.) The weather is the chip in the corner.
    if (e.key == Key.Menu) {
        if (up) {
            val c = if (s.allApps) s.current?.removePrefix("all-")?.let(s::app)?.let(s::allCard) else s.rows.flatten().firstOrNull { it.key == s.current }
            c?.let { s.openMenu(it); Sfx.select() }
        }
        return true
    }
    if (s.allApps && e.key == Key.Back) {
        if (up) { s.allApps = false; Sfx.back() }
        return true
    }
    if (s.browsing && e.key == Key.Back && !s.allApps) {
        if (up) {
            // Keep the dock and weather selected. In the row, step back to the featured pick.
            s.fold()
            Sfx.back()
        }
        return true
    }
    if (playKey(s, act, e)) return true
    // Only a fresh press at the advertised edge counts. Holding Left to scroll home stops at the tile.
    if (e.key == Key.DirectionLeft || e.key == Key.Back) {
        val first = s.rows.getOrNull(1)?.firstOrNull() ?: s.rows.firstOrNull()?.firstOrNull()
        if (s.inviteAt(s.current, first?.key)) {
            if (!up && e.nativeKeyEvent.repeatCount == 0) {
                if (e.key == Key.Back) { s.dismissGuide(); Sfx.back() }
                else { s.quickGuide = true; Sfx.select() }
            }
            return true
        }
    }
    // Arrows move focus here so each step can play its note, and a dead end can say so.
    val dir = when (e.key) {
        Key.DirectionLeft -> FocusDirection.Left
        Key.DirectionRight -> FocusDirection.Right
        Key.DirectionUp -> FocusDirection.Up
        Key.DirectionDown -> FocusDirection.Down
        else -> return false
    }
    // The dock and the row stop at their ends. Past the last tile, focus would jump to whatever lies
    // that way, such as a card waiting off screen above the dock.
    var neighbour: String? = null
    if ((dir == FocusDirection.Left || dir == FocusDirection.Right) && !s.allApps) {
        val dock = s.rows.firstOrNull()
        val dockIndex = dock?.indexOfFirst { it.key == s.current } ?: -1
        val row = if (dockIndex >= 0) dock else s.rows.getOrNull(1)
        val i = if (dockIndex >= 0) dockIndex else row?.indexOfFirst { it.key == s.current } ?: -1
        // The corner is a row of its own: the phone, then the weather. Left and Right stop at its ends too.
        val corner = s.corner()
        val c = corner.indexOfFirst { it.key == s.current }
        if (c >= 0) {
            neighbour = corner.getOrNull(c + if (dir == FocusDirection.Left) -1 else 1)?.key
            if (neighbour == null) { if (e.type == KeyEventType.KeyDown) Sfx.edge(); return true }
        }
        // The dock is in visual order. A held arrow doesn't need a spatial search of the
        // entire focus tree on every repeat. Keep Compose's search as a fallback.
        if (dockIndex >= 0) neighbour = dock?.getOrNull(i + if (dir == FocusDirection.Left) -1 else 1)?.key
        if (row != null && i >= 0 && i == (if (dir == FocusDirection.Right) row.lastIndex else 0)) {
            if (e.type == KeyEventType.KeyDown) {
                // Right goes straight to the next pick. The hint itself is never a focus stop.
                val next = s.nextPick
                if (dir == FocusDirection.Right && row === s.rows.getOrNull(1) && next != null) {
                    s.more(next)
                    Sfx.move(i + 5)
                } else Sfx.edge()
            }
            return true
        }
    }
    if (e.type == KeyEventType.KeyDown) {
        Sfx.armed = true
        val target = if (dir == FocusDirection.Up || dir == FocusDirection.Down) s.backTo(dir == FocusDirection.Up) else neighbour
        val moved = target?.let(s.focusNow) == true || fm.moveFocus(dir)
        Sfx.armed = false
        if (moved) s.moved = true else Sfx.edge()
    }
    return true
}

private fun menuKey(s: HomeState, act: Actions, m: TileMenu, e: KeyEvent): Boolean {
    val up = e.type == KeyEventType.KeyUp
    when {
        e.key == Key.DirectionUp || e.key == Key.DirectionDown -> if (e.type == KeyEventType.KeyDown) {
            val d = if (e.key == Key.DirectionUp) -1 else 1
            s.menuIndex = (s.menuIndex + d + m.items.size) % m.items.size
            Sfx.move(s.menuIndex + 3)
        }
        e.key == Key.Back || e.key == Key.Menu -> if (up) { s.menu = null; Sfx.back() }
        isOk(e) -> if (up) {
            // The first release belongs to the long press that opened this menu.
            if (s.menuArmed) pick(s, act, m) else s.menuArmed = true
        } else if (e.nativeKeyEvent.repeatCount == 0) s.menuArmed = true
    }
    return true
}

private fun pick(s: HomeState, act: Actions, m: TileMenu) {
    val c = m.card
    s.menu = null
    Sfx.select()
    when (m.items[s.menuIndex]) {
        MenuAct.MOVE -> s.moving = c.dockId
        MenuAct.NOT_TONIGHT -> s.notTonight(c)
        MenuAct.FINISH_BY -> {
            s.moved = true
            s.finishBy = FinishBy(s.choices(), System.currentTimeMillis())
        }
        MenuAct.HIDE, MenuAct.HIDE_CARD, MenuAct.NOT_INTERESTED -> s.hide(c, s.after(c))
        MenuAct.RESET -> s.resetDock()
        MenuAct.AMAZON -> act.amazonHome()
        MenuAct.FIRESKY -> { s.settingsIndex = 0; s.settings = true }
        MenuAct.ADD_DOCK -> c.pkg?.let(s::addToDock)
        MenuAct.UNDOCK -> { s.hide(c, null); s.toast = "${c.title} is out of the dock" }
        MenuAct.HIDE_APP -> c.pkg?.let(s::hideApp)
    }
}

private fun moveKey(s: HomeState, id: String, e: KeyEvent): Boolean {
    when {
        e.key == Key.DirectionLeft || e.key == Key.DirectionRight -> if (e.type == KeyEventType.KeyDown) {
            if (s.shift(id, if (e.key == Key.DirectionLeft) -1 else 1)) Sfx.move(4) else Sfx.edge()
        }
        isOk(e) || e.key == Key.Back -> if (e.type == KeyEventType.KeyUp) { s.moving = null; Sfx.select() }
    }
    return true
}

private fun Color.rgb() = floatArrayOf(red * 255, green * 255, blue * 255)

/** How far along a block is in the wake-up rise, starting [delay] into it. */
private fun riseAt(t: Float, delay: Float): Float {
    val p = ((t * WAKE_MS - delay) / 800f).coerceIn(0f, 1f)
    return 1 - (1 - p) * (1 - p) * (1 - p)
}

private const val WAKE_MS = 1340f
private const val TICK_MS = 15_000L

// The Tonight row, in design units: where it starts, each card and the gap between them.
/** One sweep of light across the placeholders: from just before the first to just past the last. */
@Composable
private fun rememberSweep(): State<Float> =
    rememberInfiniteTransition(label = "sweep").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "sweepT")

/**
 * A tile still on its way: a soft shape with light passing over it. [x] is how far along its row it
 * sits, so the light moves along the whole row as one.
 */
@Composable
private fun Skeleton(w: Float, h: Float, round: Float, x: Float, sweep: State<Float>) {
    val z = LocalDz.current
    val shape = RoundedCornerShape(z.d(round))
    Box(
        Modifier
            .size(z.d(w), z.d(h))
            .clip(shape)
            .background(Color.White.copy(alpha = .07f))
            .drawBehind {
                val unit = size.width / w
                val band = 260f * unit
                // Across a row about as wide as the screen, with room for the band to come in and go out.
                val at = (-band + sweep.value * (SWEEP_SPAN * unit + 2 * band)) - x * unit
                drawRect(Brush.linearGradient(
                    0f to Color.Transparent, .5f to Color.White.copy(alpha = .09f), 1f to Color.Transparent,
                    start = Offset(at - band, 0f), end = Offset(at + band, size.height * .6f),
                ))
            },
    )
}

private const val SWEEP_SPAN = 1400f

private const val ROW_X = 72f
private const val CARD_W = 224f
private const val CARD_GAP = 18f
private const val SHELF_PITCH = CARD_W + CARD_GAP
private const val MORE_WIDTH = 128f
/** What a screen reader says on the featured pick while more suggestions are folded away. */
internal const val MORE_HINT = "More suggestions: press Right"
/** How the Tonight row changes: what goes leaves first, the rest close up, then the new come in. */
private const val LEAVE_MS = 260
private const val MOVE_AFTER_MS = 90L
private const val MOVE_MS = 520
private const val ENTER_AFTER_MS = 150L
private const val ENTER_MS = 480
private const val ENTER_STEP_MS = 60L

private class Going(val card: Card, val slot: Int, val thumb: ImageBitmap?)

/** What the row showed last, and what has just left it. Kept outside of state: it only follows the row. */
private class ShelfMemory {
    var browseCount = 0
    var last: List<String>? = null
    var cards: List<Card> = emptyList()
    val going = LinkedHashMap<String, Going>()
    /** Each card's picture as last shown: a card on its way out keeps it, though the app lets it go at once. */
    val thumbs = HashMap<String, ImageBitmap>()
}

/**
 * The Tonight row, moving when it changes rather than jumping. A card that goes fades and sinks
 * away, the ones that stay glide to their new places, and new ones rise in a moment after, one after
 * another. What's there when the home screen appears is simply there, and while the screen is still
 * filling in, cards fade in where their placeholders were.
 */
@Composable
private fun Shelf(
    cards: List<Card>, extra: Int, loading: Boolean, browseCount: Int, more: Boolean, thumbOf: (String) -> ImageBitmap?, modifier: Modifier,
    card: @Composable (Card, Int, Modifier) -> Unit,
    ghost: @Composable (Card, ImageBitmap?) -> Unit,
    placeholder: @Composable (Int) -> Unit,
) {
    val z = LocalDz.current
    val mem = remember { ShelfMemory() }
    // Read here so the row is drawn again once the ones leaving have gone.
    var gone by remember { mutableIntStateOf(0) }
    if (gone < 0) return
    val keys = cards.map { it.key }
    // A deliberate press should reveal the next card immediately, without the stagger for new art.
    val before = mem.last.takeIf { browseCount == mem.browseCount }
    mem.browseCount = browseCount
    // New to the row since it was last drawn, in order: these come in, one after another.
    val arriving = if (before == null || loading) emptyList() else keys.filter { it !in before }
    if (before != keys) {
        val now = keys.toHashSet()
        if (before != null) mem.cards.forEachIndexed { i, c ->
            if (c.key !in now && c.key !in mem.going) mem.going[c.key] = Going(c, i, mem.thumbs[c.key] ?: thumbOf(c.key))
        }
        mem.going.keys.removeAll(now)
        mem.last = keys
    }
    mem.cards = cards
    mem.thumbs.keys.retainAll(keys.toHashSet())
    for (k in keys) thumbOf(k)?.let { mem.thumbs[k] = it }
    val leaving = mem.going.values.toList()
    LaunchedEffect(leaving.map { it.card.key }) {
        if (leaving.isEmpty()) return@LaunchedEffect
        delay(LEAVE_MS.toLong())
        leaving.forEach { mem.going.remove(it.card.key) }
        gone++
    }
    val slots = (cards.size + extra).coerceAtLeast(1)
    val width = SHELF_PITCH * slots - CARD_GAP + if (more) MORE_WIDTH else 0f
    Box(modifier.width(z.d(width)).height(z.d(126))) {
        for (g in leaving) key("going:" + g.card.key) {
            val k = remember { Animatable(0f) }
            LaunchedEffect(Unit) { k.animateTo(1f, tween(LEAVE_MS, easing = FastOutSlowInEasing)) }
            Box(
                Modifier
                    .offset { IntOffset(z.px(g.slot * SHELF_PITCH).roundToInt(), 0) }
                    .size(z.d(CARD_W), z.d(126))
                    .graphicsLayer {
                        alpha = 1f - k.value
                        translationY = z.px(16f) * k.value
                        val sc = 1f - .06f * k.value
                        scaleX = sc; scaleY = sc
                    },
            ) { ghost(g.card, g.thumb) }
        }
        cards.forEachIndexed { i, c ->
            val order = arriving.indexOf(c.key)
            key(c.key) {
                val x = remember { Animatable(i * SHELF_PITCH) }
                val enter = remember { Animatable(if (order < 0) 1f else 0f) }
                LaunchedEffect(i) {
                    if (x.value == i * SHELF_PITCH) return@LaunchedEffect
                    delay(MOVE_AFTER_MS)
                    x.animateTo(i * SHELF_PITCH, tween(MOVE_MS, easing = FastOutSlowInEasing))
                }
                LaunchedEffect(Unit) {
                    if (enter.value >= 1f) return@LaunchedEffect
                    delay(ENTER_AFTER_MS + ENTER_STEP_MS * order)
                    enter.animateTo(1f, tween(ENTER_MS, easing = FastOutSlowInEasing))
                }
                card(c, i, Modifier
                    .offset { IntOffset(z.px(x.value).roundToInt(), 0) }
                    .graphicsLayer {
                        val e = enter.value
                        alpha = e
                        translationY = z.px(22f) * (1f - e)
                        val sc = .94f + .06f * e
                        scaleX = sc; scaleY = sc
                    })
            }
        }
        if (more) MoreHint(Modifier.align(Alignment.CenterStart).offset(z.d(cards.size * SHELF_PITCH + 12), z.d(0)))
        for (i in cards.size until cards.size + extra) Box(Modifier.offset { IntOffset(z.px(i * SHELF_PITCH).roundToInt(), 0) }) { placeholder(i) }
    }
}

/** A quiet continuation of the row, deliberately smaller than a tile. */
@Composable
private fun MoreHint(modifier: Modifier) {
    val z = LocalDz.current
    Row(
        modifier.background(Color.Black.copy(alpha = .38f), CircleShape)
            .border(z.d(1), Color.White.copy(alpha = .22f), CircleShape)
            .padding(horizontal = z.d(18), vertical = z.d(10)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(z.d(10)),
    ) {
        T("More", 19f, 500)
        Canvas(Modifier.size(z.d(8), z.d(14))) {
            val mid = Offset(size.width, size.height / 2)
            drawLine(Color.White, Offset.Zero, mid, z.px(2), StrokeCap.Round)
            drawLine(Color.White, mid, Offset(0f, size.height), z.px(2), StrokeCap.Round)
        }
    }
}

/** How far along the row a card can start and still fit, with a sliver of screen to spare. */
private const val ROW_FIT = 1280f - 16f - ROW_X - CARD_W

@Composable
private fun Screen(s: HomeState, act: Actions) {
    val z = LocalDz.current
    // Time is looked at four times a minute, in step with the clock, and again the moment you come
    // back. The clock on screen changes on the minute; "5 min ago" and "ends 9:47 PM" keep up too.
    val tick = produceState(System.currentTimeMillis() / TICK_MS, s.backTick) {
        while (true) {
            value = System.currentTimeMillis() / TICK_MS
            delay(TICK_MS - System.currentTimeMillis() % TICK_MS + 20)
        }
    }
    val minute by remember { derivedStateOf { tick.value * TICK_MS / 60_000 } }
    val now = remember(minute, s.backTick, s.settingsTick) { Calendar.getInstance() }
    val chooser = s.finishBy
    // Keep Home's real focus and scroll position, but leave only the chooser visible and readable.
    val behind = if (chooser == null) Modifier else Modifier.clearAndSetSemantics {}.graphicsLayer { alpha = 0f }
    // Idle: after three minutes untouched, only the wallpaper and the time remain.
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            if (s.idleDue()) s.goIdle()
        }
    }
    // Music on the idle screen is being listened to, so the TV stays awake: no screensaver, no sleep.
    val view = LocalView.current
    val listening = s.idle && s.music != null
    DisposableEffect(listening) {
        view.keepScreenOn = listening
        onDispose { view.keepScreenOn = false }
    }

    // The two rows are worked out again only when something they show has changed, or time has
    // moved on, and drawn again only if that made a difference: not on every press of the remote.
    val full by remember { derivedStateOf { tick.value; s.backTick; s.tonight() } }
    val tonight by remember { derivedStateOf { if (s.browsing) full.take(s.browseCount) else full.atHome() } }
    val more = full.size > tonight.size
    val dock by remember { derivedStateOf { tick.value; s.backTick; s.dock() } }
    val motion = remember(s.settingsTick) { Prefs.motion }
    val appColours = remember(s.settingsTick) { Prefs.appColours }
    val wx = s.wxCard()
    val phone = s.phoneCard()
    // Which tile is selected is read only by the few things that follow it, so moving along a row
    // redraws the two tiles involved and the hero, not the whole screen.
    val focused = remember { mutableStateOf<String?>(null) }
    fun select(k: String?) { focused.value = k; s.current = k }
    SideEffect {
        s.rows = listOf(dock, tonight)
        s.nextPick = full.getOrNull(tonight.size)?.key
    }
    val hero = remember {
        derivedStateOf {
            val f = focused.value
            (s.corner() + tonight + dock).firstOrNull { it.key == f } ?: tonight.firstOrNull() ?: dock.firstOrNull()
        }
    }
    val inShelf = remember { derivedStateOf { val f = focused.value; f == HomeState.WX || f == HomeState.PHONE || tonight.any { it.key == f } } }
    val at = remember { derivedStateOf { val f = focused.value; tonight.indexOfFirst { it.key == f } } }

    // Back from the idle screen, the sky's next picture keeps the chip busy for a moment, so the cards wait
    // for it and come in smoothly from the start rather than partway.
    val was = remember { object { var idle = false } }
    val wait = if (was.idle && !s.idle && !s.allApps) LEAVE_IDLE_WAIT_MS else 0
    was.idle = s.idle
    val ui by animateFloatAsState(if (s.idle || s.allApps) 0f else 1f, tween(if (s.allApps) 200 else 800, delayMillis = wait), label = "ui")
    val drop by animateFloatAsState(if (s.idle && motion) 1f else 0f, tween(600, easing = FastOutSlowInEasing), label = "drop")
    val dockA = remember { Animatable(1f) }

    // The painted fallback follows the same settled selection as the live sky.
    val paintColour = remember { mutableStateOf<Color?>(null) }
    // More cards than fit on screen, so the row slides along to keep the selected one in view.
    val slide = remember { Animatable(0f) }
    Follow(s, hero, inShelf, at, tonight.size, more, motion, appColours, paintColour, slide, dockA)

    val reqs = remember { HashMap<String, FocusRequester>() }
    fun req(k: String) = reqs.getOrPut(k) { FocusRequester() }
    fun focusOn(k: String?) { k?.let { runCatching { reqs[it]?.requestFocus() } } }
    s.focusNow = { k -> reqs[k]?.let { runCatching { it.requestFocus() }.getOrDefault(false) } ?: false }

    // Pressing Home on the home screen, or waking, goes to the best guess: the first card.
    val firstKey = (tonight.firstOrNull() ?: dock.firstOrNull())?.key
    LaunchedEffect(s.homeTick) {
        if (firstKey == null) return@LaunchedEffect
        // The hero changes at once, so a wake-up doesn't rise with the last thing you selected.
        select(firstKey)
        withFrameNanos { }
        focusOn(firstKey)
    }
    // Otherwise focus stays where you left it, unless that tile has gone. Closing All apps goes
    // back to the tile that opened it: whatever caught focus as it closed doesn't count.
    val keys = (listOfNotNull(phone, wx) + tonight + dock).map { it.key }
    // Back restores the opener. Home and wake discard it along with the old scroll position.
    var beforeAll by remember(s.homeTick) { mutableStateOf<String?>(null) }
    LaunchedEffect(s.allApps) { if (s.allApps) beforeAll = focused.value }
    LaunchedEffect(keys, s.allApps, s.resume?.pkg) {
        if (s.allApps || firstKey == null) return@LaunchedEffect
        withFrameNanos { }
        val back = beforeAll?.takeIf { it in keys }
        beforeAll = null
        val keep = focused.value?.takeIf { s.moved && it in keys }
        focusOn(back ?: s.returningKey(tonight, firstKey) ?: keep ?: firstKey)
    }
    LaunchedEffect(s.focusTick) {
        withFrameNanos { }
        focusOn(s.focusKey)
    }

    // Opening the row also changes [keys] above, whose effect runs in this same frame. That one
    // keeps whatever is selected, so it doesn't matter which goes first: this one moves on to the pick.
    val reveal = s.reveal
    LaunchedEffect(reveal) {
        if (reveal == null) return@LaunchedEffect
        try {
            withFrameNanos { }
            if (s.reveal !== reveal) return@LaunchedEffect
            focusOn(reveal.key)
            s.reveal = null
            // The row can change while it's opening. Only replay on the pick the viewer asked for,
            // and only presses that are still recent.
            val why = when {
                s.focusAt != reveal.key -> "the row changed while it opened"
                !reveal.fresh() -> "the next pick took too long to appear"
                else -> null
            }
            if (why == null) reveal.presses.forEach { view.dispatchKeyEvent(it) }
            else if (reveal.presses.isNotEmpty()) HomeKey.note("${reveal.presses.size} key events not played: $why")
        } finally {
            // However this ends, the remote is never left waiting on it.
            if (s.reveal === reveal) s.reveal = null
        }
    }

    // Rain that's on its way shows as cloud first, drifting in from the side the weather is coming from.
    LaunchedEffect(s.wx, s.live) { s.wx?.let { s.live?.weather(if (it.kind == Sky.CLEAR && it.rainSoon) Sky.CLOUDY else it.kind, it.sun, it.cloud, it.windFrom, it.storm, it.windKmh) } }
    LaunchedEffect(s.idle, s.live) { s.live?.idle(s.idle) }
    LaunchedEffect(s.live) { s.live?.music(s.music) }
    LaunchedEffect(s.plain, s.settings, s.live) { s.live?.calm(s.plain && !s.settings) }
    val choiceNow = if (chooser == null) 0L else remember(chooser, tick.value) { System.currentTimeMillis() }
    val end = chooser?.selected?.let { (choiceNow + it.ms) / 60_000 * 60_000 }
    // Moving through times costs no new scene until the remote settles.
    val preview by produceState<Long?>(null, end) {
        if (end != null) delay(180)
        value = end
    }
    val skyTime = preview.takeIf { end != null }
    LaunchedEffect(s.live, skyTime) { s.live?.preview(skyTime) }

    val rise = remember { Animatable(1f) }
    var riseFor by remember { mutableIntStateOf(s.wakeTick) }
    LaunchedEffect(s.wakeTick) {
        if (s.wakeTick == riseFor) return@LaunchedEffect
        rise.snapTo(0f)
        riseFor = s.wakeTick
        // Once black is on screen here, the black cover put up for the wake can go, so the rise is seen.
        launch { withFrameNanos { }; withFrameNanos { }; s.risen() }
        rise.animateTo(1f, tween(WAKE_MS.toInt(), easing = LinearEasing))
    }
    // A wake shows black until the rise begins, never a frame of the screen as it was.
    fun riseNow() = if (s.wakeTick != riseFor) 0f else rise.value
    // The day's brief holds the title, cards and dock back until a key hands over to them.
    val briefA by animateFloatAsState(if (s.brief != null) 1f else 0f, tween(if (s.brief != null) 0 else 700), label = "brief")
    var lastBrief by remember { mutableStateOf(s.brief) }
    SideEffect { s.brief?.let { lastBrief = it } }
    fun Modifier.rising(delay: Float, always: Boolean = false) = graphicsLayer {
        val p = riseAt(riseNow(), delay)
        alpha = if (always) p else p * (1 - briefA)
        translationY = if (motion) z.px(20f) * (1 - p) else 0f
    }
    // Whether the rise is under way, not how far along: the frames in between only need drawing.
    val rising by remember { derivedStateOf { riseNow() < 1f } }

    val tile = remember(s, act, motion) {
        // The music's card shows the music on its own; its app is a press away from there.
        val open: (Card) -> Unit = { c ->
            when {
                c.key == HomeState.MUSIC_CARD && s.music != null -> s.listen()
                c.hasTitle -> s.showInfo(c)
                else -> act.open(c)
            }
        }
        TileSet(motion, { select(it.key); s.focusAt = it.key }, open, s::openMenu, s.rects)
    }
    val allTile = remember(s, act, motion) { TileSet(motion, { s.current = it.key }, act::open, s::openMenu, s.rects) }

    Box(Modifier.fillMaxSize()) {
        if (s.liveOk) {
            AndroidView(
                factory = { ctx -> LiveView(ctx, { s.live = null; s.liveOk = false }, { s.drawn() }).also { s.live = it } },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val light = remember(now, skyTime) { skyTime?.let { Calendar.getInstance().apply { timeInMillis = it } } ?: now }
            val hour = light.get(Calendar.HOUR_OF_DAY)
            Wallpaper(
                Landscape.keyFor(hour, light.get(Calendar.MINUTE)), paintColour,
                if (hour >= 23 || hour < 5) .8f else 1f, motion, s.idle,
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .48f to Color.Transparent, 1f to Color.Black.copy(alpha = .78f))))
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .5f), .6f to Color.Transparent)))
        }

        // Leave the weather button in the focus tree so a press can return to it from idle.
        val clockOnly = s.idle && !listening
        val statusAlpha by animateFloatAsState(if (clockOnly) 0f else 1f, tween(if (clockOnly) 350 else 250), label = "status")
        val statusWidth = remember { mutableIntStateOf(0) }
        Status(
            s, wx, phone, now, motion, ::req, { select(it.key); s.focusAt = it.key },
            behind.align(Alignment.TopEnd).padding(top = z.d(42), end = z.d(60))
                .onSizeChanged { statusWidth.intValue = it.width }
                .rising(200f, always = true).graphicsLayer { alpha = statusAlpha },
        )
        AnimatedVisibility(
            clockOnly, Modifier.align(Alignment.TopCenter).padding(top = z.d(78)),
            enter = fadeIn(tween(650, delayMillis = 300)), exit = fadeOut(tween(180)),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Clock(now, large = true)
                val day = remember(now) { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now.time) }
                T(day, 22f, 400, .94f, .025f)
            }
        }
        NowPlaying(s)

        if (s.offerGuide) GuideInvitation(s, focused, firstKey, statusWidth, Modifier.rising(200f))

        if (chooser == null) Box(Modifier.offset(z.d(72), z.d(176)).graphicsLayer { alpha = ui }.rising(300f)) { Hero(hero, s, now.timeInMillis, motion) }
        if (briefA > 0f) (s.brief ?: lastBrief)?.let { b ->
            val action = s.nextAction(tonight.firstOrNull())
            Box(Modifier.offset(z.d(72), z.d(176)).rising(300f, always = true).graphicsLayer { alpha = briefA }) {
                BriefView(b, action.label, opens = action.card != null)
            }
            if (s.brief != null && !rising) LaunchedEffect(b.at, action.identity, s.backTick, s.wakeTick) {
                // A press before the first visible frame, even if replayed later, is never a launch.
                withFrameNanos { }
                while (HomeKey.covering) withFrameNanos { }
                withFrameNanos { }
                if (s.brief?.at == b.at) {
                    s.briefPress.shown(action, SystemClock.uptimeMillis())
                    s.briefVisible?.invoke(b)
                }
            }
        }

        // Light sweeping across the placeholders, in step along each row, only while there are any.
        val sweep = if (s.loading) rememberSweep() else null
        // Cards whose pictures come in after the first load are what the placeholders were waiting for.
        LaunchedEffect(tonight.size) { if (s.loading && s.loadDone) s.loaded() }
        if (tonight.isNotEmpty() || s.loading) {
            val extra = if (sweep != null && !more) (s.expectCards - tonight.size).coerceAtLeast(0) else 0
            Shelf(
                tonight, extra, s.loading, s.browseCount, more, { s.thumbs[it] },
                behind
                    .offset(z.d(ROW_X), z.d(424))
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .offset { IntOffset(-slide.value.roundToInt(), 0) }
                    // Faded draw by draw, not as one picture: in a picture of its own, the TV drops the
                    // selected card's rounded corners while it fades.
                    .graphicsLayer { alpha = ui; compositingStrategy = CompositingStrategy.ModulateAlpha }
                    .rising(420f),
                card = { c, i, place ->
                    // More is drawn, never selected, so the featured pick says what Right does there.
                    val outer = if (more && i == tonight.lastIndex) place.semantics { stateDescription = MORE_HINT } else place
                    Tile(c, s.app(c.pkg), CARD_W, 126f, false, req(c.key), tile, step = i + 4, thumb = s.thumbs[c.key], fadeIn = s.loading, outer = outer)
                },
                ghost = { c, thumb ->
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(z.d(16))).background(bgFor(c, s.app(c.pkg)))) { TileContent(c, s.app(c.pkg), 126f, thumb) }
                },
                placeholder = { i -> if (sweep != null) Skeleton(CARD_W, 126f, 16f, i * SHELF_PITCH, sweep) },
            )
        }

        Dock(
            dock, s, tile, sweep, ::req,
            behind.align(Alignment.BottomCenter).padding(bottom = z.d(38)).rising(540f)
                .graphicsLayer {
                    alpha = ui * dockA.value
                    translationY = z.px(100f) * drop
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
        )

        if (s.allApps) AllApps(s, act, allTile)
        if (chooser != null && s.detail == null) FinishByScreen(s, chooser, choiceNow, act)
        Menu(s)
        Panel(s)
        DetailLayer(s, act)
        SettingsScreen(s, act)
        // Last, so a message sent from All apps or the settings is seen above them, and down at the
        // edge there, clear of their rows.
        val toastBottom = when {
            chooser != null -> 210
            s.settings || s.allApps -> 18
            s.canUndo -> 126
            else -> 130
        }
        Toast(s, Modifier.align(Alignment.BottomCenter).padding(bottom = z.d(toastBottom)))
        if (rising) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1 - riseNow() * WAKE_MS / 1100f).coerceIn(0f, 1f) }.background(Color.Black))
        }
    }
}

/** Keeping these reads here means a focus change doesn't recompose the whole screen. */
@Composable
private fun Follow(
    s: HomeState, hero: State<Card?>, inShelf: State<Boolean>, at: State<Int>, cards: Int, more: Boolean,
    motion: Boolean, appColours: Boolean, paintColour: MutableState<Color?>,
    slide: Animatable<Float, AnimationVector1D>, dockA: Animatable<Float, AnimationVector1D>,
) {
    val z = LocalDz.current
    // Waiting for you to settle means moving quickly along the row costs the backdrop nothing.
    val c = hero.value
    val tint = c?.hue?.takeIf { appColours && c.kind != Kind.WEATHER && c.kind != Kind.PHONE }
    LaunchedEffect(c?.key, tint, s.live, s.liveOk) {
        c ?: return@LaunchedEffect
        val id = when (c.kind) {
            Kind.WEATHER, Kind.PHONE -> null
            Kind.PS5 -> "ps5"
            Kind.HDMI -> "hdmi-${c.port}"
            Kind.SETTINGS -> "settings"
            Kind.ALL -> "all"
            else -> c.pkg
        }
        delay(140)
        if (s.liveOk) s.live?.focus(id, tint?.rgb()) else paintColour.value = tint
    }

    // Let the More hint fit beside the last pick. Folding the row also pulls it back into view.
    val i = at.value
    LaunchedEffect(i, cards, more, motion) {
        val step = CARD_W + CARD_GAP
        val fit = if (more) ROW_FIT - MORE_WIDTH else ROW_FIT
        val most = ((cards - 1) * step - fit).coerceAtLeast(0f)
        val now = slide.value / z.px(1)
        val want = if (i < 0) now.coerceAtMost(most) else now.coerceIn(i * step - fit, i * step).coerceIn(0f, most)
        if (want != now) {
            if (motion) slide.animateTo(z.px(want), tween(240, easing = FastOutSlowInEasing))
            else slide.snapTo(z.px(want))
        }
    }

    // The dock steps back while you're among the cards.
    val shelf = inShelf.value
    LaunchedEffect(shelf, motion) { dockA.animateTo(if (shelf) .86f else 1f, tween(if (motion) 220 else 0)) }
}

/* ---------- wallpaper ---------- */

/** The painted scenes, used only if the live backdrop can't start. */
object Walls {
    private val cache = LinkedHashMap<String, ImageBitmap>()

    @Synchronized
    fun get(key: String, widthPx: Int): ImageBitmap {
        cache[key]?.let { return it }
        val b = Landscape.paint(key, widthPx / 1280f).asImageBitmap()
        cache[key] = b
        while (cache.size > 2) cache.remove(cache.keys.first())
        return b
    }
}

/** The painted fallback can draw the original bitmap directly when app colours are off. */
@Composable
private fun Wallpaper(key: String, colour: State<Color?>, dim: Float, motion: Boolean, idle: Boolean) {
    val z = LocalDz.current
    val bmp by produceState<ImageBitmap?>(null, key, z.widthPx) {
        value = withContext(Dispatchers.Default) { Walls.get(key, z.widthPx) }
    }
    // No full-screen pan competing with the remote. Only drift when left alone.
    val pan = remember { Animatable(0f) }
    LaunchedEffect(idle, motion) {
        if (idle && motion) {
            while (true) {
                pan.animateTo(1f, tween(50_000, easing = FastOutSlowInEasing))
                pan.animateTo(0f, tween(50_000, easing = FastOutSlowInEasing))
            }
        }
    }
    val gray = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    val tint = colour.value?.let { animateColorAsState(it, tween(if (motion) 850 else 0), label = "tint") }
    Crossfade(bmp, animationSpec = tween(if (motion) 1500 else 0), label = "wall") { b ->
        if (b != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = pan.value
                        val sc = 1f + .10f * p
                        scaleX = sc; scaleY = sc
                        translationX = -z.px(28f) * p
                        translationY = -z.px(10f) * p
                        compositingStrategy = if (tint == null) CompositingStrategy.Auto else CompositingStrategy.Offscreen
                    }
                    .drawBehind {
                        val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
                        if (tint == null) drawImage(b, dstSize = dst)
                        else {
                            // Retain most of the scene's own colour, especially at sunrise and sunset.
                            drawImage(b, dstSize = dst, colorFilter = gray)
                            drawRect(tint.value, blendMode = BlendMode.Overlay)
                            drawImage(b, dstSize = dst, alpha = .64f)
                        }
                        if (dim < 1f) drawRect(Color.Black.copy(alpha = 1f - dim))
                    },
            )
        }
    }
}

/* ---------- hero, status, toast ---------- */

/** Home and the title page describe the same handoff. Only a temporary link needs a timer. */
@Composable
internal fun HomeState.playbackLabel(c: Card): String {
    val service = app(c.pkg)?.label ?: "app"
    val until = if (c.kind == Kind.RESUME) watchingFor(c)?.linkUntil else null
    if (until == null || until == Long.MAX_VALUE) return playback(c).label(service)
    var now by remember(until, backTick) { mutableStateOf(System.currentTimeMillis()) }
    if (now < until) LaunchedEffect(until, backTick) {
        delay(until - now)
        now = until
    }
    return playback(c, now).label(service)
}

@Composable
private fun Hero(hero: State<Card?>, s: HomeState, now: Long, motion: Boolean) {
    val z = LocalDz.current
    AnimatedContent(
        targetState = hero.value,
        contentKey = { it?.key },
        transitionSpec = {
            val enter = if (motion) fadeIn(tween(220)) + slideInVertically(tween(220)) { z.px(7f).toInt() } else fadeIn(tween(0))
            (enter togetherWith fadeOut(tween(if (motion) 90 else 0))).using(null)
        },
        label = "hero",
    ) { card ->
        if (card != null) {
            // Points take more room than a meta line, so that card sits a little higher, clear of the row.
            Column(if (card.notes.isNotEmpty()) Modifier.offset(y = -z.d(30)) else Modifier) {
                val moving = s.moving != null && card.dockId == s.moving
                // Resume, Play, View or Open says enough on its own for a Continue card.
                val label = when {
                    moving -> "Move tile"
                    card.continuing -> ""
                    else -> card.label
                }
                Row(Modifier.height(z.d(24)), verticalAlignment = Alignment.CenterVertically) {
                    if (label.isNotEmpty()) T(label.uppercase(), 16f, 600, .9f, .14f)
                    // A faded Home still has semantics. Only announce shortcuts that work now.
                    if (s.onHome && (card.kind == Kind.TITLE || card.continuing)) {
                        if (label.isNotEmpty()) Spacer(Modifier.width(z.d(20)))
                        if (card.hasTitle) {
                            KeyHint("OK", "Info")
                            Spacer(Modifier.width(z.d(22)))
                            KeyHint(RemoteSymbol.PLAY_PAUSE, s.playbackLabel(card))
                            Spacer(Modifier.width(z.d(22)))
                            KeyHint(RemoteSymbol.MENU, "Options")
                        } else {
                            KeyHint("OK", s.playbackLabel(card))
                        }
                    }
                }
                Box(Modifier.height(z.d(108)).widthIn(max = z.d(1130)), contentAlignment = Alignment.CenterStart) { T(card.title, 72f, 600, spacing = -.03f) }
                // Only for titles you haven't started: a show you're midway through has its own time left.
                // A new episode has a length of its own, as Finish by and its page say.
                val timing = s.episodeTiming(card, now)
                    ?: card.takeIf { it.kind == Kind.TITLE }?.let(s::infoFor)?.let { Details.onHome(it, now) }
                // The service is already named above. Keep the space below for viewing time.
                val meta = when {
                    timing == null -> card.meta
                    card.meta.isEmpty() -> timing
                    else -> "${card.meta} · $timing"
                }
                if (moving) T("Left or Right to move · OK to finish", 25f, 500)
                else if (meta.isNotEmpty()) T(meta, 26f, 400, .94f)
                if (card.sub.isNotEmpty()) Box(Modifier.padding(top = z.d(6))) { T(card.sub, 21f, 400, .82f) }
                if (card.why.isNotEmpty()) Box(Modifier.padding(top = z.d(10)).widthIn(max = z.d(900))) { T(card.why, 22f, 400, .86f, lines = 2) }
                if (card.notes.isNotEmpty()) Points(card.notes)
            }
        }
    }
}

/** A few short points under the hero's title, each after a small dot. They stop short of the row below. */
@Composable
private fun Points(notes: List<String>) {
    val z = LocalDz.current
    Column(Modifier.widthIn(max = z.d(980)), verticalArrangement = Arrangement.spacedBy(z.d(6))) {
        notes.forEach {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(z.d(6)).background(Color.White.copy(alpha = .7f), CircleShape))
                Spacer(Modifier.width(z.d(14)))
                T(it, 22f, 400, .86f)
            }
        }
    }
}

@Composable
private fun Status(
    s: HomeState, wx: Card?, phone: Card?, now: Calendar, motion: Boolean, req: (String) -> FocusRequester,
    onFocus: (Card) -> Unit, m: Modifier,
) {
    val z = LocalDz.current
    Row(
        m.onGloballyPositioned { s.rects[STATUS] = it.boundsInRoot() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(z.d(16)),
    ) {
        SkyPill(s)
        s.wx?.rainAt?.let {
            Row(
                Modifier
                    .background(Color(120, 170, 255).copy(alpha = .2f), RoundedCornerShape(50))
                    .padding(start = z.d(10), end = z.d(14), top = z.d(6), bottom = z.d(6)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(z.d(6)),
            ) {
                Canvas(Modifier.size(z.d(18))) { drop() }
                T(it, 19f)
            }
        }
        if (phone != null) Chip(motion, req(HomeState.PHONE), { onFocus(phone) }, s::openPhones) { lift ->
            PhoneIcon(lerp(Color.White, Color(0xFF111111), lift), dim = Phones.hub?.paired.isNullOrEmpty() && lift == 0f, inUse = phone.on == true)
        }
        val w = s.wx
        if (w != null && wx != null) Chip(motion, req(HomeState.WX), { onFocus(wx) }, { s.panel = true }) { lift ->
            WeatherIcon(w.code, w.isDay, 28f)
            T("${w.temp}°", 26f, 400, color = lerp(Color.White, Color(0xFF111111), lift))
        }
        Clock(now)
    }
}

/** Something in the corner the remote can select: plain until it's selected, then dark on white. */
@Composable
private fun Chip(motion: Boolean, req: FocusRequester, onFocus: () -> Unit, open: () -> Unit, content: @Composable (lift: Float) -> Unit) {
    val z = LocalDz.current
    var f by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (f) 1f else 0f, tween(if (motion) 170 else 0), label = "chip")
    var down by remember { mutableStateOf(false) }
    Row(
        Modifier
            .focusRequester(req)
            .onFocusChanged { f = it.isFocused; if (it.isFocused) { onFocus(); if (Sfx.armed) Sfx.move(9) } }
            .focusable()
            .onKeyEvent { e ->
                if (!isOk(e)) return@onKeyEvent false
                if (e.type == KeyEventType.KeyDown) down = true
                else if (e.type == KeyEventType.KeyUp && down) { down = false; open(); Sfx.select() }
                true
            }
            .graphicsLayer { scaleX = if (motion) 1 + .08f * lift else 1f; scaleY = scaleX }
            .height(z.d(48))
            .background(Color.White.copy(alpha = lift), RoundedCornerShape(50))
            .padding(horizontal = z.d(14)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(z.d(8)),
    ) { content(lift) }
}

/** Dim until a phone is paired. The green dot is a phone in use now; the words say so too when it's selected. */
@Composable
private fun PhoneIcon(ink: Color, dim: Boolean, inUse: Boolean) {
    val z = LocalDz.current
    Canvas(Modifier.size(z.d(22), z.d(30))) {
        val line = size.width * .1f
        val c = if (dim) ink.copy(alpha = .55f) else ink
        val body = Size(size.width * .76f, size.height - line)
        drawRoundRect(c, Offset(line / 2, line / 2), body, CornerRadius(size.width * .17f), style = Stroke(line))
        drawLine(c, Offset(line / 2 + body.width * .36f, size.height * .83f), Offset(line / 2 + body.width * .64f, size.height * .83f), line, StrokeCap.Round)
        if (inUse) drawCircle(Color(0xFF3DDC84), size.width * .21f, Offset(size.width * .79f, size.width * .21f))
    }
}

@Composable
private fun Clock(now: Calendar, large: Boolean = false) {
    val z = LocalDz.current
    val hour = now.get(Calendar.HOUR_OF_DAY)
    Row(horizontalArrangement = Arrangement.spacedBy(z.d(if (large) 14 else 8))) {
        T(Prefs.time(hour, now.get(Calendar.MINUTE)), if (large) 104f else 46f, 300, spacing = -.025f, modifier = Modifier.alignByBaseline())
        if (!Prefs.clock24) T(if (hour < 12) "AM" else "PM", if (large) 28f else 18f, 500, modifier = Modifier.alignByBaseline())
    }
}

/**
 * The space station about to pass overhead, or passing now. It keeps its own time: during a pass
 * the way to look changes faster than the clock's minute does.
 */
@Composable
private fun SkyPill(s: HomeState) {
    val z = LocalDz.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val t by produceState(System.currentTimeMillis(), s.backTick) {
        while (true) { value = System.currentTimeMillis(); delay(15_000) }
    }
    val here = remember(t) { Place.get(ctx) }
    Heavens.pill(t, here.lat, here.lon, s.wx?.cloud ?: 0)?.let {
        Row(
            Modifier
                .background(Color(255, 207, 138).copy(alpha = .2f), RoundedCornerShape(50))
                .padding(start = z.d(12), end = z.d(16), top = z.d(6), bottom = z.d(6)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(z.d(8)),
        ) {
            Box(Modifier.size(z.d(9)).background(Color(255, 214, 150), CircleShape))
            T(it, 19f)
        }
    }
}

@Composable
private fun Toast(s: HomeState, m: Modifier) {
    val z = LocalDz.current
    var shown by remember { mutableStateOf("") }
    var undo by remember { mutableStateOf(false) }
    LaunchedEffect(s.toast) {
        val t = s.toast ?: return@LaunchedEffect
        shown = t
        undo = s.canUndo
        delay(if (undo) 5000 else 2200)
        s.endUndo()
        s.toast = null
    }
    AnimatedVisibility(s.toast != null, m, enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut()) {
        Box(Modifier.background(Color(0xC8121420), RoundedCornerShape(50)).padding(horizontal = z.d(28), vertical = z.d(if (undo) 6 else 14))) {
            T(s.toast ?: shown, if (undo) 19f else 22f, 500)
        }
    }
}

/* ---------- tiles ---------- */

private val Card.tool get() = kind == Kind.ALL || kind == Kind.SETTINGS

// A light upper rim and a cool, transparent base let the landscape show through without
// sampling or blurring the live wallpaper. Only the contents scroll when the dock fills up.
internal val glass = Brush.verticalGradient(
    0f to Color(0x44B6D6F8), .5f to Color(0x306D91B6), 1f to Color(0x64213854),
)
internal val rim = Brush.verticalGradient(listOf(Color(0x8AE1EEFF), Color(0x406E90B0), Color(0x5595BCE5)))

@Composable
private fun Dock(
    cards: List<Card>, s: HomeState, tile: TileSet, sweep: State<Float>?,
    req: (String) -> FocusRequester, modifier: Modifier,
) {
    val z = LocalDz.current
    val shape = RoundedCornerShape(z.d(28))
    // Home starts the dock from its first app again, rather than wherever it was last scrolled to.
    val scroll = rememberScrollState()
    LaunchedEffect(s.homeTick) { scroll.scrollTo(0) }
    Row(
        modifier.widthIn(max = z.d(1152))
            .background(glass, shape)
            .border(z.d(1), rim, shape)
            .padding(horizontal = z.d(12), vertical = z.d(14))
            .horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sweep != null && s.apps.isEmpty()) for (i in 0 until s.expectDock) {
            Box(Modifier.padding(horizontal = z.d(6))) { Skeleton(100f, 56f, 12f, i * 112f, sweep) }
        }
        cards.forEachIndexed { i, c ->
            key(c.key) {
                // Separate the two shortcuts only while they sit together at the end.
                if (i > 0 && i == cards.size - 2 && c.tool && cards.last().tool) {
                    Spacer(Modifier.padding(horizontal = z.d(6)).width(z.d(1)).height(z.d(34)).background(Color.White.copy(alpha = .3f)))
                }
                Tile(
                    c, s.app(c.pkg), if (c.tool) 56f else 100f, 56f, true, req(c.key), tile,
                    step = i, moving = s.moving == c.dockId, fadeIn = s.loading,
                    outer = if (c.tool) Modifier.semantics { contentDescription = c.title } else Modifier,
                )
            }
        }
    }
}

/** What every tile shares. */
private class TileSet(
    val motion: Boolean, val onFocus: (Card) -> Unit,
    val onOpen: (Card) -> Unit, val onHold: (Card) -> Unit, val rects: MutableMap<String, Rect>,
)

@Composable
private fun Tile(
    c: Card, app: AppEntry?, w: Float, h: Float, dock: Boolean, req: FocusRequester?, t: TileSet,
    step: Int = 0, moving: Boolean = false, thumb: ImageBitmap? = null, fadeIn: Boolean = false, outer: Modifier = Modifier,
) {
    val z = LocalDz.current
    // Arriving while the home screen is still filling in, a tile fades in where its placeholder was.
    val appear = remember { Animatable(if (fadeIn) 0f else 1f) }
    LaunchedEffect(Unit) { if (appear.value < 1f) appear.animateTo(1f, tween(450)) }
    val scope = rememberCoroutineScope()
    var f by remember { mutableStateOf(false) }
    // A press only counts if it started here: a release left over from another app must do nothing.
    var down by remember { mutableStateOf(false) }
    var hold by remember { mutableStateOf<Job?>(null) }
    // The ring follows focus immediately. Only the small lift animates, even on a long run of presses.
    val lift by animateFloatAsState(if (f && t.motion) 1f else 0f, tween(170), label = "lift")
    val shape = RoundedCornerShape(z.d(if (dock) 12 else 16))
    // Focus scrolls the whole slot into view, leaving room on each side for the lift.
    val slot = if (dock) w + 12f else w
    val base = outer.size(z.d(slot), z.d(h)).zIndex(if (f) 2f else 0f).graphicsLayer { alpha = appear.value }
    val movingSlot = if (dock) {
        // Reordering a tile, or an input appearing before it, changes its position without changing focus.
        val request = remember { BringIntoViewRequester() }
        LaunchedEffect(step, moving) { if (f || moving) { withFrameNanos { }; request.bringIntoView() } }
        Modifier.bringIntoViewRequester(request).then(if (moving) Modifier.semantics { stateDescription = "Moving" } else Modifier)
    } else Modifier
    val mod = (if (req != null) base.focusRequester(req) else base)
        .then(movingSlot)
        .onFocusChanged { f = it.isFocused; if (it.isFocused) { t.onFocus(c); if (Sfx.armed) Sfx.move(step) } }
        .focusable()
        .onKeyEvent { e ->
            if (!isOk(e)) return@onKeyEvent false
            if (e.type == KeyEventType.KeyDown) {
                if (!down) {
                    down = true
                    hold = scope.launch { delay(520); down = false; t.onHold(c) }
                }
            } else if (e.type == KeyEventType.KeyUp && down) {
                down = false
                hold?.cancel()
                Sfx.select()
                t.onOpen(c)
            }
            true
        }
        .then(if (dock) Modifier.padding(horizontal = z.d(6)) else Modifier)
        .onGloballyPositioned { t.rects[c.key] = it.boundsInRoot() }
        .graphicsLayer {
            val sc = 1f + (if (dock) .10f else .07f) * lift
            scaleX = sc; scaleY = sc
            translationY = -z.px(if (moving) 10f else 5f) * lift
            shadowElevation = z.px(if (c.tool) 0f else 4f + 8f * lift)
            this.shape = shape
            clip = false
        }
    Box(mod) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(bgFor(c, app)),
        ) {
            TileContent(c, app, h, thumb)
            if (c.saved) Box(Modifier.align(Alignment.TopStart).padding(z.d(8))
                .background(Color(0xDA0B0E15), RoundedCornerShape(z.d(8))).padding(z.d(8))
                .semantics { contentDescription = "Saved" }) {
                Bookmark(Color(0xFFFFD497), true)
            }
            c.progress?.let { p ->
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = z.d(14), vertical = z.d(12))
                        .fillMaxWidth()
                        .height(z.d(5))
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = .28f)),
                ) { Box(Modifier.fillMaxHeight().fillMaxWidth(p).background(Color.White)) }
            }
        }
        if (f || moving) TileOutline(shape, moving)
    }
}

/** A narrow dark keyline keeps white focus visible over a white banner, on Home and in Glance. */
@Composable
internal fun TileOutline(shape: RoundedCornerShape, moving: Boolean = false) {
    val z = LocalDz.current
    val ink = if (moving) Color(0xFFFFCB72) else Color.White
    Box(Modifier.fillMaxSize().border(z.d(3), ink, shape).border(z.d(4.5f), Color(0xBB041021), shape))
}

/** An input's name has no logo to go by, so it's as large as its longest word allows, beside the apps' logos. */
internal fun inputSize(name: String): Float {
    val longest = name.split(' ').maxOf { it.length }
    return when {
        name.length <= 9 -> .3f
        name.length <= 16 && longest <= 9 -> .27f
        else -> .22f
    }
}

private fun bgFor(c: Card, app: AppEntry?): Brush = when (c.kind) {
    Kind.PS5, Kind.HDMI -> Brush.linearGradient(listOf(Color(0xFF0D3A8F), Color(0xFF00266B)))
    Kind.SETTINGS, Kind.ALL -> SolidColor(Color.Transparent)
    Kind.SETUP, Kind.UPDATE -> Brush.linearGradient(listOf(Color(0xFF2B5C93), Color(0xFF16324F)))
    else -> SolidColor(if (app?.banner != null) Color.Black else lerp(app?.hue ?: Color.DarkGray, Color.Black, .45f))
}

@Composable
private fun TileContent(c: Card, app: AppEntry?, h: Float, thumb: ImageBitmap? = null) {
    val z = LocalDz.current
    if (c.unstartedEpisode || (c.saved && thumb == null)) {
        // Even without a picture these must be distinct from a plain app tile.
        val sky = if (c.unstartedEpisode) Modifier.episodeSky() else
            Modifier.background(Brush.linearGradient(listOf(lerp(c.hue, Color(0xFF263659), .55f), Color(0xFF101322))))
        Column(Modifier.fillMaxSize().then(sky)
            .padding(horizontal = z.d(14), vertical = z.d(12)), verticalArrangement = Arrangement.Bottom) {
            if (c.unstartedEpisode) T(c.meta.substringBefore(" · "), 16f, 500, .85f)
            T(c.title, 20f, 600, lines = 2)
        }
        return
    }
    // A player's own picture may not carry a title, and it may send none. One app can have several of these.
    val session = c.key.startsWith("t-w-session-")
    if (thumb != null || session) {
        Box(Modifier.fillMaxSize()) {
            if (thumb != null) Image(thumb, c.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(lerp(c.hue, Color(0xFF263659), .55f), Color(0xFF101322)))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.38f to Color.Transparent, 1f to Color.Black.copy(alpha = .72f))))
            // The app's own art for what you're watching already carries its title.
            if (c.kind != Kind.RESUME || session) T(
                c.title, 19f, 600,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = z.d(14), end = z.d(12), bottom = z.d(if (c.progress != null) 24 else 11)),
            )
            app?.let { a ->
                val badge = a.banner ?: a.icon
                if (badge != null) {
                    Image(
                        badge, a.label,
                        Modifier.align(Alignment.TopEnd).padding(z.d(9)).height(z.d(24)).aspectRatio(16f / 9f).clip(RoundedCornerShape(z.d(6))),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }
        return
    }
    when (c.kind) {
        Kind.PS5, Kind.HDMI -> Box(Modifier.fillMaxSize()) {
            Box(Modifier.align(Alignment.Center).padding(horizontal = z.d(h * .1f))) {
                val model = if (c.kind == Kind.PS5) Hdmi.modelOf(c.title) else null
                if (model != null) T(model, h * .34f, 800, spacing = .02f)
                else T(c.title, h * inputSize(c.title), 700, lines = 2, centred = true)
            }
            if (c.on != null) Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = z.d(h * .11f), end = z.d(h * .14f))
                    .size(z.d(h * .16f))
                    .background(if (c.on) Color(0xFF5FD39A) else Color.White.copy(alpha = .3f), CircleShape),
            )
        }
        Kind.SETTINGS -> Canvas(Modifier.fillMaxSize()) { gear() }
        Kind.ALL -> Canvas(Modifier.fillMaxSize()) { dots() }
        else -> when {
            app?.banner != null -> Image(app.banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            app?.icon != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Image(app.icon, app.label, Modifier.fillMaxHeight(.64f).aspectRatio(1f))
            }
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { T(c.title, h * .24f, 600) }
        }
    }
}

/* ---------- tile menu ---------- */

@Composable
private fun Menu(s: HomeState) {
    val m = s.menu ?: return
    val z = LocalDz.current
    val r = s.rects[m.card.key] ?: return
    val width = z.px(226)
    val height = z.px(m.items.size * 48 + 18)
    val x = (r.center.x - width / 2).coerceIn(z.px(16), z.widthPx - width - z.px(16))
    val y = (r.top - height - z.px(12)).coerceAtLeast(z.px(16))
    Column(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .width(z.d(226))
            .background(Color(0xF0181A24), RoundedCornerShape(z.d(18)))
            .border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(z.d(18)))
            .padding(z.d(8)),
    ) {
        m.items.forEachIndexed { i, a ->
            val on = i == s.menuIndex
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(z.d(46))
                    .background(if (on) Color.White else Color.Transparent, RoundedCornerShape(z.d(12)))
                    .padding(horizontal = z.d(14)),
                contentAlignment = Alignment.CenterStart,
            ) { T(a.label, 21f, 500, color = if (on) Color(0xFF111111) else Color.White) }
        }
    }
}

/* ---------- all apps ---------- */

@Composable
private fun AllApps(s: HomeState, act: Actions, t: TileSet) {
    val z = LocalDz.current
    val reqs = remember { mutableMapOf<String, FocusRequester>() }
    val apps = s.shownApps
    Box(Modifier.fillMaxSize().background(Color(0xF0080A10))) {
        Column(Modifier.padding(start = z.d(72), end = z.d(72), top = z.d(48))) {
            T("All apps", 40f, 600)
            Spacer(Modifier.height(z.d(20)))
            LazyVerticalGrid(
                GridCells.Fixed(6),
                horizontalArrangement = Arrangement.spacedBy(z.d(26)),
                verticalArrangement = Arrangement.spacedBy(z.d(22)),
                contentPadding = PaddingValues(start = z.d(8), end = z.d(8), top = z.d(14), bottom = z.d(80)),
            ) {
                itemsIndexed(apps, key = { _, a -> a.pkg }) { i, a ->
                    Column {
                        Tile(s.allCard(a), a, 164f, 92f, false, reqs.getOrPut(a.pkg) { FocusRequester() }, t, step = 2 + i % 6)
                        Spacer(Modifier.height(z.d(10)))
                        T(a.label, 16f, 400, .78f)
                    }
                }
            }
        }
    }
    // The first app when it opens; after one is hidden, the app that took its place. An app that
    // arrives while it's open leaves the selection alone.
    val was = remember { mutableListOf<String>() }
    val pkgs = apps.map { it.pkg }
    LaunchedEffect(pkgs) {
        val opening = was.isEmpty()
        val gone = was.indexOfFirst { it !in pkgs }
        was.clear(); was.addAll(pkgs)
        if (!opening && gone < 0) return@LaunchedEffect
        val at = if (gone < 0) 0 else gone.coerceAtMost(pkgs.lastIndex)
        withFrameNanos { }
        runCatching { reqs[pkgs.getOrNull(at)]?.requestFocus() }
    }
}

/* ---------- small drawings ---------- */

internal fun DrawScope.u() = size.width / 24f

internal fun DrawScope.sun() {
    val u = u(); val c = Offset(12 * u, 12 * u); val col = Color(0xFFFFD36B)
    drawCircle(col, 5 * u, c)
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        drawLine(
            col,
            Offset(c.x + (7.5f * u) * cos(a).toFloat(), c.y + (7.5f * u) * sin(a).toFloat()),
            Offset(c.x + (9.5f * u) * cos(a).toFloat(), c.y + (9.5f * u) * sin(a).toFloat()),
            strokeWidth = 1.8f * u, cap = StrokeCap.Round,
        )
    }
}

internal fun DrawScope.moon() {
    val u = u()
    val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(12 * u, 12 * u), 8 * u)) }
    val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(16.5f * u, 8.5f * u), 7 * u)) }
    drawPath(Path.combine(PathOperation.Difference, full, bite), Color(0xFFE6EBFF))
}

internal fun DrawScope.cloud() {
    val u = u(); val col = Color(0xFFCFD6E4)
    drawCircle(col, 4.5f * u, Offset(8.5f * u, 14.5f * u))
    drawCircle(col, 5.5f * u, Offset(13.5f * u, 11.5f * u))
    drawCircle(col, 4f * u, Offset(17.5f * u, 14.5f * u))
    drawRoundRect(col, Offset(5 * u, 14 * u), Size(16 * u, 5 * u), androidx.compose.ui.geometry.CornerRadius(2.5f * u))
}

internal fun DrawScope.drop() {
    val u = u(); val col = Color(0xFF9CC8FF)
    drawPath(Path().apply { moveTo(12 * u, 3 * u); lineTo(6.6f * u, 13 * u); lineTo(17.4f * u, 13 * u); close() }, col)
    drawCircle(col, 6 * u, Offset(12 * u, 15 * u))
}

private fun DrawScope.gear() {
    val r = size.height * .78f
    val c = center
    drawCircle(Color.White, r * .22f, c, style = Stroke(r * .07f))
    drawCircle(Color.White, r * .08f, c, style = Stroke(r * .06f))
    for (i in 0 until 8) rotate(i * 45f, c) {
        drawLine(Color.White, Offset(c.x, c.y - r * .25f), Offset(c.x, c.y - r * .34f), strokeWidth = r * .1f, cap = StrokeCap.Round)
    }
}

private fun DrawScope.dots() {
    val r = size.height * .78f
    for (i in -1..1) for (j in -1..1) drawCircle(Color.White, r * .045f, Offset(center.x + i * r * .17f, center.y + j * r * .17f))
}


/**
 * The music playing, large on the idle screen where the home screen names a title: its cover, its
 * name and who it's by. It fades in with the idle screen and out when the music stops.
 */
@Composable
private fun NowPlaying(s: HomeState) {
    val z = LocalDz.current
    var last by remember { mutableStateOf(s.music) }
    SideEffect { s.music?.let { last = it } }
    // In slowly with the idle screen; out quickly, before the cards it sits over come back.
    val on = s.idle && s.music != null
    val shown by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 1000 else 350), label = "music")
    if (shown <= 0f) return
    val t = s.music ?: last ?: return
    val app = remember(t.pkg) { s.app(t.pkg)?.label }
    Column(Modifier.offset(z.d(72), z.d(440)).graphicsLayer { alpha = shown }) {
        // A new song crossfades in over the last.
        Crossfade(t, animationSpec = tween(800), label = "song") { song ->
            val cover = remember(song) { song.cover?.asImageBitmap() }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(28))) {
                if (cover != null) Image(cover, null, Modifier.size(z.d(148)).clip(RoundedCornerShape(z.d(14))), contentScale = ContentScale.Crop)
                Column(Modifier.widthIn(max = z.d(820))) {
                    T(song.title, 54f, 600, spacing = -.02f)
                    if (song.artist.isNotEmpty()) T(song.artist, 26f, 400, .8f)
                }
            }
        }
        // Picked, as the remote's OK will press it, as on the brief: Back or Home go home.
        if (app != null) {
            Spacer(Modifier.height(z.d(26)))
            Box(
                Modifier.padding(start = if (t.cover != null) z.d(176) else 0.dp)
                    .background(Color.White, RoundedCornerShape(z.d(14))).height(z.d(56)).padding(horizontal = z.d(28)),
                contentAlignment = Alignment.Center,
            ) { T("Open $app", 21f, 600, color = Color(0xFF0B0E15)) }
        }
    }
}
