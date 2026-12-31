package com.firesky.launcher

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A viewer's choice outlives the rotating feed and the artwork cache. Only suggestions have
 * a stable title ID and service page. Never keep a resume token or a Kodi file here. */
internal data class SavedTitle(
    val key: String, val title: String, val pkg: String, val link: String?, val backdrop: String?,
    val minutes: Int, val day: Long,
) {
    // The title page and Home still agree with Finish by if TMDB's cached answer was evicted.
    fun fallback() = Details.Info(key, title, "", "", "",
        if (key.startsWith("title:m")) Details.duration(minutes) else "",
        emptyList(), 0.0, 0, emptyList(), "", null, minutes)

    fun label(today: Long) = when (val age = today - day) {
        1L -> "Saved yesterday"
        in 2L..6L -> "Saved $age days ago"
        in 7L..13L -> "Saved last week"
        else -> "Saved"
    }

    companion object {
        fun encode(titles: Collection<SavedTitle>) = JSONArray().apply {
            for (t in titles) put(JSONObject().put("key", t.key).put("title", t.title).put("pkg", t.pkg)
                .put("unassigned", t.pkg.isEmpty())
                .put("page", t.link).put("art", t.backdrop).put("minutes", t.minutes).put("day", t.day))
        }.toString()

        fun decode(json: String?): Map<String, SavedTitle> {
            if (json.isNullOrBlank()) return emptyMap()
            val data = runCatching { JSONArray(json) }.getOrNull() ?: return emptyMap()
            return buildMap {
                for (i in 0 until data.length()) {
                    val o = data.optJSONObject(i) ?: continue
                    val key = o.optString("key")
                    val pkg = o.optString("pkg")
                    val title = o.optString("title")
                    if (!key.startsWith("title:") || (pkg.isBlank() && !o.optBoolean("unassigned")) || title.isBlank()) continue
                    put(key, SavedTitle(key, title, pkg, o.optString("page").ifBlank { null },
                        o.optString("art").ifBlank { null }, o.optInt("minutes"), o.optLong("day")))
                }
            }
        }
    }
}

/** A film in Continue may have a service page but no TMDB ID. Never match on name alone. */
internal fun HomeState.savedCards(skip: Set<String>, now: Long): Map<String, Card> {
    if (saved.isEmpty()) return emptyMap()
    val today = Passed.today(now)
    val continued = watching.mapNotNullTo(HashSet()) { w ->
        w.page?.takeIf { it.isNotBlank() }?.let { w.pkg to it }
    }
    val live = titles.filter { saved[it.key]?.pkg == it.pkg }.associateBy { it.key }
    return buildMap {
        for ((id, t) in saved) {
            if (id in skip || t.pkg in hiddenApps) continue
            val a = app(t.pkg) ?: continue
            val key = "t-$id"
            val current = live[id]
            val link = current?.link ?: t.link
            if (link != null && (t.pkg to link) in continued) continue
            put(id, Card(key, Kind.TITLE, t.pkg, t.label(today), current?.title ?: t.title, "",
                hues[key] ?: a.hue, hideId = id, link = link, saved = true))
        }
    }
}

/** Warm only local data and at most one extra row of thumbnails. A large saved list must
 * never start a catalogue refresh, delay Home or fill the heap with decoded posters. */
internal suspend fun HomeState.restoreSaved(ctx: Context) {
    if (saved.isEmpty()) return
    val titles = saved.values.filter { it.pkg !in hiddenApps && app(it.pkg) != null }
    val cached = withContext(Dispatchers.IO) {
        titles.mapNotNull { Details.cached(ctx, it.key) }.associateBy { it.key }
    }
    if (cached.isNotEmpty()) details = cached + details
    for (title in titles.take(HomeState.MAX_CARDS)) {
        val path = title.backdrop ?: continue
        val key = "t-${title.key}"
        if (key in thumbs) continue
        val art = withContext(Dispatchers.IO) {
            Tmdb.cachedArt(ctx, path.trimStart('/'))?.let(Tmdb::card)
        } ?: continue
        if (key !in thumbs && title.key in saved) {
            hues[key] = Color(art.accent)
            thumbs[key] = art.thumb
        }
    }
}
