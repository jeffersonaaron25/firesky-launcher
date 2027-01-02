package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import java.util.Calendar
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity(), Actions {
    private val s = HomeState()
    /** You left through a tile, so coming back should land on that tile. */
    private var opened = false
    private var away = false
    private var titlesJob: Job? = null
    private var linksJob: Job? = null
    private var relearnJob: Job? = null
    private var watchArtJob: Job? = null
    private var appsJob: Job? = null
    private var kodiJob: Job? = null
    private var phonePage: Phone? = null
    /** Until then, a position an app saves is shown at once: the app you just left may only now be saying where you stopped. */
    private var resumeUntil = 0L
    /** How the home screen was when you left it: the tile selected, and nothing open over it. */
    private var leftAt: String? = null
    private var leftPlain = false
    /** This return went to the first card, not back to the tile you left. */
    private var homed = false
    private val main = Handler(Looper.getMainLooper())
    private var landing = false
    private val landAnyway = Runnable { land() }
    /** The backdrop has drawn since coming back. */
    private var drawn = false
    /** The cards are up to date since coming back. */
    private var fresh = false
    /** The screen has had a frame or two to show what coming back changed. */
    private var settled = false
    /**
     * Android has finished showing this window since it was last out of view. Until then the window
     * may not be on screen at all, however far along it is, and the cover would fade to whatever is.
     */
    private var entered = true
    private var returns = 0
    /** Out of view since the backdrop was last drawn, which loses its picture until a new frame arrives. */
    private var stopped = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HomeKey.starting()
        Prefs.init(this)
        Prefs.system24 = android.text.format.DateFormat.is24HourFormat(this)
        // For trying an update before it's published: point the check at another release feed.
        // adb only, like the sky test: the sender needs DUMP.
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                getSharedPreferences("update", MODE_PRIVATE).edit().putString("feed", i.getStringExtra("url")).apply()
                update()
            }
        }, android.content.IntentFilter("com.firesky.launcher.UPDATE_FEED"), android.Manifest.permission.DUMP, null)
        // For trying picks out: a pretend history, kept nowhere, and a pretend sky. adb only, as above.
        // "as" lists titles: m:Arrival seen to the end, m2: twice, m0: left early, t8:Severance 8 episodes.
        // Sent without "as", the picks go back to your own.
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                s.skyTest = i.getStringExtra("sky")
                val spec = i.getStringExtra("as")
                if (spec == null) { Picks.drop(); loadTitles(); return }
                val titles = s.titles; val have = s.apps.mapTo(HashSet()) { it.pkg }; val sky = s.sky(); val week = s.week()
                lifecycleScope.launch(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val seen = spec.split(';').mapNotNull { p ->
                        val (k, title) = p.trim().split(':', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                        val n = k.drop(1).trimEnd('+', '-').toIntOrNull()?.coerceIn(0, 100) ?: 1
                        val at = now - (if (n == 0) 30 else 3) * 86_400_000L
                        when {
                            k.startsWith("t") -> Taste.Seen(title, true, "", 1f, 1f, 0, (1..n).mapTo(HashSet()) { "1x$it" }, at, at)
                            n == 0 -> Taste.Seen(title, false, "", .1f, .1f, 0, HashSet(), at, at)
                            else -> Taste.Seen(title, false, "", 1f, 1f, n, HashSet(), at, at)
                        }.also { it.said = when (k.lastOrNull()) { '+' -> 1; '-' -> -1; else -> 0 } }
                    }
                    runCatching { Picks.refresh(this@MainActivity, titles, have, emptyMap(), emptySet(), seen, sky, week) }
                        .onFailure { android.util.Log.w("FireSkyPicks", "couldn't try picks", it) }
                    withContext(Dispatchers.Main) { loadTitles() }
                }
            }
        }, android.content.IntentFilter("com.firesky.launcher.PICKS"), android.Manifest.permission.DUMP, null)
        // For trying out how passed-over cards step aside: "shift" moves the date on that many days,
        // counted apart from the real counts; "end" goes back to them. adb only, as above.
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                Passed.trial(if (i.getBooleanExtra("end", false)) null else i.getIntExtra("shift", 0).toLong())
                loadTitles()
            }
        }, android.content.IntentFilter("com.firesky.launcher.PASSED"), android.Manifest.permission.DUMP, null)
        // The idle screen at once, for looking at it without waiting. adb only, as above.
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) { s.goIdle() }
        }, android.content.IntentFilter("com.firesky.launcher.IDLE"), android.Manifest.permission.DUMP, null)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        // Back on the home screen goes nowhere, except out of All apps.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { s.allApps = false }
        })
        Sfx.init(this)
        // Our own sounds replace the system's focus sounds in this window.
        window.decorView.isSoundEffectsEnabled = false
        HomeKey.mark("starting from scratch")
        Taste.init(this)
        Passed.init(this)
        s.load(this)
        PhoneHome.active = s
        music(Music.now)
        Music.changed = ::music
        Brief.wake = { woke() }
        Brief.cancelWake = {
            s.brief = null
            s.briefPress.clear()
            if (HomeKey.front) moveTaskToBack(true)
        }
        registerReceiver(inputTrial, android.content.IntentFilter("com.firesky.launcher.HDMI"), android.Manifest.permission.DUMP, null)
        registerReceiver(briefTrial, android.content.IntentFilter("com.firesky.launcher.BRIEF"), android.Manifest.permission.DUMP, null)
        s.relearn = ::relearnSoon
        s.warmPicks = { loadTitles() }
        // Usually made already, so the dock is there in the very first frame.
        Apps.ready()?.let { s.apps = it }
        s.drawn = { drawn = true; HomeKey.mark("backdrop drawn"); if (fresh && settled && entered) land() }
        // The picture of the home screen for coming back to it is taken as the idle screen comes up: an app
        // opened from there leaves with the idle screen, or the home screen half back, on show.
        s.beforeIdle = { snap() }
        s.risen = { HomeKey.risen() }
        s.wx = Weather.cached(this)
        lifecycleScope.launch { snapshotFlow { s.wx }.collect { briefWeather() } }
        setContent { Home(s, this) }
        // Without a TMDB key nothing below runs, and what an old one brought still has to go in time.
        lifecycleScope.launch(Dispatchers.IO) { delay(UPKEEP_AFTER_MS); Upkeep.sweep(applicationContext) }
        // Netflix tells Fire TV what you're watching when it likes, often just after you leave it.
        Watching.changed = { runOnUiThread { lifecycleScope.launch { loadWatching() } } }
        Resume.changed = { runOnUiThread { if (SystemClock.uptimeMillis() < resumeUntil) lifecycleScope.launch { loadWatching() } } }
        // An app installed while the home screen is showing appears on it. One installed while
        // you're elsewhere is picked up on the way back.
        Apps.changed = { runOnUiThread { if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) reloadApps() } }

        lifecycleScope.launch {
            try {
                loadApps()
                refresh()
                ready()
                lifecycleScope.launch { s.restoreSaved(this@MainActivity) }
                loadTitles()
            } finally {
                // Without title suggestions there are no more posters to wait for.
                s.loaded(force = !Tmdb.on)
            }
        }
        lifecycleScope.launch { delay(HomeState.LOADING_MAX_MS); s.loaded(force = true) }
        // While the home screen is showing, keep the weather fresh and notice the PS5 turning on.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var missed = 0
                while (true) {
                    // Where the TV is decides its weather and its sky; looked up again weekly.
                    if (Place.stale(this@MainActivity)) withContext(Dispatchers.IO) { Place.refresh(this@MainActivity) }
                    // The weather first: just woken, it's hours old, and the brief is waiting for it.
                    if (!Weather.stale(this@MainActivity)) missed = 0
                    else {
                        val wx = withContext(Dispatchers.IO) { Weather.fetch(this@MainActivity) }
                        if (wx != null) { s.wx = wx; missed = 0 } else missed++
                    }
                    withContext(Dispatchers.IO) { runCatching { Heavens.refresh(this@MainActivity) } }
                    // Just woken, the TV can take a minute to be back on the network: until then it asks
                    // again every few seconds, then every half minute, rather than in a quarter of an hour.
                    delay(if (missed > 0) RETRY_S[min(missed, RETRY_S.size) - 1] * 1000L else 15 * 60_000L)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    realInputs = withContext(Dispatchers.IO) { Hdmi.devices(this@MainActivity) }
                    if (!previewInputs) s.hdmi = realInputs
                    delay(20_000)
                }
            }
        }
    }

    /**
     * Back from an app. Android is still busy switching for a second or so, so the cards are brought
     * up to date now, while the cover is up, and don't shift under you once you can move.
     */
    override fun onRestart() {
        super.onRestart()
        HomeKey.mark("on screen")
        fresh = false
        resumeUntil = SystemClock.uptimeMillis() + RESUME_GRACE_MS
        lifecycleScope.launch {
            loadApps()
            refresh()
            ready()
        }
    }

    private fun ready() {
        fresh = true
        s.choosing = true
        briefWeather()
        HomeKey.mark("cards ready")
        if (drawn && settled && entered) land()
    }

    /**
     * Back in view. That can be half a second before being resumed, while the app you left finishes
     * pausing, so the backdrop is asked for now and is already drawn when that moment comes.
     */
    override fun onStart() {
        super.onStart()
        HomeKey.starting()
        if (stopped) showBackdrop()
    }

    private fun showBackdrop() {
        drawn = !s.liveOk
        s.live?.resume()
    }

    override fun onResume() {
        super.onResume()
        HomeKey.starting()
        if (Wake.skipped) {
            moveTaskToBack(true)
            return
        }
        HomeKey.front = true
        HomeKey.visiting = false
        HomeKey.mark("resumed")
        Repair.finish(this)
        checkTv()
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { Updater.check(this@MainActivity) }
            if (r != null) s.update = r
        }
        // Brought back by the TV waking up: the rise plays, from the first card.
        val woke = Wake.take()
        if (woke) {
            s.choosing = false
            woke()
            if (!stopped && fresh) {
                fresh = false
                lifecycleScope.launch { refresh(); ready() }
            }
            if (fresh) s.choosing = true
        }
        // A quick trip to the player can skip onRestart and its refresh. Read just the saved
        // position in that case, and accept late reports for the usual two seconds.
        if (away && !stopped) {
            resumeUntil = SystemClock.uptimeMillis() + RESUME_GRACE_MS
            lifecycleScope.launch { loadWatching() }
        }
        s.back()
        when {
            // The rise starts from a frame drawn after this moment, as it always has.
            woke -> showBackdrop()
            // Only paused, never out of view: the backdrop's picture is still on screen.
            !stopped -> { drawn = true; s.live?.resume() }
            // Otherwise it was asked for when this came back into view, and may be there already.
        }
        stopped = false
        homed = false
        if (away) {
            away = false
            // Home brings this task back without a new intent, so this is where that's noticed:
            // back from a tile stays on the tile, and Home on the home screen goes to the first card.
            homed = !opened
            if (!opened) s.home()
            opened = false
        }
        landing = true
        main.removeCallbacks(landAnyway)
        main.postDelayed(landAnyway, if (s.liveOk) 1500 else 300)
        // The cover lifts once the screen has drawn a frame with what coming back changed, such as
        // the first card selected again: two frames from now, the first has been shown.
        settled = false
        val frames = Choreographer.getInstance()
        val now = ++returns
        frames.postFrameCallback { frames.postFrameCallback { if (now == returns) { settled = true; if (drawn && fresh && entered) land() } } }
    }

    /** The screen counts as arrived once the backdrop has drawn and the cards are current. */
    private fun land() {
        if (!landing) return
        landing = false
        main.removeCallbacks(landAnyway)
        // Anything pressed while the picture of the home screen was up is played now, but only if
        // the real one is laid out as the picture shows, so a press can't land on a different tile.
        if (s.brief != null || !HomeKey.typedAhead) return arrive()
        val why = when {
            !fresh -> "the cards weren't up to date in time"
            !leftPlain -> "something was open over the home screen when you left"
            s.shape(selected()) != Backdrop.shape -> "the screen has changed since the picture was taken"
            else -> return playTyped(0)
        }
        HomeKey.note("presses on the picture not played: $why")
        arrive()
    }

    private fun arrive(atOnce: Boolean = false) {
        HomeKey.arrived(this, atOnce)
        loadTitles()
    }

    /** The tile this return ends on. */
    private fun selected() = if (homed) s.first() else leftAt

    /**
     * Focus takes a frame or two to reach its tile after coming back, and a press played before
     * then would start from the wrong one. So this waits, a few frames at most, and if it never
     * settles the presses are dropped, as they always used to be.
     */
    private fun playTyped(frame: Int) {
        Choreographer.getInstance().postFrameCallback {
            if (s.brief != null) return@postFrameCallback arrive()
            val settled = HomeKey.front && s.plain && s.focusAt == selected() && s.shape(s.focusAt) == Backdrop.shape
            when {
                settled && frame >= 1 -> {
                    val keys = HomeKey.takeTyped()
                    arrive(atOnce = true)
                    val t = SystemClock.uptimeMillis()
                    for ((code, action) in keys) runCatching { dispatchKeyEvent(KeyEvent(t, t, action, code, 0)) }
                    HomeKey.note("played ${keys.size} key events pressed on the picture")
                }
                frame >= SETTLE_FRAMES || !HomeKey.front -> {
                    HomeKey.note("presses on the picture not played: the selection didn't settle on ${selected()}, it's on ${s.focusAt}")
                    arrive()
                }
                else -> playTyped(frame + 1)
            }
        }
    }

    /** The window is on screen in full: the last thing the cover waits for. */
    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        shown("window shown")
    }

    /**
     * The window comes back without animating in (see the theme), and Android may not then say so as above:
     * having the remote's attention means it's up, and a frame later it's been drawn on screen.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) s.closePhones()
        if (!hasFocus || entered) return
        val frames = Choreographer.getInstance()
        frames.postFrameCallback { frames.postFrameCallback { shown("window focused") } }
    }

    private fun shown(how: String) {
        if (entered) return
        entered = true
        HomeKey.mark(how)
        if (drawn && fresh && settled) land()
    }

    override fun onStop() {
        super.onStop()
        stopped = true
        entered = false
        // Opened from All apps: it stays up until the app covers it, then it's gone for next time.
        if (opened) s.allApps = false
    }

    override fun onPause() {
        super.onPause()
        s.closePhones()
        HomeKey.paused()
        s.briefPress.clear()
        HomeKey.front = false
        s.shown = false
        away = true
        landing = false
        main.removeCallbacks(landAnyway)
        leftAt = s.focusAt
        leftPlain = s.plain
        // The picture for next time is taken once Android has been told this screen has stepped
        // aside, so the app that's opening isn't kept waiting while it's made.
        // The brief must never become the next instant Home picture.
        if (s.brief != null) {
            Backdrop.home = null
            Backdrop.shape = null
        } else main.post(snapNow)
        s.live?.pause()
    }

    private val snapNow = Runnable { snap() }

    /**
     * Keeps a picture of the home screen to put up the moment Home is pressed, so it's there at once
     * even though the real one takes a second or so to come back. The clock and weather are painted
     * out with the backdrop behind them, because by then they could be hours old.
     */
    private fun snap() {
        val bg = s.live?.frame() ?: return
        Backdrop.keep(this, bg)
        if (s.settings || s.managingPhones || s.nearIdle() || s.brief != null || s.panel || s.detail != null || s.allApps || s.menu != null || s.quickGuide) return
        val d = window.decorView
        val status = s.rects[STATUS]
        val shape = s.shape(s.focusAt)
        runCatching {
            val shot = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, shot, { result ->
                if (result != PixelCopy.SUCCESS) { HomeKey.note("no picture of the home screen: $result"); return@request }
                status?.let { r ->
                    val k = bg.width.toFloat() / shot.width
                    val to = Rect(r.left.toInt() - PAD, 0, shot.width, r.bottom.toInt() + PAD)
                    val from = Rect((to.left * k).toInt(), 0, bg.width, (to.bottom * k).toInt())
                    Canvas(shot).drawBitmap(bg, from, to, null)
                }
                Backdrop.home = shot
                Backdrop.shape = shape
            }, main)
        }.onFailure { HomeKey.note("no picture of the home screen: $it") }
    }

    override fun onDestroy() {
        if (PhoneHome.active === s) PhoneHome.active = null
        super.onDestroy()
        main.removeCallbacks(snapNow)
        Watching.changed = null
        Resume.changed = null
        Music.changed = null
        Brief.wake = null
        Brief.cancelWake = null
        unregisterReceiver(inputTrial)
        unregisterReceiver(briefTrial)
        Apps.changed = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!opened) {
            s.briefPress.clear()
            s.brief = null
            s.home()
        }
    }

    /** The list of apps, made only if it isn't already, or an app has come or gone since. */
    private suspend fun loadApps() {
        val apps = Apps.ready() ?: withContext(Dispatchers.Default) { Apps.get(this@MainActivity) }
        if (apps !== s.apps) s.apps = apps
    }

    /** Several reports come for one install, so this waits for them to finish. */
    private fun reloadApps() {
        appsJob?.cancel()
        appsJob = lifecycleScope.launch {
            delay(1500)
            loadApps()
            loadTitles()
        }
    }

    private class Used(val history: Usage.History?, val last: Map<String, Usage.LastUse>, val usual: Usage.Usual?, val minutes: Map<String, Double>)

    /**
     * Brings the cards up to date. None of the three lookups waits on another, so they run side by
     * side, and everything is put on screen in one go: the rows change once, not card by card.
     */
    private suspend fun refresh() {
        val ctx = this
        val candidates = s.apps.mapTo(HashSet()) { it.pkg }
        coroutineScope {
            val used = async(Dispatchers.Default) {
                val h = runCatching { Usage.history(ctx) }.getOrNull()
                Used(h, runCatching { Usage.lastUsed(ctx, h) }.getOrDefault(emptyMap()), Usage.usual(h, candidates), Usage.minutes(h))
            }
            val kodi = async(Dispatchers.IO) { Kodi.latest(ctx) }
            val watching = async(Dispatchers.IO) { Watching.latest(ctx) }
            val u = used.await()
            val k = kodi.await()
            val w = watching.await()
            // Read last, to give the app you just left the longest to say where you stopped.
            val resumes = withContext(Dispatchers.Default) { PlaybackHistory.unnamed(ctx) }
            s.kodi = k
            showWatching(w)
            s.lastUsed = u.last
            s.resumes = resumes
            s.usual = u.usual
            s.useMinutes = u.minutes
            kodiAgain(u.history)
        }
    }

    /**
     * Kodi writes down where you stopped a moment after you leave it, which can be after the look
     * above. So when Kodi is what you've just left, it's read once more.
     */
    private fun kodiAgain(h: Usage.History?) {
        if (s.app(Kodi.PKG) == null) return
        val justLeft = h == null || h.sessions.lastOrNull()?.let { it.pkg == Kodi.PKG && System.currentTimeMillis() - it.end < 20_000 } == true
        if (!justLeft) return
        kodiJob?.cancel()
        kodiJob = lifecycleScope.launch {
            delay(2000)
            val k = withContext(Dispatchers.IO) { Kodi.latest(this@MainActivity) }
            val was = s.kodi
            if (k?.path != was?.path || k?.positionS != was?.positionS || k?.playedAt != was?.playedAt) s.kodi = k
        }
    }

    /** What you're partway through, by name, and each one's picture. */
    private suspend fun loadWatching() {
        val (items, positions) = withContext(Dispatchers.IO) {
            Watching.latest(this@MainActivity) to PlaybackHistory.unnamed(this@MainActivity)
        }
        showWatching(items)
        s.resumes = positions
    }

    private fun showWatching(items: List<Watching.Item>) {
        s.watching = if (Watching.hidden) emptyList() else items
        val current = s.watching.map { it.key }.toSet()
        s.thumbs.keys.filter { it.startsWith("t-w-session-") && it !in current }.forEach {
            s.thumbs.remove(it)
            s.hues.remove(it)
        }
        // How much is left of each show's season, and what's coming, from TMDB.
        lifecycleScope.launch(Dispatchers.IO) {
            val found = s.watching.mapNotNull { w ->
                // A media-session title can be a film or the episode name.
                // Don't replace it with the first similarly named TMDB show.
                if (w.id.startsWith("session-")) return@mapNotNull null
                Shows.refresh(this@MainActivity, w.title, w.season)?.let { w.title to it }
            }.toMap()
            if (found.isNotEmpty()) withContext(Dispatchers.Main) { s.shows = s.shows + found }
        }
        if (watchArtJob?.isActive == true) return
        watchArtJob = lifecycleScope.launch(Dispatchers.IO) {
            for (w in s.watching) {
                if (w.key in s.thumbs) continue
                val file = w.art?.let { url ->
                    Tmdb.fetch(this@MainActivity, url, "w-" + Integer.toHexString(url.hashCode()) + ".jpg")
                } ?: PlaybackHistory.picture(this@MainActivity, w)
                val art = file?.let(Tmdb::card) ?: continue
                withContext(Dispatchers.Main) {
                    if (s.watching.any { it.key == w.key }) {
                        s.hues[w.key] = Color(art.accent)
                        s.thumbs[w.key] = art.thumb
                    }
                }
            }
        }
    }

    /** Today's titles and their pictures. Everything is kept on the TV, so this usually does nothing. */
    /**
     * After you've said what you think of a title, the picks are learned again, once you've stopped
     * for a moment, so saying it about several in a row costs one go.
     */
    private fun relearnSoon() {
        relearnJob?.cancel()
        relearnJob = lifecycleScope.launch {
            delay(RELEARN_AFTER_MS)
            while (titlesJob?.isActive == true) delay(2_000)
            loadTitles(again = true)
        }
    }

    private fun loadTitles(again: Boolean = false) {
        if (!Tmdb.on || s.apps.isEmpty() || titlesJob?.isActive == true) return
        titlesJob = lifecycleScope.launch(Dispatchers.IO) {
            val ctx = this@MainActivity
            var items = Tmdb.cached(ctx)
            if (items.isEmpty() || Tmdb.stale(ctx)) items = Tmdb.refresh(ctx, s.shownApps.mapTo(HashSet()) { it.pkg }) ?: items
            // Art for the picks likely to be shown, the weather's included, then for the New and Trending after them.
            suspend fun art(pool: Picks.Pool?): List<Tmdb.Item> {
                val chosen = pool?.let { p ->
                    Picks.row(p, s.sky(), HomeState.MAX_CARDS + 2, s.skipCards(), { it.pkg !in s.hiddenApps && s.app(it.pkg) != null }, s.week(), s.less.keys).map { it.cand } +
                        listOf("storm", "snow", "night").mapNotNull { sky -> p.cands.firstOrNull { sky in it.skies && s.app(it.pkg) != null } }
                }.orEmpty().distinctBy { it.key }.map { it.item() }
                val mine = items.filter { s.allowFeed(it) && it.pkg !in s.hiddenApps && s.app(it.pkg) != null }
                val picks = chosen + Tmdb.pick(mine, s.useMinutes, s.skipCards(), HomeState.MAX_CARDS + 2)
                for (t in picks) {
                    val key = "t-${t.key}"
                    if (key in s.thumbs) continue
                    val art = Tmdb.art(ctx, t.backdrop)?.let(Tmdb::card) ?: continue
                    withContext(Dispatchers.Main) { s.hues[key] = Color(art.accent); s.thumbs[key] = art.thumb }
                }
                return picks
            }
            // What's been learned from watching: as kept at once, so the row is up straight away, then
            // learned again once a day, which can take a while.
            // New picks take the row only once their pictures are in, so it rearranges once rather than
            // filling with New and Trending first and changing again as each picture lands.
            suspend fun show(p: Picks.Pool?) {
                val shown = art(p)
                withContext(Dispatchers.Main) { s.pool = p }
                loadDetails(shown)
            }
            var pool = Picks.cached(ctx)
            withContext(Dispatchers.Main) { s.titles = items; if (s.pool == null) s.pool = pool }
            show(pool)
            if (again || pool == null || Picks.stale(ctx)) {
                val have = s.apps.mapTo(HashSet()) { it.pkg }
                pool = runCatching { Picks.refresh(ctx, items, have - s.hiddenApps, s.useMinutes, s.hiddenCards,
                    sky = s.sky(), week = s.week(), saved = s.saved.keys) }
                    .onFailure { android.util.Log.w("FireSkyPicks", "couldn't make picks", it) }.getOrNull() ?: pool
                show(pool)
            }
            withContext(Dispatchers.Main) {
                // Pictures of titles that have left the lists would otherwise be kept for as long as the app runs.
                val listed = (items.map { it.key } + pool?.cands.orEmpty().map { it.key }).mapTo(HashSet()) { "t-$it" }
                s.saved.keys.take(HomeState.MAX_CARDS).forEach { listed += "t-$it" }
                s.thumbs.keys.filter { it.startsWith("t-title:") && it !in listed }.forEach { s.thumbs.remove(it); s.hues.remove(it) }
            }
            // Once a day, and last: what TMDB's terms ask of anything kept for a long time.
            if (Prefs.chosen(UPKEEP_DAY) != Passed.today().toString()) {
                Prefs.set(UPKEEP_DAY, Passed.today().toString())
                Upkeep.sweep(ctx)
                val mine = withContext(Dispatchers.Main) { s.mine() }
                Upkeep.renew(ctx, mine) { key, now -> runOnUiThread { s.renewed(key, now) } }
            }
            // Wikidata turned some titles down. In a minute it answers again, and the cards find their links.
            if (Tmdb.owing && linksJob?.isActive != true) linksJob = lifecycleScope.launch(Dispatchers.IO) { delay(LINKS_AFTER_MS); Tmdb.askAgain() }
            val title = s.kodi?.title ?: return@launch
            val art = Tmdb.find(ctx, title)?.let { Tmdb.art(ctx, it) }?.let(Tmdb::card) ?: return@launch
            withContext(Dispatchers.Main) { s.hues["t-kodi"] = Color(art.accent); s.thumbs["t-kodi"] = art.thumb }
        }
    }

    /**
     * What each title's page will say, for the cards on show and the shows you're partway through.
     * What's already kept goes up first; anything missing or a week old is then asked for.
     */
    private suspend fun loadDetails(picks: List<Tmdb.Item>) {
        val ctx = this
        val want = (picks.map { it.movie to it.id } + s.watching.filter { it.season != null }.mapNotNull { s.shows[it.title] }.filter { it.id > 0 }.map { false to it.id }).distinct()
        suspend fun show(read: (Boolean, Int) -> Details.Info?) {
            val got = want.mapNotNull { (movie, id) -> read(movie, id) }.associateBy { it.key }
            withContext(Dispatchers.Main) {
                val kept = s.details.filterKeys { it in s.saved }
                s.details = kept + got
            }
        }
        show { movie, id -> Details.cached(ctx, Details.key(movie, id)) }
        show { movie, id -> Details.get(ctx, movie, id) }
        // Each title's lettering, fetched ahead so its page opens with it.
        withContext(Dispatchers.Main) { want.mapNotNull { (movie, id) -> s.details[Details.key(movie, id)]?.logo } }.forEach { Tmdb.fetch(ctx, LOGO_URL + it, logoName(it)) }
    }

    /** Lettering read recently, so going back to a page doesn't read it again. */
    private val logos = LogoCache()

    override fun cachedLogo(path: String) = logos[path]

    private fun logoName(path: String) = "logo-" + path.trimStart('/')

    /**
     * A title's lettering, kept clear so it sits on the picture. Lettering that's mostly dark would
     * vanish against the dark side of the page, so that keeps the name in type instead.
     */
    override suspend fun logo(path: String): ImageBitmap? = withContext(Dispatchers.IO) {
        when (val logo = logos[path]) {
            is Logo.Ready -> return@withContext logo.image
            Logo.Text -> return@withContext null
            Logo.Unloaded -> Unit
        }
        val file = Tmdb.fetch(this@MainActivity, LOGO_URL + path, logoName(path)) ?: return@withContext null
        val got = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
            ?.takeIf { Tmdb.light(it) }?.asImageBitmap()
        logos[path] = got
        got
    }

    /** The picture a title's page shows across the screen: TMDB's, at its full size. */
    override suspend fun art(c: Card): ImageBitmap? = withContext(Dispatchers.IO) {
        val path = s.backdrop(c) ?: Tmdb.find(this@MainActivity, c.title) ?: return@withContext null
        val art = if (Tmdb.on) Tmdb.art(this@MainActivity, path) else Tmdb.cachedArt(this@MainActivity, path.trimStart('/'))
        art?.let { f ->
            runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })?.asImageBitmap() }.getOrNull()
        }
    }

    /** Music started, changed or stopped: the idle screen's colours, and the row's card with its own picture. */
    private fun music(t: Music.Track?) {
        s.music = t; s.live?.music(t)
        if (t == null) { s.thumbs.remove(HomeState.MUSIC_CARD); return }
        lifecycleScope.launch {
            val font = runCatching { resources.getFont(R.font.outfit) }.getOrNull()
            val art = withContext(Dispatchers.Default) { runCatching { Music.card(t, font) }.getOrNull() }
            if (s.music === t && art != null) s.thumbs[HomeState.MUSIC_CARD] = art.asImageBitmap()
        }
    }

    private var realInputs = Hdmi.Inputs()
    private var previewInputs = false
    private val inputTrial = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            val list = i.getStringExtra("devices")
            val absent = i.getBooleanExtra("absent", false)
            previewInputs = absent || list != null
            s.hdmi = when {
                absent -> Hdmi.Inputs()
                list != null -> Hdmi.preview(list)
                else -> realInputs
            }
        }
    }

    /** DUMP-only scenarios. No invented history, playback URLs or brief dates are written. */
    private val briefTrial = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            if (i.getBooleanExtra("reset", false)) {
                s.brief = null
                s.shows = s.shows - TRIAL_SHOW
                lifecycleScope.launch { refresh(); ready(); s.home() }
                return
            }
            s.previewBrief(i)
            s.brief = Brief.now(this@MainActivity, s)
        }
    }

    /** Waking: the rise, and on the day's first wake or the first after sunset, the brief. */
    private fun woke() {
        s.woke()
        s.brief = runCatching { Brief.due(this, s, record = false) }.getOrNull()
        s.briefVisible = { brief ->
            Wake.whenConfirmed(main) { Brief.shown(this, s, brief) }
            s.briefVisible = null
        }
        if (s.brief?.weather == null && s.brief != null) HomeKey.note("brief up without the weather: the forecast is old")
    }

    /** A new forecast while the brief is up: it's made again with it, for the same moment. */
    private fun briefWeather() {
        val b = s.brief ?: return
        val at = Calendar.getInstance().apply { if (b.at > 0) timeInMillis = b.at }
        runCatching { Brief.now(this, s, at) }.getOrNull()?.let {
            if (b.weather == null && it.weather != null) HomeKey.note("brief: the weather came in")
            s.brief = it
        }
    }

    override fun trailer(c: Card, link: String) = leave(c, trailer = true) { TvLaunch.view(this, link, YOUTUBE) }

    /** Straight into the app: its own screen appears over this one as it starts. */
    private fun leave(c: Card, trailer: Boolean = false, go: () -> Boolean) {
        opened = s.tryLaunch(c, trailer, go)
        if (!opened) return
        // Some things, like switching input, may never take this screen away.
        lifecycleScope.launch {
            delay(6000)
            if (!away) opened = false
        }
    }

    override fun open(c: Card) {
        when (c.kind) {
            Kind.KODI, Kind.TITLE, Kind.RESUME, Kind.APP, Kind.USUAL, Kind.PS5, Kind.HDMI ->
                if (previewInputs && c.port > 0) s.toast = "Test · " + c.label
                else leave(c) { TvLaunch.open(this, s, c) }
            Kind.SETTINGS -> if (!HomeKey.openSettings(this)) s.toast = "Couldn't open settings"
            Kind.ALL -> s.allApps = true
            Kind.WEATHER -> s.panel = true
            Kind.PHONE -> s.openPhones()
            Kind.SETUP -> if (s.tv.repair) repairHome() else s.guide = true
            Kind.UPDATE -> update()
        }
    }

    override fun changed(key: String) {
        when (key) {
            Prefs.PLACE -> s.live?.place()
            // Each set of units keeps its own forecast, so this one is fetched if it isn't there.
            Prefs.TEMPERATURE, Prefs.WIND -> {
                s.wx = Weather.cached(this)
                lifecycleScope.launch { withContext(Dispatchers.IO) { Weather.fetch(this@MainActivity) }?.let { s.wx = it } }
            }
            Prefs.REGION, Prefs.TMDB -> {
                titlesJob?.cancel()
                Tmdb.forget(this)
                Details.forget(this)
                s.titles = emptyList()
                s.details = emptyMap()
                loadTitles()
            }
        }
    }

    override fun phone(open: Boolean) {
        phonePage?.stop()
        phonePage = null
        if (!open) { s.phoneUrl = null; return }
        val p = Phone(hasKey = { Tmdb.on }) { key ->
            Prefs.set(Prefs.TMDB, key ?: "")
            runOnUiThread {
                phone(false)
                s.settingsTick++
                s.toast = if (key == null) "New and Trending are off" else "New and Trending are on"
                changed(Prefs.TMDB)
            }
        }
        phonePage = p
        s.phoneUrl = p.start() ?: ""
    }

    override fun update() {
        s.update?.let { r ->
            if (!Updater.install(this, r)) s.toast = "Couldn't start the update"
            return
        }
        if (!BuildConfig.RELEASE) { s.toast = "A build of your own doesn't update itself"; return }
        s.toast = "Looking for an update…"
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { Updater.check(this@MainActivity, now = true) }
            s.update = r
            s.toast = if (r != null) "FireSky ${r.version} is ready" else "FireSky is up to date"
        }
    }

    override fun checkTv() {
        s.tv = TvCheck.of(this)
        s.homeReady = s.tv.home
    }

    override fun repairHome() {
        val done = Repair.home(this)
        checkTv()
        s.toast = if (done) "The Home button opens FireSky again" else "Fire TV didn't allow that. The setup from a computer can do it"
    }

    override fun system(action: String) {
        if (!HomeKey.openSystem(this, action)) s.toast = "Couldn't open that screen"
    }

    override fun amazonHome() {
        if (!HomeKey.openAmazonHome(this)) s.toast = "Couldn't open Amazon home"
    }


    private companion object {
        /** Where a title's lettering is read from, at a size that stays sharp on the TV. */
        const val LOGO_URL = "https://image.tmdb.org/t/p/w500"
        /** Room around the clock for its glow and the weather chip growing when selected. */
        const val PAD = 24
        const val RESUME_GRACE_MS = 2000L
        const val UPKEEP_DAY = "upkeep.day"
        const val UPKEEP_AFTER_MS = 90_000L
        const val SETTLE_FRAMES = 6
        /** How long after the last thing you said about a title the picks are learned again. */
        const val RELEARN_AFTER_MS = 20_000L
        private const val LINKS_AFTER_MS = 65_000L
        /** Seconds before asking for the weather again, after each try in a row that got nothing. */
        val RETRY_S = longArrayOf(3, 3, 5, 5, 10, 10, 20, 30)
    }
}
