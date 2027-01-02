package com.firesky.launcher

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Set and read only on the main thread. Never keep an Activity past onDestroy. */
internal object PhoneHome {
    var active: HomeState? = null
}

internal class PhoneActions(
    private val ctx: Context,
    private val catalogue: PhoneCatalogue = PhoneCatalogue(),
    private val apps: () -> List<AppEntry> = { Apps.get(ctx) },
    private val inputs: () -> Hdmi.Inputs = { Hdmi.devices(ctx) },
    private val home: () -> HomeState? = { PhoneHome.active },
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val launch: (HomeState, Card) -> Boolean = { s, c -> TvLaunch.open(ctx, s, c) },
    private val youtube: (String) -> Boolean = { TvLaunch.youtube(ctx, it) },
    private val appSearch: AppSearch = AppSearch(ctx),
) {
    // A phone can refer to a result, never supply its own title, package, URL or artwork.
    private val targets = android.util.LruCache<String, PhoneTitle>(256)

    private val library = PhoneLibrary(ctx, catalogue, ::item)

    private fun error(message: String) = JSONObject().put("error", message)
    private fun opened(ok: Boolean) = if (ok) JSONObject().put("ok", true) else error("Couldn’t open that on your TV.")

    private fun item(t: PhoneTitle, visible: Map<String, AppEntry>): JSONObject {
        val ref = PhoneWire.random(12)
        targets.put(ref, t.copy(poster = null))
        val service = visible[t.pkg]?.label
        val button = when {
            service == null -> null
            t.link.isNullOrBlank() -> "Open $service"
            else -> "Open on TV"
        }
        return JSONObject().put("ref", ref).put("title", t.title).put("year", t.year)
            .put("kind", if (t.key.startsWith("title:m")) "Film" else "Show")
            .put("reason", t.reason).put("poster", t.poster).put("open", button)
            .put("service", if (t.unsure) "Couldn’t check your apps" else service?.let { if (t.paid) "$it, to rent or buy" else it })
    }

    private fun Card.ref() = pkg ?: "input-$port"
    private fun HomeState.grid(): List<Card> {
        val dock = dock()
        return (dock.filter { it.kind == Kind.APP } + shownApps.map(::appCard)).distinctBy { it.pkg } +
            dock.filter { it.port > 0 }
    }

    /** What's already been said about a title, so search doesn't offer to save it twice. */
    private fun HomeState.mark(key: String) = when (key) { in saved -> "saved"; in hiddenCards -> "hidden"; in saidCards -> "rated"; else -> null }

    private suspend fun search(query: String, visible: Map<String, AppEntry>, s: HomeState): JSONObject {
        val result = JSONObject().put("youtube", YOUTUBE in visible)
        if (query.isBlank()) result.put("shortcuts", PhoneMedia.tiles(s.dock().filter { it.kind == Kind.APP }.take(4), visible))
        if (!catalogue.enabled()) return result.put("error", "On your TV, open FireSky settings → New and Trending to add your TMDB key.")
        if (query.isBlank()) return result
        return runCatching {
            val titles = withContext(Dispatchers.IO) { catalogue.search(query, visible.keys) }
            result.put("items", JSONArray(titles.map { item(it, visible).put("mark", s.mark(it.key)) }))
        }.getOrElse { result.put("error", "TMDB isn’t available right now. Try again shortly.") }
    }

    suspend fun handle(body: JSONObject, allowed: () -> Boolean): JSONObject {
        val op = body.optString("op")
        val value = body.optString("value").trim()
        if (!allowed() || value.length > 160) return error("Invalid request")
        if (op == "searchTargets" && value.isNotEmpty() && withContext(main) { appSearch.unchanged(value) }) {
            return JSONObject().put("unchanged", true)
        }
        val installed = apps()
        val sources = if (op == "apps" || op == "app" && value.startsWith("input-")) inputs() else null
        return withContext(main) {
            if (!allowed()) return@withContext error("Phone removed")
            val active = home()
            if (op == "searchTargets" || op == "appSearch") {
                // An automatic focus check must not load the library or change Home.
                val hidden = active?.hiddenApps ?: HomeState.hiddenApps(ctx)
                val visible = installed.filterNot { it.pkg in hidden }.associateBy { it.pkg }
                return@withContext if (op == "searchTargets") appSearch.list(visible, allowed)
                    else appSearch.send(body.optString("ref"), value, visible, allowed)
            }
            val s = active ?: HomeState().apply {
                Passed.init(ctx)
                load(ctx)
                relearn = { Picks.invalidate(ctx) }
            }
            s.apps = installed
            if (sources != null) s.hdmi = sources
            val available = s.shownApps.associateBy { it.pkg }
            when (op) {
                "search" -> search(value, available, s)
                "apps" -> JSONObject().put("items", PhoneMedia.tiles(s.grid(), available))
                "info", "trailer" -> {
                    val t = targets.get(value)?.takeIf { it.key.isNotEmpty() }
                        ?: return@withContext error("Refresh this list and try again.")
                    if (op == "info") PhoneMedia.details(ctx, t, YOUTUBE in available)
                    else {
                        val link = withContext(Dispatchers.IO) { PhoneMedia.trailer(Details.cached(ctx, t.key)) }
                        opened(allowed() && YOUTUBE in available && TvLaunch.view(ctx, link, YOUTUBE))
                    }
                }
                "app" -> opened(s.grid().firstOrNull { it.ref() == value }?.let { launch(s, it) } == true)
                "youtube" -> opened(YOUTUBE in available && value.isNotEmpty() && youtube(value))
                "open" -> {
                    val t = targets.get(value)
                    opened(t != null && t.pkg in available && launch(s,
                        Card("t-" + t.key, Kind.TITLE, t.pkg, "", t.title, "", Color.Gray, hideId = t.key, link = t.link)))
                }
                "picks", "saved", "rated", "hidden", "reasons" ->
                    library.list(op, body.optInt("page"), s, active != null, available)
                else -> library.change(op, targets.get(value), s)
            }
        }
    }
}
