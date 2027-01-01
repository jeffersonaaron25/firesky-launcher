package com.firesky.launcher

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Only explicitly chosen titles and Home's suggestions belong on the phone.
 * Never serialize a Card, a watch record, or a title link. */
internal class PhoneLibrary(
    private val ctx: Context,
    private val catalogue: PhoneCatalogue,
    private val item: (PhoneTitle, Map<String, AppEntry>) -> JSONObject,
) {
    private companion object { val CHANGES = setOf("save", "remove", "hide", "undo", "like", "dislike", "unrate") }
    private val titleId = Regex("title:[mt][1-9][0-9]{0,9}")

    // Some of Home's longer reasons name films the household watched. Keep the
    // connection (director, actor, genre, weather…) without sending those names.
    private fun reason(c: Card): String = when {
        c.reasonId == "wild" -> "Wild card"
        c.reasonId.startsWith("sky:") -> c.label
        c.why.startsWith("You've seen") -> "Next in the series"
        c.why.startsWith("Often watched after") -> "Similar to your favourites"
        c.why.isNotEmpty() -> c.why.substringBefore(", ")
        else -> c.label
    }

    private suspend fun suggestions(s: HomeState, live: Boolean, apps: Map<String, AppEntry>): JSONObject {
        // With no activity, rebuild the row from the same local catalogue without decoding images.
        val row = if (live) s.tonight() else {
            val art = withContext(Dispatchers.IO) {
                s.titles = Tmdb.cached(ctx)
                s.pool = Picks.cached(ctx)
                s.wx = Weather.cached(ctx)
                s.useMinutes = Usage.minutes(runCatching { Usage.history(ctx) }.getOrNull())
                (s.titles + s.pool?.cands.orEmpty().map { it.item() }).filter {
                    Tmdb.cachedArt(ctx, it.backdrop.trimStart('/')) != null
                }.mapTo(HashSet()) { it.key }
            }
            s.tonight(hasArt = art::contains)
        }
        val items = row.mapNotNull { c ->
            val key = c.hideId?.takeIf(titleId::matches) ?: return@mapNotNull null
            if (c.kind != Kind.TITLE || c.saved || c.pkg !in apps) return@mapNotNull null
            val info = s.details[key]
            val backdrop = s.backdrop(c)
            val thumb = s.thumbs[c.key]
            val out = item(PhoneTitle(key, c.title, c.pkg, c.link, backdrop = backdrop,
                minutes = info?.minutes ?: 0, reason = reason(c), reasonId = c.reasonId, subject = c.subject), apps)
            withContext(Dispatchers.IO) {
                PhoneMedia.summary(out, info ?: Details.cached(ctx, key))
                out.put("thumb", PhoneMedia.thumbnail(ctx, thumb, backdrop))
            }
        }
        return JSONObject().put("items", JSONArray(items))
            .put("reduced", s.less.size)
            .put("invite", s.pool?.profile.isNullOrEmpty() && s.saidCards.isEmpty())
    }

    suspend fun list(op: String, page: Int, s: HomeState, live: Boolean, apps: Map<String, AppEntry>): JSONObject {
        if (op == "picks") return suggestions(s, live, apps)
        val ratings = if (op == "rated") Taste.ratings(ctx).associateBy { it.key } else emptyMap()
        val size = 12
        if (op == "reasons") {
            val reasons = s.less.entries.sortedBy { it.value }
            val current = page.coerceIn(0, reasons.lastIndex.coerceAtLeast(0) / size)
            val items = reasons.drop(current * size).take(size).map { (id, label) ->
                item(PhoneTitle("", label, null, reasonId = id, subject = label), emptyMap())
            }
            return JSONObject().put("items", JSONArray(items)).put("page", current)
                .put("more", reasons.size > (current + 1) * size)
        }
        val keys = when (op) {
            "saved" -> s.saved.keys
            "hidden" -> s.hiddenCards.sorted()
            else -> ratings.keys
        }.filter(titleId::matches)
        val current = page.coerceIn(0, keys.lastIndex.coerceAtLeast(0) / size)
        val entries = keys.drop(current * size).take(size).map { key ->
            when (op) {
                "saved" -> s.saved.getValue(key).let {
                    PhoneTitle(key, it.title, it.pkg, it.link, backdrop = it.backdrop, minutes = it.minutes)
                }
                "hidden" -> PhoneTitle(key, s.hiddenName(key).orEmpty(), null)
                else -> PhoneTitle(key, ratings.getValue(key).title, null)
            }
        }
        val named = if (op == "hidden") catalogue.names(ctx, entries) else entries
        val items = named.map { t -> item(t, apps).put("liked", ratings[t.key]?.liked) }
        return JSONObject().put("items", JSONArray(items)).put("page", current)
            .put("more", keys.size > (current + 1) * size)
    }

    /** The bookmark the last Not interested took away, for its Undo. */
    private var shelved: SavedTitle? = null

    fun change(op: String, title: PhoneTitle?, s: HomeState): JSONObject {
        if (title != null && title.reasonId.isNotEmpty() && (op == "less" || op == "restore")) {
            s.fromPhone { s.setReason(title.reasonId, title.subject, op == "less") }
            return JSONObject().put("ok", true)
        }
        if (title == null || !titleId.matches(title.key)) return JSONObject().put("error", "Refresh this list and try again.")
        val key = title.key
        if (op !in CHANGES) return JSONObject().put("error", "Unknown action")
        s.fromPhone { when (op) {
            "save" -> s.saveTitle(SavedTitle(key, title.title, title.pkg.orEmpty(), title.link,
                title.backdrop, title.minutes, Passed.today()))
            "remove" -> s.unsave(key)
            "hide", "undo" -> {
                if (op == "hide") shelved = s.saved[key]
                s.setHidden(key, title.title, op == "hide")
                if (op == "undo") shelved?.takeIf { it.key == key }?.let { s.saveTitle(it); shelved = null }
                s.relearn()
            }
            "like", "dislike", "unrate" -> {
                s.rate(key, title.title, title.pkg.orEmpty(), if (op == "unrate") null else op == "like")
                s.relearn()
            }
        } }
        return JSONObject().put("ok", true)
    }
}
