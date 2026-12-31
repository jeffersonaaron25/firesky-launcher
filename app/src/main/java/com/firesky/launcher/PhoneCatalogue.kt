package com.firesky.launcher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

internal data class PhoneTitle(
    val key: String, val title: String, val pkg: String?, val link: String? = null,
    val year: String = "", val backdrop: String? = null, val minutes: Int = 0,
    val poster: String? = null, val reason: String = "",
    /** Only to rent or buy there. */
    val paid: Boolean = false,
    /** TMDB didn't say in time which apps have it. */
    val unsure: Boolean = false,
)

private fun smallPoster(path: String): String? {
    if (!Regex("/[a-zA-Z0-9_-]+[.]jpg").matches(path)) return null
    val c = URL("https://image.tmdb.org/t/p/w92$path").openConnection() as HttpURLConnection
    c.connectTimeout = 2000
    c.readTimeout = 2000
    c.instanceFollowRedirects = false
    try {
        if (c.responseCode != 200 || c.contentType != "image/jpeg") return null
        val data = ByteArrayOutputStream()
        c.inputStream.use { input ->
            val buffer = ByteArray(4096)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                if (data.size() + size > 32000) return null
                data.write(buffer, 0, size)
            }
        }
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(data.toByteArray())
    } finally { c.disconnect() }
}

/** Share the TV's provider mapping, key, language, region and direct links. */
internal class PhoneCatalogue(
    val enabled: () -> Boolean = { Tmdb.on },
    private val api: (String, Map<String, String>) -> JSONObject = { path, args ->
        Tmdb.api(path, *args.toList().toTypedArray(), quick = true)
    },
    private val links: (List<Tmdb.Item>) -> Map<String, String> = { Tmdb.linksFor(it, quick = true) },
    private val poster: (String) -> String? = ::smallPoster,
) {
    private val workers = Dispatchers.IO.limitedParallelism(4)
    /** The first of the TV's apps to have it, and whether it's only to rent or buy there. */
    private fun provider(info: JSONObject, apps: Set<String>): Pair<String, Boolean>? {
        val local = info.optJSONObject("watch/providers")?.optJSONObject("results")
            ?.optJSONObject(Prefs.region) ?: return null
        for (type in listOf("flatrate", "free", "ads", "rent", "buy")) {
            val offers = local.optJSONArray(type) ?: continue
            for (i in 0 until offers.length()) {
                val pkg = when (val id = offers.getJSONObject(i).optInt("provider_id")) {
                    337 -> "com.disney.disneyplus"
                    386, 387 -> "com.peacocktv.peacockandroid"
                    531 -> "com.cbs.ott"
                    1796 -> "com.netflix.ninja"
                    2100 -> "com.amazon.firebat"
                    else -> Tmdb.pkgOf(id) ?: continue
                }
                if (pkg in apps) return pkg to (type == "rent" || type == "buy")
            }
        }
        return null
    }

    /** Resolve only genuine TMDB IDs from the TV's own hidden list. */
    suspend fun names(ctx: android.content.Context, titles: List<PhoneTitle>): List<PhoneTitle> = coroutineScope {
        titles.map { t -> async(workers) {
            if (t.title.isNotBlank()) return@async t
            val film = t.key.startsWith("title:m")
            val id = t.key.drop(7)
            val name = Details.cached(ctx, t.key)?.title ?: Facts.cached(ctx, t.key)?.title ?:
                Tmdb.cached(ctx).firstOrNull { it.key == t.key }?.title ?:
                Picks.cached(ctx)?.cands?.firstOrNull { it.key == t.key }?.title ?:
                if (!enabled()) null else runCatching {
                    api(if (film) "movie/$id" else "tv/$id", mapOf("language" to Prefs.language))
                        .getString(if (film) "title" else "name")
                }.getOrNull()
            t.copy(title = name ?: (if (film) "Film #" else "Show #") + id)
        } }.awaitAll()
    }

    suspend fun search(query: String, apps: Set<String>): List<PhoneTitle> = coroutineScope {
        val results = api("search/multi", mapOf("query" to query, "language" to Prefs.language,
            "include_adult" to "false")).getJSONArray("results")
        val rows = List(results.length()) { results.getJSONObject(it) }
            .filter { it.optString("media_type") in setOf("movie", "tv") && it.optInt("id") > 0 }
            .take(8)
        val pictures = rows.map { row ->
            async(workers) { runCatching { poster(row.optString("poster_path")) }.getOrNull() }
        }
        val titles = rows.map { row ->
            async(workers) {
                val type = row.getString("media_type")
                val film = type == "movie"
                val id = row.getInt("id")
                // One title TMDB is slow about shouldn't lose the others.
                val info = runCatching { api("$type/$id", mapOf("append_to_response" to "watch/providers", "language" to Prefs.language)) }.getOrNull()
                val offer = info?.let { provider(it, apps) }
                PhoneTitle(Details.key(film, id), row.getString(if (film) "title" else "name"), offer?.first,
                    paid = offer?.second == true, unsure = info == null,
                    year = row.optString(if (film) "release_date" else "first_air_date").take(4).filter(Char::isDigit),
                    backdrop = row.optString("backdrop_path").takeIf { it.startsWith("/") },
                    minutes = (if (film) info?.optInt("runtime") else info?.optJSONArray("episode_run_time")?.optInt(0)) ?: 0)
            }
        }.awaitAll()
        val direct = titles.mapNotNull {
            Tmdb.Item(it.key.drop(7).toInt(), it.key.startsWith("title:m"), it.title, false,
                it.pkg ?: return@mapNotNull null, it.backdrop.orEmpty(), 0.0, null)
        }.groupBy { it.pkg }.values.map { group ->
            async(workers) { runCatching { links(group) }.getOrDefault(emptyMap()) }
        }.awaitAll().fold(emptyMap<String, String>()) { acc, map -> acc + map }
        titles.mapIndexed { i, t -> t.copy(link = direct[t.key], poster = pictures[i].await()) }
            .sortedBy { it.pkg == null }
    }
}
