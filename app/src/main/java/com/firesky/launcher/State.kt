package com.firesky.launcher

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.roundToInt

enum class Kind { APP, RESUME, KODI, USUAL, TITLE, PS5, HDMI, SETTINGS, ALL, WEATHER, PHONE, SETUP, UPDATE }

/**
 * Anything you can select: a dock tile, a Tonight card or the weather. The hero shows its label, title and meta.
 * Two cards that say the same thing are equal, so a row that hasn't changed isn't drawn again.
 */
data class Card(
    val key: String,
    val kind: Kind,
    val pkg: String?,
    val label: String,
    val title: String,
    val meta: String,
    val hue: Color,
    val progress: Float? = null,
    val on: Boolean? = null,
    val port: Int = 0,
    /** Which tile this is in the dock, or null for a Tonight card. */
    val dockId: String? = null,
    /** What to remember when this card is hidden. */
    val hideId: String? = null,
    val link: String? = null,
    /** A second, quieter line under the meta: what's left of the season, what's coming. */
    val sub: String = "",
    /** Short points shown under the title in place of the meta: what an update brings. */
    val notes: List<String> = emptyList(),
    /** Why a pick is in the row: "Shot by Roger Deakins, as was Sicario, which you finished". */
    val why: String = "",
    val saved: Boolean = false,
    val unstartedEpisode: Boolean = false,
    val reasonId: String = "",
    val subject: String = "",
    /** A new playback report gets another chance even if the previous position rested. */
    val progressId: String? = null,
)

/** Two quick choices and the first suggestion. More still holds the other titles. */
internal fun List<Card>.atHome(): List<Card> {
    var choices = 0
    for ((i, card) in withIndex()) {
        if ((card.continuing || card.kind == Kind.USUAL) && ++choices > 2) return subList(0, i)
        if (card.hideId?.startsWith("title:") == true) return subList(0, i + 1)
    }
    return this
}

/** The music card also uses RESUME, but its media keys belong to the music app. */
internal val Card.continuing get() = (kind == Kind.RESUME || kind == Kind.KODI) && key != HomeState.MUSIC_CARD

/** A bare Resume knows only the app. Every named title can show Info, even offline. */
internal val Card.hasTitle get() = kind == Kind.TITLE || (continuing && !key.startsWith("t-resume"))

/**
 * The best link the service offers right now, and the title page if it has one.
 * [plays] is for a link that starts playback rather than showing a page, like a file handed to Kodi.
 */
internal class Playback(
    val link: String?, private val page: String?, private val inProgress: Boolean, private val plays: Boolean = false,
) {
    val opensPage get() = link != null && link == page

    fun label(app: String) = when {
        link == null -> "Open $app"
        inProgress && link != page -> "Resume on $app"
        plays -> "Play on $app"
        else -> "View on $app"
    }

    // A provider can decline even a fresh link. Try the title before falling back to the app.
    fun open(view: (String) -> Boolean, launch: () -> Boolean): Boolean =
        (link != null && view(link)) || (page != null && page != link && view(page)) || launch()
}

enum class MenuAct(val label: String) {
    SKIP_TONIGHT("Skip tonight"),
    MOVE("Move"), HIDE("Hide"), HIDE_CARD("Hide this"), RESET("Reset the dock"), AMAZON("Amazon home"), FIRESKY("FireSky settings"),
    ADD_DOCK("Add to dock"), UNDOCK("Remove from dock"), HIDE_APP("Hide from All apps"),
    NOT_INTERESTED("Not interested")
}

class TileMenu(val card: Card, val items: List<MenuAct>)

/** Where the clock and weather sit on screen. */
const val STATUS = "status"

/** Where trailers play. */
const val YOUTUBE = "com.amazon.firetv.youtube"

private val INPUT_HUE = Color(0xFF1F58D6)
private val GREY = Color(0xFF4A5060)
private val SKY = Color(0xFF3A6EA5)

class HomeState {
    var apps by mutableStateOf<List<AppEntry>>(emptyList())
    var lastUsed by mutableStateOf<Map<String, Usage.LastUse>>(emptyMap())
    var resumes by mutableStateOf<List<Resume.Info>>(emptyList())
    var resume: Resume.Info?
        get() = resumes.firstOrNull()
        set(value) { resumes = listOfNotNull(value) }
    var usual by mutableStateOf<Usage.Usual?>(null)
    var kodi by mutableStateOf<Kodi.Item?>(null)
    /** What apps say you're partway through, by name, newest first. */
    var watching by mutableStateOf<List<Watching.Item>>(emptyList())
    /** What TMDB knows about each show being watched, by title. */
    var shows by mutableStateOf<Map<String, Shows.Info>>(emptyMap())
    var hdmi by mutableStateOf(Hdmi.Inputs())
    var wx by mutableStateOf<Weather.Wx?>(null)
    private var idleNow by mutableStateOf(false)
    /** The idle screen is up. */
    var idle: Boolean
        get() = idleNow
        set(v) { if (idleNow && !v) idleEnded = SystemClock.uptimeMillis(); idleNow = v }
    /** When the idle screen last gave way to the home screen, which takes a second to come back. */
    private var idleEnded = 0L
    /** Called just before the idle screen comes up, while the home screen is still all there. */
    var beforeIdle: (() -> Unit)? = null
    /** Music playing on the TV: the idle screen shows it and takes its colours. */
    var music by mutableStateOf<Music.Track?>(null)
    var allApps by mutableStateOf(false)
    var toast by mutableStateOf<String?>(null)
    var homeTick by mutableIntStateOf(0)
    @Volatile var lastInput = SystemClock.uptimeMillis()
    /** Whether the home screen is what's on the TV. The idle timer only counts while it is. */
    @Volatile var shown = false
    /** Counts each return to the home screen, so the clock and anything timed are right the moment you're back. */
    var backTick by mutableIntStateOf(0)
    /** Until then OK and Play are ignored: an app is opening, and a second press would open it again. */
    @Volatile var openingUntil = 0L
    val launchPending get() = SystemClock.uptimeMillis() < openingUntil
    /** A Play release can only launch the title that had the press. */
    internal var playDown: Card? = null

    var panel by mutableStateOf(false)
    /** The day's brief, while it's up in place of the cards on the first wake of the day. */
    internal var briefVisible: ((Brief.Text) -> Unit)? = null
    internal var choosing by mutableStateOf(true)
    internal val briefPress = BriefPress()
    var brief by mutableStateOf<Brief.Text?>(null)
    /** A title's own page, when one is open. */
    var detail by mutableStateOf<Detail?>(null)
    /** What TMDB says about the titles on show, by [Details.key]. */
    private var known by mutableStateOf<Map<String, Details.Info>>(emptyMap())
    var details: Map<String, Details.Info>
        get() = known
        set(value) {
            known = value
            // Saving while info loads must work offline after the next restart too.
            if (saved.isEmpty()) return
            val updated = saved.mapValues { (id, title) ->
                val minutes = value[id]?.minutes ?: 0
                if (minutes > 0 && minutes != title.minutes) title.copy(minutes = minutes) else title
            }
            if (updated != saved) keepSaved(updated)
        }
    /** FireSky's own settings, the page of them that's open, and the line selected in it. */
    var settings by mutableStateOf(false)
    var settingsPage by mutableStateOf(SettingsPage.MAIN)
        private set
    var settingsIndex by mutableIntStateOf(0)
    private var mainIndex = 0
    var credits by mutableStateOf(false)
    /** What Fire TV allows FireSky, looked at on coming home and when the settings open. */
    var tv by mutableStateOf(TvCheck())

    fun openSettings(page: SettingsPage, act: Actions) {
        if (page == SettingsPage.MAIN) mainIndex = 0 else if (settingsPage == SettingsPage.MAIN) mainIndex = settingsIndex
        settingsPage = page
        settingsIndex = 0
        settings = true
        if (page == SettingsPage.MAIN || page == SettingsPage.CHECK) act.checkTv()
    }

    /** Back: from a page to the line that opened it, and from there to Home. */
    fun leaveSettingsPage() {
        if (settingsPage == SettingsPage.MAIN) return closeSettings()
        settingsPage = SettingsPage.MAIN
        settingsIndex = mainIndex
    }

    fun closeSettings() {
        settings = false
        credits = false
    }

    /** Bumped when a setting changes, so whatever shows it is drawn again. */
    var settingsTick by mutableIntStateOf(0)
    /** The phone panel is up, over FireSky's settings or straight over Home. */
    var managingPhones by mutableStateOf(false)
    fun openPhones() {
        managingPhones = true
        Phones.hub?.show()
    }
    fun closePhones() {
        if (managingPhones) Phones.hub?.hide()
        managingPhones = false
    }

    /** The phone page's address while its QR code is up ("" if it couldn't start). */
    var phoneUrl by mutableStateOf<String?>(null)
    /** The steps for the one-time setup from a computer. */
    var guide by mutableStateOf(false)
    /** The remote guide is independent of the one-time Home button setup above. */
    var quickGuide by mutableStateOf(false)
    var offerGuide by mutableStateOf(false)
        private set
    /** Whether Home opens FireSky. Fire TV allows it only after a one-time step from a computer. */
    var homeReady by mutableStateOf(true)
    /** Still filling in after a fresh start: the rows hold soft placeholders for what's on its way. */
    var loading by mutableStateOf(true)
    /** How many apps the dock and cards the row had when last filled in, so the placeholders match. */
    val expectDock get() = Prefs.chosen(SEEN_DOCK).toIntOrNull()?.coerceIn(1, 12) ?: 7
    val expectCards get() = Prefs.chosen(SEEN_CARDS).toIntOrNull()?.coerceIn(0, MAX_CARDS) ?: 2

    /** The first load has finished, though cards may still be waiting for their pictures. */
    var loadDone = false
        private set

    /**
     * Everything has come in: once the row has as many cards as last time, or [force]d after a while,
     * the placeholders go, and what was there is remembered for next time.
     */
    fun loaded(force: Boolean = false) {
        if (!loading) return
        loadDone = true
        val count = tonight().atHome().size
        if (!force && count < expectCards) return
        loading = false
        dock().count { it.kind == Kind.APP }.takeIf { it > 0 }?.let { Prefs.set(SEEN_DOCK, it.toString()) }
        Prefs.set(SEEN_CARDS, count.toString())
    }
    /** A newer release, downloaded and waiting for you to say install. */
    var update by mutableStateOf<Updater.Ready?>(null)
    var menu by mutableStateOf<TileMenu?>(null)
    var menuIndex by mutableIntStateOf(0)
    /** The press that opened the menu is still down; its release mustn't pick anything. */
    var menuArmed = false
    var moving by mutableStateOf<String?>(null)
    var wakeTick by mutableIntStateOf(0)
    var focusKey by mutableStateOf<String?>(null)
    var focusTick by mutableIntStateOf(0)
    var liveOk by mutableStateOf(true)
    /** You've moved since coming home, so focus should stay on your choice as the row fills in. */
    var moved = false
    var live by mutableStateOf<LiveView?>(null)
    /** A new frame of the backdrop has reached the screen. */
    var drawn: () -> Unit = {}
    /** The wake-up rise has started drawing. */
    var risen: () -> Unit = {}
    val rects = HashMap<String, Rect>()

    var titles by mutableStateOf<List<Tmdb.Item>>(emptyList())
    // All loaded copies (including a service-only Home) share these three snapshots.
    // Reads and edits run on the main thread, so a later full-set write cannot undo a phone edit.
    private var library = Library()
    internal val saved get() = library.saved
    internal val less get() = library.less
    internal var warmPicks: () -> Unit = {}

    internal fun setReason(id: String, subject: String, reduce: Boolean) {
        library.less = if (reduce) less + (id to subject) else less - id
        layout?.less = less
        warmPicks()
    }

    internal fun allowFeed(t: Tmdb.Item) = (if (t.isNew) "new" else "trending") !in less
    /** What's been learned from watching, and the titles picks are made from. */
    var pool by mutableStateOf<Picks.Pool?>(null)
    /** A pretend sky for trying the weather's pick out over adb; "none" for no story. */
    var skyTest by mutableStateOf<String?>(null)
    var useMinutes by mutableStateOf<Map<String, Double>>(emptyMap())
    val thumbs = mutableStateMapOf<String, ImageBitmap>()
    /** The colour each card's art gives the backdrop. */
    val hues = mutableStateMapOf<String, Color>()

    private var layout: Layout? = null
    var order by mutableStateOf<List<String>>(emptyList())
    var hidden by mutableStateOf<Set<String>>(emptySet())
    var hiddenCards: Set<String>
        get() = library.hidden
        set(value) { library.hidden = value }
    private var skipped by mutableStateOf(emptySet<String>())
    private var skippedOn by mutableLongStateOf(-1L)
    private var undoPick: String? = null
    private var undoKey: String? = null
    val canUndo get() = undoPick != null && toast == UNDO && skippedOn == Passed.today()
    private val skippedToday get() = if (skipped.isNotEmpty() && skippedOn == Passed.today()) skipped else emptySet()
    /** Titles you've said you've seen elsewhere: never offered again. */
    var saidCards: Set<String>
        get() = library.rated
        set(value) { library.rated = value }
    /** Learns the picks again soon, after you've said what you think of one. */
    var relearn: () -> Unit = {}
    /** Apps you added to the dock from All apps, and apps you hid from All apps altogether. */
    var added by mutableStateOf<Set<String>>(emptySet())
    var hiddenApps by mutableStateOf<Set<String>>(emptySet())
    val edited get() = order.isNotEmpty() || hidden.isNotEmpty() || added.isNotEmpty()

    fun load(ctx: Context) {
        val l = Layout(ctx)
        layout = l
        library = l.library(ctx)
        offerGuide = !l.guideHidden
        order = l.order; hidden = l.hidden; added = l.added; hiddenApps = l.apps
        skippedOn = l.skippedOn
        skipped = if (skippedOn == Passed.today()) l.skipped else emptySet()
    }

    /** Both Done and an explicit dismissal retire the invitation, including after an update. */
    fun dismissGuide() {
        quickGuide = false
        offerGuide = false
        layout?.guideHidden = true
    }

    /** What All apps lists: everything but what you've hidden. */
    val shownApps get() = apps.filter { it.pkg !in hiddenApps }

    /** An app's tile in All apps. Its key is its own, apart from the same app's dock tile. */
    fun allCard(a: AppEntry) = appCard(a).copy(key = "all-${a.pkg}")

    fun addToDock(pkg: String) {
        hidden = hidden - pkg; added = added + pkg
        layout?.hidden = hidden; layout?.added = added
        // In before the inputs, Settings and All apps tiles, which stay at the end.
        val ids = dock().mapNotNull { it.dockId }.filter { it != pkg }.toMutableList()
        val at = ids.indexOfFirst { it == "ps5" || it.startsWith("hdmi-") || it == "settings" || it == "all" }.let { if (it < 0) ids.size else it }
        ids.add(at, pkg)
        order = ids + order.filter { it !in ids }
        layout?.order = order
        toast = "${app(pkg)?.label ?: "It"} is in the dock"
    }

    fun hideApp(pkg: String) {
        hiddenApps = hiddenApps + pkg
        layout?.apps = hiddenApps
        toast = "${app(pkg)?.label ?: "It"} hidden. FireSky settings can show it again"
    }

    /** Something you've hidden: an app, an input in the dock, or a card in the row. */
    class HiddenItem(val id: String, val name: String, val what: String, internal val kind: Kind)

    /** Each thing that's hidden, by name, so one can come back without the rest. */
    fun hiddenItems(): List<HiddenItem> {
        val apps = hiddenApps.mapNotNull { pkg -> app(pkg)?.let { HiddenItem(pkg, it.label, "App", Kind.APP) } }
        val ports = hidden.mapNotNull { id -> id.removePrefix("hdmi-").takeIf { it != id }?.toIntOrNull()?.let { port ->
            HiddenItem(id, hdmi.devices.firstOrNull { it.port == port }?.name ?: "HDMI $port", "Input", Kind.HDMI)
        } }
        val cards = hiddenCards.mapNotNull { id ->
            val kind = id.substringBefore(':')
            val what = when (kind) {
                "title" -> "Not interested"; "usual" -> "Usually now"; "new" -> "New episode"; "watch", "kodi" -> "Continue"
                // A bare position is gone by itself within hours.
                else -> return@mapNotNull null
            }
            val name = (if (kind == "usual") app(id.substringAfter(':'))?.label ?: return@mapNotNull null else hiddenName(id) ?: details[id]?.title)
            HiddenItem(id, name ?: if (kind == "title") "A film or show" else "An unfinished title", what, Kind.TITLE)
        }
        return listOf(ports, apps, cards).flatMap { l -> l.sortedBy { it.name.lowercase() } }
    }

    fun bringBack(h: HiddenItem) {
        when (h.kind) {
            Kind.APP -> { hiddenApps = hiddenApps - h.id; layout?.apps = hiddenApps }
            Kind.HDMI -> { hidden = hidden - h.id; layout?.hidden = hidden }
            else -> { setHidden(h.id, "", false); if (h.id.startsWith("title:")) relearn() }
        }
        settingsIndex = settingsIndex.coerceIn(0, hiddenItems().size)
        toast = "${h.name} is back"
    }

    fun app(pkg: String?) = apps.firstOrNull { it.pkg == pkg }
    /** Keep the original PlayStation id and all existing saved positions. Other inputs
     * keep their place by port even when the device label changes. */
    private fun inputs(): List<Card> {
        var havePs = false
        return hdmi.tiles().map { d ->
            val id = if (d.playStation && !havePs) { havePs = true; "ps5" } else "hdmi-${d.port}"
            val kind = if (d.playStation) Kind.PS5 else Kind.HDMI
            val power = when (d.on) { true -> "On"; false -> "Standby"; null -> "" }
            Card("d-$id", kind, null, "HDMI ${d.port}", d.name, power, INPUT_HUE, on = d.on, port = d.port, dockId = id)
        }
    }

    fun appCard(a: AppEntry) = Card("a-${a.pkg}", Kind.APP, a.pkg, "", a.label, Fmt.used(lastUsed[a.pkg]), a.hue, dockId = a.pkg)

    /** The card for the music playing, if any. */
    fun musicCard(): Card? = music?.let { t ->
        app(t.pkg)?.let { a -> Card(MUSIC_CARD, Kind.RESUME, a.pkg, "Now playing", t.title, t.artist.ifEmpty { a.label }, Color(t.colours[0]), sub = a.label) }
    }

    /** The music on its own, as the idle screen shows it, straight away: from its card. */
    fun listen() = goIdle()

    fun goIdle() {
        closePhones()
        if (idle) return
        endUndo()
        beforeIdle?.invoke()
        idle = true
        brief = null
    }

    /** The idle screen is up, or the home screen is still coming back from it. */
    fun nearIdle(now: Long = SystemClock.uptimeMillis()) = idle || now - idleEnded < IDLE_LEAVE_MS

    fun wxCard(): Card? = wx?.let { w ->
        Card(WX, Kind.WEATHER, null, "Now", w.condition, "Feels ${w.feels}° · Wind ${w.wind} ${Prefs.windUnit}", SKY)
    }

    /** The phone beside the weather. Only where a phone can connect: the Home button service answers it. */
    fun phoneCard(): Card? = Phones.hub?.let { h ->
        val n = h.paired.size
        val title = h.using?.let { "$it connected" } ?: when (n) { 0 -> "Connect your phone"; 1 -> "1 phone paired"; else -> "$n phones paired" }
        Card(PHONE, Kind.PHONE, null, "Phone", title,
            if (n == 0) "Search, type and open apps from your phone" else "Press OK to add or remove a phone", SKY, on = h.using != null)
    }

    /** The corner, left to right, where the remote can go. */
    fun corner() = listOfNotNull(phoneCard(), wxCard())

    /** Keep the service and its picture together, even for a title offered by two apps. */
    internal fun backdrop(c: Card): String? =
        titles.firstOrNull { it.key == c.hideId && it.pkg == c.pkg }?.backdrop
            ?: pool?.cands?.firstOrNull { it.key == c.hideId && it.pkg == c.pkg }?.backdrop
            ?: saved[c.hideId]?.backdrop

    internal fun toggleSaved(c: Card) {
        val id = c.hideId?.takeIf { it.startsWith("title:") } ?: return
        val pkg = c.pkg ?: return
        if (id in saved) {
            unsave(id)
            return
        }
        val title = SavedTitle(id, c.title, pkg, c.link, backdrop(c), details[id]?.minutes ?: 0, Passed.today())
        saveTitle(title)
    }

    internal fun saveTitle(title: SavedTitle) {
        if (title.key in saved) return
        keepSaved(mapOf(title.key to title) + saved)
        Passed.opened(title.key)
        relearn()
    }

    internal fun unsave(id: String) {
        if (id in saved) {
            keepSaved(saved - id)
            relearn()
        }
    }

    private fun keepSaved(titles: Map<String, SavedTitle>) {
        library.saved = titles
        layout?.saved = titles
    }

    /** Keep one featured suggestion. Right reveals saved titles before the rest of discovery. */
    fun tonight(
        limit: Int = MAX_CARDS,
        hasArt: (String) -> Boolean = { "t-$it" in thumbs },
    ): List<Card> {
        settingsTick
        val out = mutableListOf<Card>()
        // Until Home opens FireSky, the first thing here says how.
        if (!homeReady) out += if (tv.repair) Card("t-setup", Kind.SETUP, null, "Home button", "Restore Home", "Press OK to make the Home button open FireSky again", SKY)
            else Card("t-setup", Kind.SETUP, null, "Finish setting up", "Finish setup", "Make the Home button open FireSky", SKY)
        // What it brings shows while the card is selected; a release without notes just says it's ready.
        update?.let {
            out += if (it.notes.isEmpty()) Card("t-update", Kind.UPDATE, null, "Update", "FireSky ${it.version}", "Ready to install · OK to update", SKY)
            else Card("t-update", Kind.UPDATE, null, "Update · OK to install", "FireSky ${it.version}", "", SKY, notes = it.notes)
        }
        // Music playing on the TV comes first: its cover, the song and who it's by. OK shows it on its own.
        musicCard()?.let { out += it }
        inputs().filter { it.on == true && it.dockId !in hidden }.forEach {
            out += it.copy(key = "t-${it.dockId}", dockId = null)
        }
        val k = kodi
        val now = System.currentTimeMillis()
        // Kodi's own record knows the title; it replaces a bare Kodi resume.
        val kodiCard = k?.let { app(Kodi.PKG) }?.let { a ->
            val left = ((k.totalS - k.positionS) * 1000).toLong()
            Card("t-kodi", Kind.KODI, a.pkg, "Continue", k.title, Fmt.carryOn(now, left).orEmpty(),
                hues["t-kodi"] ?: a.hue, progress = k.progress, hideId = "kodi:${k.path}", link = k.path)
        }
        val named = watching.mapNotNull { w ->
            app(w.pkg)?.let { a ->
                // When it ends if you carry on now, and, from TMDB, what's left of the season and what's coming.
                val left = if (w.durationMs > 0) w.durationMs - w.progressMs else 0L
                val meta = listOfNotNull(w.meta.ifEmpty { null }, if (left > 60_000) Shows.endsAt(now, left) else null)
                    .joinToString(" · ")
                val info = shows[w.title]
                val name = info?.name?.ifBlank { null } ?: w.title
                val sub = if (info != null && w.season != null && w.episode != null) listOfNotNull(Shows.rest(info, w.season, w.episode), Shows.coming(info, w.season)).joinToString(" · ") else ""
                w to Card(w.key, Kind.RESUME, a.pkg, "Continue", name, meta, hues[w.key] ?: a.hue, progress = w.progress, hideId = "watch:${w.pkg}:${w.id}", sub = sub,
                    unstartedEpisode = w.season != null && w.episode != null && w.progressMs <= 0)
            }
        }
        // A new episode or season of something you watch, out in the last couple of days.
        val fresh = watching.mapNotNull { w ->
            val info = shows[w.title] ?: return@mapNotNull null
            val e = Shows.fresh(info, w.season, w.episode) ?: return@mapNotNull null
            app(w.pkg)?.let { a ->
                Card("t-new-${info.id}", Kind.TITLE, a.pkg, if (e.episode <= 1) "New season" else "New episode", info.name.ifBlank { w.title },
                    "S${e.season} E${e.episode} · out ${if (e.date == java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))) "today" else "now"}",
                    hues[w.key] ?: a.hue, hideId = "new:${info.id}:${e.season}:${e.episode}", link = w.page,
                    unstartedEpisode = true)
            }
        }
        // A bare resume only knows the app. The app's own named one replaces it, unless the bare one
        // is clearly newer, which means the app hasn't caught up yet.
        val bare = resumes.mapIndexedNotNull { index, r ->
            r.takeIf { !(it.pkg == Kodi.PKG && kodiCard != null) }
            ?.takeIf { named.none { (w, _) -> w.pkg == r.pkg && w.watchedAt > r.savedAt - CAUGHT_UP_MS } }
            ?.let { app(it.pkg) }?.let { a ->
                val meta = Fmt.carryOn(now, r.durationMs - r.positionMs) ?: Fmt.position(r.positionMs)
                Card(if (index == 0) "t-resume" else "t-resume-${a.pkg}", Kind.RESUME, a.pkg, "Resume", a.label, meta, a.hue, progress = r.progress, hideId = "resume:${a.pkg}:${r.savedAt}")
            }?.let { it to r.savedAt }
        }
        val going = (listOfNotNull(kodiCard?.let { it to k.playedAt }) + bare +
            named.map { (w, c) -> c to w.watchedAt }).filter { it.first.pkg !in hiddenApps }
        val day = Passed.today()
        val recent = going.sortedByDescending { it.second }.mapNotNull { (card, at) ->
            if (card.hideId in hiddenCards || card.hideId in skippedToday) return@mapNotNull null
            if (card.unstartedEpisode) return@mapNotNull card
            val id = "${Passed.PROGRESS}${card.hideId}:$at"
            if (Passed.ignored(id, day) >= Passed.DAYS) null else card.copy(progressId = id)
        }.sortedBy { Passed.ignored(it.progressId, day) >= 2 }
        val habit = usual?.takeIf { it.pkg !in hiddenApps && it.pkg !in hidden && "usual:${it.pkg}" !in hiddenCards }
        val usualCard = habit?.let { u -> app(u.pkg)?.let { a ->
            Card("t-usual", Kind.USUAL, a.pkg, "Usually now", a.label, u.whenText, a.hue, hideId = "usual:${a.pkg}")
        } }
        val strong = usualCard?.takeIf { habit.strong }
        val active = recent.filter { Passed.ignored(it.progressId, day) < 2 }
        val started = active.filter { inProgress(it) }
        val first = started.firstOrNull { it.pkg == strong?.pkg } ?: strong ?: started.firstOrNull()
            ?: active.firstOrNull()
        if (first != null) {
            val update = out.firstOrNull { it.kind == Kind.UPDATE && (first === strong || first in started) }?.also(out::remove)
            out += first
            update?.let { out += it }
        }
        // A familiar alternative can take the second spot even with a film in progress.
        // A weaker habit never auto-starts, and a service isn't offered twice.
        val alternative = usualCard?.takeIf { it.pkg != first?.pkg && going.none { pair -> pair.first.pkg == it.pkg } }
        val rest = recent.filterNot { it === first || (!it.hasTitle && it.pkg == strong?.pkg) }
        val second = alternative ?: rest.firstOrNull { it.pkg != first?.pkg && it in active } ?: rest.firstOrNull { it in active }
        if (second != null) out += second
        out += fresh.distinctBy { it.key }
        val overflow = rest.filterNot { it === second }
        val mine = out.filter { it.hideId == null || it.hideId !in hiddenCards }
        val room = (limit - mine.size).coerceAtLeast(0)
        // Picks from what you watch fill the room first, each with its reason; the day's New and
        // Trending fill whatever is left, as before anything has been learned.
        // A show in Continue or New episode doesn't need a second introduction as a pick.
        val onScreen = (mine + overflow).mapNotNullTo(HashSet()) { detailKey(it) }
        val unavailable = hiddenCards + saidCards + onScreen + skippedToday
        val bookmarks = savedCards(unavailable, now)
        val gone = if (saved.isEmpty()) unavailable else unavailable + (saved.keys - bookmarks.keys)
        val skip = gone + Passed.resting()
        val chosen = pool?.let { p -> Picks.row(p, sky(), room, skip, { it.pkg !in hiddenApps && app(it.pkg) != null && hasArt(it.key) }, week(), less.keys) }.orEmpty()
        val picked = chosen.map { p ->
            val a = app(p.cand.pkg)!!
            Card("t-${p.cand.key}", Kind.TITLE, p.cand.pkg, p.tag, p.cand.title, "", hues["t-${p.cand.key}"] ?: a.hue, hideId = p.cand.key, link = p.cand.link ?: Links.to(p.cand.pkg, p.cand.key), why = p.why,
                reasonId = p.reasonId, subject = p.subject)
        }
        val taken = chosen.mapTo(HashSet()) { it.cand.key }
        val usable = titles.filter { allowFeed(it) && it.pkg !in hiddenApps && app(it.pkg) != null && hasArt(it.key) && it.key !in taken }
        var feed = Tmdb.pick(usable, useMinutes, skip, room - picked.size)
        // Resting cards come back before the row goes short: stepping aside is for making way.
        if (picked.size + feed.size < room && skip.size > gone.size) {
            val have = feed.mapTo(HashSet()) { it.key }
            feed = feed + Tmdb.pick(usable.filter { it.key !in have }, useMinutes, gone, room - picked.size - feed.size)
        }
        val suggestions = picked + feed.map { t ->
            val a = app(t.pkg)!!
            Card("t-${t.key}", Kind.TITLE, t.pkg, if (t.isNew) "New" else "Trending", t.title, "", hues["t-${t.key}"] ?: a.hue, hideId = t.key, link = t.link ?: Links.to(t.pkg, t.key),
                reasonId = if (t.isNew) "new" else "trending", subject = if (t.isNew) "New releases" else "Trending titles")
        }
        val featured = suggestions.firstOrNull()
        return buildList {
            addAll(mine)
            if (featured != null) add(bookmarks[featured.hideId] ?: featured)
            addAll(overflow)
            for (c in bookmarks.values) if (c.key != featured?.key) add(c)
            for (c in suggestions) if (c !== featured && c.hideId !in saved) add(c)
        }
    }

    /** Title cards left out of the row: the ones you hid or have seen, and the ones resting after being passed over. */
    fun skipCards(): Set<String> = hiddenCards + saidCards + Passed.resting() + skippedToday

    /**
     * The title cards in view while the home screen is in use, so the ones you keep passing over
     * can step aside. The first few are in view as the row sits; further along, the one selected.
     */
    fun glance() {
        if (!plain || brief != null || settings || guide) return
        val row = rows.getOrNull(1) ?: return
        val looked = row.take(IN_VIEW) + row.filter { it.key == current }
        Passed.seen(looked.mapNotNullTo(LinkedHashSet()) { c -> c.progressId ?: c.hideId?.takeIf { !c.saved && it.startsWith("title:") } })
    }

    /** The sky outside as picks see it, from the forecast and whether it's night. */
    fun sky(): String? = skyTest?.let { return it.takeIf { it != "none" } } ?: wx?.let { w ->
        val c = Calendar.getInstance()
        Picks.sky(w.kind, w.storm, Sky.isNight(c.get(Calendar.HOUR_OF_DAY) * 60f + c.get(Calendar.MINUTE), w.sun))
    }

    /** Which week it is, for the wild card that changes weekly. */
    fun week(): Int = Calendar.getInstance().let { it.get(Calendar.YEAR) * 100 + it.get(Calendar.WEEK_OF_YEAR) }

    /** The dock stays in your order, so muscle memory keeps working. It never reorders itself. */
    fun dock(): List<Card> {
        settingsTick
        val cards = LinkedHashMap<String, Card>()
        (Apps.DOCK + added).distinct().filter { it !in hiddenApps }.mapNotNull { app(it) }.forEach { cards[it.pkg] = appCard(it) }
        for (tile in inputs()) cards[requireNotNull(tile.dockId)] = tile
        cards["settings"] = Card("d-settings", Kind.SETTINGS, null, "", "Settings", "Fire TV settings", GREY, dockId = "settings")
        cards["all"] = Card("d-all", Kind.ALL, null, "", "All apps", if (apps.isEmpty()) "" else "${shownApps.size} apps", GREY, dockId = "all")
        val ids = order.filter { it in cards } + cards.keys.filter { it !in order }
        return ids.filter { it !in hidden }.map(cards::getValue)
    }

    internal fun watchingFor(c: Card) = watching.firstOrNull { it.pkg == c.pkg && it.key == c.key }

    /** Look up the link again on playback. It can expire or be renewed while the card is on screen. */
    internal fun playback(c: Card, now: Long = System.currentTimeMillis()): Playback = when (c.kind) {
        Kind.RESUME -> {
            val item = watchingFor(c)
            val started = item != null && item.progressMs > 0 && (item.durationMs <= 0 || item.progressMs < item.durationMs)
            val page = item?.page ?: item?.knownKey?.let { Links.to(item.pkg, it) }
            Playback(item?.linkAt(now) ?: page, page, inProgress = started)
        }
        Kind.KODI -> Playback(c.link, null, inProgress = c.progress != null && c.progress > 0f && c.progress < 1f, plays = true)
        else -> Playback(c.link, c.link, inProgress = false)
    }

    /** Which title a card is about, for its page: a New or Trending card's own, or the show you're partway through. */
    fun detailKey(c: Card): String? = when {
        c.key.startsWith("t-title:") -> c.key.removePrefix("t-")
        c.key.startsWith("t-new-") -> c.key.removePrefix("t-new-").toIntOrNull()?.let { Details.key(false, it) }
        // Only a series: a film you're watching has no season, and its name alone could be some show's.
        else -> watchingFor(c)?.let { w ->
            w.knownKey ?: w.takeIf { it.season != null }?.let { shows[it.title] }?.let { Details.key(false, it.id) }
        }
    }

    internal fun infoFor(c: Card): Details.Info? =
        details[detailKey(c)] ?: saved[c.hideId]?.fallback()

    /** A new episode's number and its own length in minutes, 0 while TMDB doesn't know it. */
    internal fun newEpisode(c: Card): Pair<String, Int>? {
        val show = shows.values.firstOrNull { c.key == "t-new-${it.id}" } ?: return null
        val e = show.last ?: return null
        val minutes = e.minutes.takeIf { it > 0 } ?: show.runtimes[e.season]?.getOrNull(e.episode - 1) ?: 0
        return "S${e.season} E${e.episode}" to minutes
    }

    /** "27 min · ends 9:41 PM" for a new episode of known length. A show's typical length is only an estimate. */
    internal fun episodeTiming(c: Card, now: Long): String? =
        newEpisode(c)?.second?.takeIf { it > 0 }?.let { "${Details.duration(it)} · ${Shows.endsAt(now, it * 60_000L)}" }

    /** OK never launches a named title, even if the provider hasn't supplied a synopsis. */
    fun showInfo(c: Card) {
        moved = true
        Passed.opened(c.hideId)
        val key = detailKey(c)
        val info = infoFor(c) ?: Details.Info(
            key = key ?: c.key, title = c.title, overview = c.why, years = "", rated = "", length = "",
            genres = emptyList(), score = 0.0, votes = 0, cast = emptyList(), by = "", trailer = null,
        )
        detail = Detail(c, info, Detail.acts(c, info, app(YOUTUBE) != null))
    }

    fun openMenu(c: Card) {
        val items = when {
            c.key.startsWith("all-") -> listOf(if (dock().any { it.dockId == c.pkg }) MenuAct.UNDOCK else MenuAct.ADD_DOCK, MenuAct.HIDE_APP)
            c.dockId == "settings" -> listOf(MenuAct.FIRESKY, MenuAct.MOVE, MenuAct.AMAZON)
            c.dockId == "all" -> listOf(MenuAct.MOVE)
            c.dockId != null -> listOf(MenuAct.MOVE, MenuAct.HIDE)
            c.hideId?.startsWith("title:") == true -> listOf(MenuAct.SKIP_TONIGHT, MenuAct.NOT_INTERESTED)
            c.continuing && c.hasTitle && !c.unstartedEpisode && c.hideId != null ->
                listOf(MenuAct.SKIP_TONIGHT, MenuAct.HIDE_CARD)
            c.hideId != null -> listOf(MenuAct.HIDE_CARD)
            else -> return
        } + if (c.dockId != null && edited && !c.key.startsWith("all-")) listOf(MenuAct.RESET) else emptyList()
        menuIndex = 0; menuArmed = false
        menu = TileMenu(c, items)
    }

    /** Moves a dock tile one place along. */
    fun shift(id: String, by: Int): Boolean {
        val ids = dock().mapNotNull { it.dockId }.toMutableList()
        val i = ids.indexOf(id); val j = i + by
        if (i < 0 || j !in ids.indices) return false
        ids[i] = ids[j]; ids[j] = id
        // Keep hidden tiles in the saved order, so unhiding puts them back near where they were.
        order = ids + order.filter { it !in ids }
        layout?.order = order
        return true
    }

    /** A one-night choice never goes into the hidden list or the taste profile. */
    fun skipTonight(c: Card) {
        val id = c.hideId?.takeIf { it.startsWith("title:") || c.continuing } ?: return
        replacing(c) {
            skipped = skippedToday + id
            skippedOn = Passed.today()
            layout?.skip(skippedOn, skipped)
            // Seeing it earlier today shouldn't start a multi-week rest tomorrow.
            Passed.opened(c.progressId ?: id)
            undoPick = id
            undoKey = c.key
            toast = UNDO
        }
    }

    /** Takes [c] out of the row and selects what moves into its place. The row is taken as it's drawn: services
     * take turns in it, so the card after this one may fold away behind More while another moves up. */
    private fun replacing(c: Card, remove: () -> Unit) {
        val at = drawn().indexOfFirst { it.key == c.key }
        remove()
        takePlace(at)
    }

    /** A change made on a phone, which can take away the title that's selected here. */
    internal fun fromPhone(change: () -> Unit) {
        val at = if (onHome) drawn().indexOfFirst { it.key == focusAt } else -1
        change()
        if (at >= 0 && drawn().none { it.key == focusAt }) takePlace(at)
    }

    private fun drawn() = if (browsing) tonight() else tonight().atHome()

    private fun takePlace(at: Int) {
        moved = true
        // Like Right into More, wait for the replacement's focus before replaying a fast OK.
        val row = drawn()
        val next = (row.getOrNull(at) ?: row.lastOrNull() ?: dock().firstOrNull())?.key
        if (next != null) reveal = Reveal(next)
    }

    fun undoTonight() {
        val id = undoPick ?: return
        if (!canUndo) return
        skipped = skipped - id
        layout?.skip(skippedOn, skipped)
        reveal = Reveal(undoKey ?: "t-$id")
        endUndo()
    }

    fun endUndo() {
        if (toast == UNDO) toast = null
        undoPick = null
        undoKey = null
    }

    /** A dock tile leaves the selection on [next]. In the row it stays put, on whatever takes the card's place. */
    fun hide(c: Card, next: String?) {
        val id = c.dockId ?: return hideCard(c)
        // The PlayStation isn't an app, so it can't go to All apps: it's turned off in the settings instead.
        if (id == "ps5") { Prefs.set(Prefs.PS5, "off"); settingsTick++; toast = "PlayStation tile off. FireSky settings can bring it back" }
        else {
            hidden = hidden + id
            layout?.hidden = hidden
            toast = if (c.kind == Kind.HDMI) "${c.title} hidden. FireSky settings can bring it back" else "${c.title} moved to All apps"
        }
        focus(next)
    }

    internal fun hiddenName(id: String) = layout?.name(id)

    internal fun setHidden(id: String, title: String, hide: Boolean) {
        if (hide) unsave(id)
        hiddenCards = if (hide) hiddenCards + id else hiddenCards - id
        layout?.cards = hiddenCards
        // By name, so the settings can offer it back. A bare position has none, and is gone within hours.
        if (!id.startsWith("resume:")) layout?.name(id, title.takeIf { hide && it.isNotBlank() })
    }

    /** The titles you chose yourself, whose words FireSky keeps. */
    internal fun mine(): Set<String> = saved.keys + saidCards + hiddenCards.filter { it.startsWith("title:") && hiddenName(it) != null }

    /** What TMDB says now about one of them, or null when its words have been kept for as long as they may be. */
    internal fun renewed(key: String, now: Upkeep.Renewed?) {
        saved[key]?.let { t ->
            val film = key.startsWith("title:m")
            val next = if (now == null) t.copy(title = if (film) "A saved film" else "A saved show", backdrop = null, minutes = 0)
                else t.copy(title = now.title, backdrop = now.backdrop ?: t.backdrop, minutes = now.minutes.takeIf { it > 0 } ?: t.minutes)
            if (next != t) keepSaved(saved + (key to next))
        }
        if (key in hiddenCards) layout?.name(key, now?.title)
    }

    internal fun rate(key: String, title: String, pkg: String, liked: Boolean?) {
        if (liked != null) unsave(key)
        Taste.say(key, title, pkg, liked)
        saidCards = if (liked != null) saidCards + key else saidCards - key
    }

    private fun hideCard(c: Card) {
        val id = c.hideId ?: return
        val title = id.startsWith("title:")
        replacing(c) {
            setHidden(id, c.title, true)
            toast = if (title) "Not interested in ${c.title}" else "${c.title} hidden"
        }
        // A title counts against what it shares, so the picks are learned again.
        if (title) relearn()
    }

    /** Where the selection goes when [c] leaves its row: the next card along, or the one before. */
    fun after(c: Card): String? {
        val row = if (c.dockId != null) dock() else tonight()
        val i = row.indexOfFirst { it.key == c.key }
        return (row.getOrNull(i + 1) ?: row.getOrNull(i - 1) ?: dock().firstOrNull())?.key
    }

    /** You've seen [c]'s title somewhere else, and [liked] it or not. It leaves the row and the picks learn from it. */
    fun seenIt(c: Card, liked: Boolean) {
        val key = c.hideId?.takeIf { it.startsWith("title:") } ?: return
        detail = null
        replacing(c) {
            rate(key, c.title, c.pkg.orEmpty(), liked)
            toast = if (liked) "Noted: you liked ${c.title}" else "Noted: ${c.title} wasn't for you"
        }
        relearn()
    }

    fun resetDock() {
        order = emptyList(); hidden = emptySet(); added = emptySet()
        layout?.order = order; layout?.hidden = hidden; layout?.added = added
        toast = "Dock reset"
    }

    fun focus(key: String?) { focusKey = key; focusTick++ }

    /** The tile that has focus right now, for the key handler. */
    var current: String? = null
    /** A report can replace the selected card before or after the launcher comes back. */
    private var returning: Card? = null

    fun stopFollowing() { returning = null }

    /** Follow a pick into Continue only when it's the same show on the same service. A bare
     * app card has no title yet, so it follows the service's own replacement for that card. */
    fun returningKey(row: List<Card>, first: String): String? {
        val from = returning ?: return null
        if (row.any { it.key == from.key && it.pkg == from.pkg }) return from.key
        val title = detailKey(from)
        return row.firstOrNull {
            it.continuing && it.pkg == from.pkg && (from.key.startsWith("t-resume") || (title != null && detailKey(it) == title))
        }?.key ?: first
    }

    /** The tile focus has really reached. [current] changes first, a frame or two before focus follows. */
    var focusAt: String? = null
    /** The dock and the Tonight row as they're shown, so the key handler needn't work them out on every press. */
    var rows: List<List<Card>> = emptyList()
    var browseCount by mutableIntStateOf(0)
        private set
    val browsing get() = browseCount > 0

    /** Only compose the next group when Right reaches it. One press still moves one tile. */
    internal fun more(next: String) {
        moved = true
        browseCount = rows[1].size + MAX_CARDS
        reveal = Reveal(next)
    }

    var nextPick: String? = null
    /**
     * A newly revealed or replaced pick isn't laid out until the next frame. Keep presses in that gap, but
     * only for a moment: if the screen stops drawing in between (another app comes up, the TV
     * sleeps), presses kept from back then must not act when it comes back.
     */
    class Reveal(val key: String, private val at: Long = SystemClock.uptimeMillis()) {
        val presses = ArrayList<android.view.KeyEvent>()
        fun fresh(now: Long = SystemClock.uptimeMillis()) = now - at < REVEAL_HOLD_MS
    }
    var reveal by mutableStateOf<Reveal?>(null)

    /**
     * Back to the short row. A selection in the part that folds away goes to the featured pick,
     * and so does the place Up from the dock comes back to.
     */
    fun fold() {
        val shelf = rows.getOrNull(1).orEmpty()
        val short = shelf.atHome()
        val gone = shelf.drop(short.size).mapTo(HashSet()) { it.key }
        val pick = short.lastOrNull()?.key
        if (current in gone) pick?.let { focusNow(it) }
        if (shelfAt in gone) shelfAt = pick
        browseCount = 0
    }

    /** Where you last were in the Tonight row and in the dock, for coming back to it. */
    private var shelfAt: String? = null
    private var dockAt: String? = null
    /** Puts focus on a tile at once, if it's there. The home screen sets it. */
    var focusNow: (String) -> Boolean = { false }

    /**
     * Where Up or Down goes from the tile you're on: back to where you were in the row it goes to,
     * as on Fire TV's own home, rather than to whichever tile is nearest. The weather is over the far
     * end of a row that runs on past the screen, and the dock is shorter than the row, so the nearest
     * was rarely the one you'd left. Up from the top row is always the weather, with the phone beside it.
     * Null when there's nowhere to go back to and the nearest will do.
     */
    fun backTo(up: Boolean): String? {
        if (allApps) return null
        val dock = rows.getOrNull(0).orEmpty()
        val shelf = rows.getOrNull(1).orEmpty()
        val k = current ?: return null
        fun List<Card>.has(x: String?) = x != null && any { it.key == x }
        fun List<Card>.at(x: String?) = x?.takeIf { has(it) }
        val corner = corner().lastOrNull()?.key
        return when {
            shelf.has(k) -> { shelfAt = k; if (up) corner else dock.at(dockAt) }
            dock.has(k) -> { dockAt = k; if (!up) null else if (shelf.isNotEmpty()) shelf.at(shelfAt) else corner }
            k == WX || k == PHONE -> if (up) null else if (shelf.isNotEmpty()) shelf.at(shelfAt) else dock.at(dockAt)
            else -> null
        }
    }

    fun home() {
        closePhones()
        endUndo()
        playDown = null
        stopFollowing()
        reveal = null
        browseCount = 0
        // The dock and row scroll back to the start. Up and Down must start fresh there too.
        dockAt = null
        shelfAt = null
        allApps = false
        idle = false
        panel = false
        // FireSky's own settings and its setup guide too: Home always means the home screen.
        closeSettings()
        guide = false
        quickGuide = false
        detail = null
        menu = null
        moving = null
        moved = false
        lastInput = SystemClock.uptimeMillis()
        homeTick++
    }

    /** Back on screen from anywhere: never straight into the idle screen, whatever happened while away. */
    fun back() {
        backTick++
        playDown = null
        openingUntil = 0
        shown = true
        idle = false
        lastInput = SystemClock.uptimeMillis()
    }

    /** Choosing even the first tile should hold focus there as progress comes in on return. */
    internal fun tryLaunch(c: Card, trailer: Boolean = false, go: () -> Boolean): Boolean {
        moved = true
        if (!go()) {
            openingUntil = 0
            toast = if (trailer) "Couldn't open the trailer" else "Couldn't open ${c.title}"
            return false
        }
        openingUntil = SystemClock.uptimeMillis() + OPENING_MS
        toast = null
        // Back from YouTube goes to the same trailer button. Only a successful watch closes the page.
        if (!trailer) {
            // Play from the dock leaves the dock selected, even though it opens a title.
            returning = c.takeIf { it.key == current && (it.continuing || it.kind == Kind.TITLE) }
            detail = null
            if (c.continuing) Passed.opened(c.progressId) else if (c.kind == Kind.TITLE) Passed.opened(c.hideId)
        }
        return true
    }

    /** Nothing is open over the home screen. */
    val plain get() = brief == null && !idle && !allApps && !panel && !managingPhones && !quickGuide && detail == null && menu == null && moving == null

    /** The first card: where Home and waking put you. */
    fun first(): String? = (tonight().firstOrNull() ?: dock().firstOrNull())?.key

    /** Presses on a snapshot can survive a progress update, but a reused tile key can point
     * to a different app or Kodi file by the time the remote presses are replayed. */
    fun shape(selected: String?): String {
        val row = tonight().joinToString(",") { c ->
            when (c.kind) {
                Kind.KODI -> c.hideId ?: c.key
                Kind.RESUME, Kind.TITLE, Kind.USUAL -> "${c.key}:${c.pkg}"
                else -> c.key
            }
        }
        val dock = dock().joinToString(",") { c -> if (c.port == 0) c.key else c.key + ":" + c.port + ":" + c.title }
        return (if (wx != null) "wx," else "") + (if (browsing) "more," else "") + (if (offerGuide) "learn," else "") +
            row + "|" + dock + ">" + selected
    }

    fun idleDue(now: Long = SystemClock.uptimeMillis()) =
        shown && brief == null && !idle && !allApps && !panel && !quickGuide && detail == null && menu == null && moving == null && now - lastInput > IDLE_MS

    fun woke() {
        briefPress.clear()
        home()
        wakeTick++
        live?.dawn()
    }

    companion object {
        internal fun hiddenApps(ctx: Context) = Layout(ctx).apps

        private const val UNDO = "Set aside for tonight · Back to undo"
        /** The card for the music playing, whose picture is drawn for each song. */
        const val MUSIC_CARD = "t-music"
        const val WX = "wx"
        const val PHONE = "phone"
        const val MAX_CARDS = 8
        /** Cards of the row in view before it moves along. */
        const val IN_VIEW = 5
        const val SEEN_DOCK = "seen.dock"
        const val SEEN_CARDS = "seen.shortRow"
        /** Presses made while the next pick is coming are kept this long at most. */
        const val REVEAL_HOLD_MS = 500L
        /** However long the first load takes, the placeholders go after this. */
        const val LOADING_MAX_MS = 10_000L
        const val IDLE_MS = 180_000L
        /** How long the home screen takes to come back from the idle screen. */
        const val IDLE_LEAVE_MS = 1_500L
        const val OPENING_MS = 3000L
        const val CAUGHT_UP_MS = 3_600_000L
    }
}

private class Library {
    var less by mutableStateOf<Map<String, String>>(emptyMap())
    var saved by mutableStateOf<Map<String, SavedTitle>>(emptyMap())
    var hidden by mutableStateOf<Set<String>>(emptySet())
    var rated by mutableStateOf<Set<String>>(emptySet())
}

/** Your dock order and what you've hidden, kept across restarts. */
private class Layout(ctx: Context) {
    private val p = ctx.getSharedPreferences("dock", Context.MODE_PRIVATE)
    private companion object {
        val libraries = WeakHashMap<SharedPreferences, Library>()
    }

    fun library(ctx: Context): Library = libraries.getOrPut(p) {
        Taste.init(ctx)
        Library().also {
            it.saved = saved
            it.hidden = cards
            it.rated = Taste.said(ctx)
            it.less = less
        }
    }

    var less: Map<String, String>
        get() = runCatching {
            val json = org.json.JSONObject(p.getString("less", "{}")!!)
            json.keys().asSequence().associateWith { json.getString(it) }
        }.getOrDefault(emptyMap())
        set(v) { p.edit { putString("less", org.json.JSONObject(v).toString()) } }

    fun name(id: String) = p.getString("hidden.$id", null)
    fun name(id: String, title: String?) = p.edit { putString("hidden.$id", title) }

    var saved: Map<String, SavedTitle>
        get() = SavedTitle.decode(p.getString("saved", null))
        set(v) { p.edit { putString("saved", SavedTitle.encode(v.values)) } }
    var guideHidden: Boolean
        get() = p.getBoolean("guideHidden", false)
        set(v) { p.edit { putBoolean("guideHidden", v) } }
    val skippedOn get() = p.getLong("skippedOn", -1L)
    val skipped get() = p.getStringSet("skipped", emptySet()).orEmpty().toSet()
    fun skip(day: Long, ids: Set<String>) {
        p.edit {
            putLong("skippedOn", day)
            putStringSet("skipped", ids)
        }
    }
    var order: List<String>
        get() = p.getString("order", "").orEmpty().split(",").filter { it.isNotEmpty() }
        set(v) { p.edit().putString("order", v.joinToString(",")).apply() }
    var hidden: Set<String>
        get() = p.getStringSet("hidden", emptySet()).orEmpty().toSet()
        set(v) { p.edit().putStringSet("hidden", v).apply() }
    var cards: Set<String>
        get() = p.getStringSet("cards", emptySet()).orEmpty().toSet()
        set(v) { p.edit().putStringSet("cards", v).apply() }
    var added: Set<String>
        get() = p.getStringSet("added", emptySet()).orEmpty().toSet()
        set(v) { p.edit().putStringSet("added", v).apply() }
    var apps: Set<String>
        get() = p.getStringSet("apps", emptySet()).orEmpty().toSet()
        set(v) { p.edit().putStringSet("apps", v).apply() }
}

object Fmt {
    /** When the player knows the duration, show how much time to set aside. */
    fun carryOn(now: Long, leftMs: Long): String? {
        if (leftMs <= 0) return null
        val left = Watching.left(leftMs)
        return if (leftMs <= 60_000) left else "$left · ${Shows.endsAt(now, leftMs)}"
    }

    fun position(ms: Long): String {
        val m = ms / 60_000
        return if (m < 60) "$m min in" else "${m / 60} h ${m % 60} min in"
    }

    /** Blank when the app has never really been used, rather than a guess. */
    fun used(l: Usage.LastUse?): String {
        if (l == null) return ""
        if (l.approx) return "Last used over a week ago"
        val now = System.currentTimeMillis()
        val d = now - l.at
        val days = ((midnight(now) - midnight(l.at)) / 86_400_000.0).roundToInt()
        val weeks = days / 7
        return "Last used " + when {
            d < 60_000 -> "just now"
            d < 3_600_000 -> "${d / 60_000} min ago"
            days == 0 || d < 12 * 3_600_000 -> "${d / 3_600_000} h ago"
            days == 1 -> "yesterday"
            days < 7 -> "on " + SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(l.at))
            days < 60 -> "$weeks ${if (weeks == 1) "week" else "weeks"} ago"
            else -> "${days / 30} months ago"
        }
    }

    private fun midnight(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
