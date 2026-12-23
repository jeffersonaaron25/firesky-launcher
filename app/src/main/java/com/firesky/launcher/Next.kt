package com.firesky.launcher

import android.view.KeyEvent

/** Ignore app-only resume cards, unstarted episodes, finished titles and hidden choices. */
internal fun HomeState.inProgress(c: Card): Boolean {
    val pkg = c.pkg ?: return false
    if (!c.continuing || !c.hasTitle || c.title.isBlank() || pkg in hiddenApps || pkg in hidden || app(pkg) == null) return false
    if (c.kind == Kind.KODI) return kodi?.let { it.positionS > 0 && (it.totalS <= 0 || it.positionS < it.totalS) } == true
    return watchingFor(c)?.let { it.progressMs > 0 && (it.durationMs <= 0 || it.progressMs < it.durationMs) } == true
}

// Keep the launch identity independent of artwork, the forecast and elapsed minutes.
internal class NextAction(val label: String, val card: Card? = null, link: String? = null, episode: String? = null) {
    val identity = listOf(label, card?.key, card?.pkg, card?.hideId, card?.title, link, episode)
}

internal fun HomeState.nextAction(first: Card? = tonight().firstOrNull()): NextAction {
    val home = NextAction("Go to home")
    if (!choosing) return home
    val c = first ?: return home
    // A console that says it's on leads Home already, so the brief offers the same.
    if ((c.kind == Kind.PS5 || c.kind == Kind.HDMI) && c.on == true) return NextAction("Switch to ${c.title}", c)
    val service = app(c.pkg)?.label ?: return home
    if (c.kind == Kind.USUAL && usual?.strong == true && usual?.pkg == c.pkg) return NextAction("Open $service", c)
    if (!inProgress(c)) return home
    val play = playback(c)
    val w = watchingFor(c)
    val label = when {
        play.link == null -> "Open $service"
        play.link == w?.page -> "View ${c.title} on $service"
        else -> "Resume ${c.title}"
    }
    return NextAction(label, c, play.link, w?.let { "${it.season}/${it.episode}" })
}

/** Arm only a new, short OK after a frame with this exact action. Use the remote's original
 * down time, never the time at which a queued key happens to reach Compose. */
internal class BriefPress {
    private var visible: List<String?>? = null
    private var since = 0L
    private var down = -1L
    private var code = -1

    fun clear() { visible = null; down = -1 }
    fun shown(action: NextAction, now: Long) {
        clear()
        visible = action.identity
        since = now
    }

    fun key(e: KeyEvent, action: NextAction): Card? {
        val armed = down
        down = -1
        if (action.identity != visible || e.downTime <= since || e.repeatCount != 0 || e.isLongPress || e.isCanceled) return null
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Unit
            else -> return null
        }
        if (e.action == KeyEvent.ACTION_DOWN) {
            down = e.downTime
            code = e.keyCode
        } else if (e.action == KeyEvent.ACTION_UP && code == e.keyCode && e.downTime == armed &&
            e.eventTime - armed in 0L until 520L) return action.card
        return null
    }
}

internal const val TRIAL_SHOW = "Harbour Lights"

/** A synthetic episode has no playback token. OK can only open the named installed app. */
internal fun HomeState.previewBrief(i: android.content.Intent) {
    woke()
    choosing = true
    briefVisible = null
    resume = null
    kodi = null
    usual = i.getStringExtra("habit")?.let { Usage.Usual(it, "Most evenings", !i.getBooleanExtra("weak", false)) }
    val episode = i.getBooleanExtra("episode", false)
    val pkg = i.getStringExtra("title")
    watching = if (pkg == null) emptyList() else listOf(
        Watching.Item(pkg, "brief-test", TRIAL_SHOW, 2, 4, null, null, 0, null,
            12 * 60_000L, 42 * 60_000L, System.currentTimeMillis()))
    val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    shows = if (episode && pkg != null) shows + (TRIAL_SHOW to Shows.Info(-114, emptyMap(), null, Shows.Ep(2, 5, today, 31)))
        else shows - TRIAL_SHOW
}
