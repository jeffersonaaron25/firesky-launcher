package com.firesky.launcher

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale

/**
 * What TMDB knows about a title that picks are made from: who made it and who's in it, what it's
 * about, what TMDB recommends after it, which of the TV's services carry it, and the series of
 * films it belongs to. One request a title, kept for two weeks.
 */
object Facts {
    private const val TAG = "FireSkyFacts"
    private const val MAX_AGE_MS = 14 * 86_400_000L
    private const val KEEP = 1000
    /** A title that couldn't be found by its name is looked for again after this. */
    private const val MISS_MS = 7 * 86_400_000L

    /** Something a title shares with others: a person in a role, a keyword or a genre. */
    class Tag(val role: String, val name: String, val tmdbId: Int = 0) {
        /** What's compared between titles: a person is the same person whatever they did. */
        val id get() = when (role) {
            "language" -> "l:$name"
            "country" -> "c:$name"
            "kw" -> "k:${name.lowercase(Locale.ROOT)}"
            "genre" -> "g:$name"
            else -> "p:$name"
        }
        val label get() = if (role == "language") Locale.forLanguageTag(name).getDisplayLanguage(Locale.ENGLISH) else name
    }

    class Info(
        /** "title:m329865" for a film, "title:t95396" for a show: the same key as a title's card. */
        val key: String,
        val title: String,
        val year: Int,
        val tags: List<Tag>,
        /** What TMDB recommends after it, by key. */
        val recs: List<String>,
        /** The installed-or-not apps that carry it where the TV is, as package names. */
        val pkgs: List<String>,
        val collection: Int,
        val vote: Double,
        val votes: Int,
        val popularity: Double,
        val backdrop: String?,
        val at: Long,
    ) {
        val movie get() = key.startsWith("title:m")
        val id get() = key.substringAfter("title:").drop(1).toInt()
    }

    /** One of a series of films, in the order they came out. */
    class Part(val key: String, val title: String, val date: String)

    // ---------- Finding a title by its name ----------

    private fun matchFile(ctx: Context) = File(ctx.filesDir, "matches.json")

    // Keep vowel signs and other meaningful marks in non-Latin scripts. Fold
    // Latin accents as before so existing matches and watch records still join.
    private val separator = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    internal fun norm(s: String): String {
        // Android's regular expressions can't name a script the way a computer's can, so this asks each letter.
        var latin = false
        val letters = Normalizer.normalize(s, Normalizer.Form.NFD).filter { c ->
            val mark = Character.getType(c).toByte().let {
                it == Character.NON_SPACING_MARK || it == Character.COMBINING_SPACING_MARK || it == Character.ENCLOSING_MARK
            }
            if (!mark) latin = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.LATIN
            !(mark && latin)
        }
        return Normalizer.normalize(letters, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            .replace("&", "and").replace(separator, " ").trim()
    }

    /** TMDB's search; a test puts its own answers here. */
    internal var search: (path: String, query: String) -> JSONObject = { path, q -> Tmdb.api(path, "query" to q) }

    @Volatile private var matchesHeld: JSONObject? = null

    /** What's been looked up by name, read once. */
    @Synchronized
    private fun matches(ctx: Context): JSONObject = matchesHeld
        ?: runCatching { JSONObject(matchFile(ctx).readText()) }.getOrDefault(JSONObject()).also { matchesHeld = it }

    private fun memoOf(name: String, series: Boolean?) = "${if (series == true) "t" else if (series == false) "m" else "?"}|${norm(name)}"

    /**
     * What's already known of [name] without asking: its key, "" when TMDB had no such title in the
     * past week, or null when it's yet to be asked.
     */
    fun known(ctx: Context, name: String, series: Boolean?): String? {
        if (norm(name).isEmpty()) return ""
        return synchronized(this) { matches(ctx).optJSONObject(memoOf(name, series)) }?.let { o ->
            o.optString("k").takeIf { it.isNotEmpty() || System.currentTimeMillis() - o.optLong("at") < MISS_MS }
        }
    }

    /**
     * The title called [name], if TMDB has one by exactly that name: its key, "" when it has none,
     * or null when TMDB couldn't be asked, so it's tried again. Near misses are left alone: a wrong
     * match would teach the wrong taste. [series] narrows it to shows or to films.
     */
    fun match(ctx: Context, name: String, series: Boolean?, failed: (Throwable) -> Unit = {}): String? {
        known(ctx, name, series)?.let { return it }
        val want = norm(name)
        val memo = memoOf(name, series)
        if (!Tmdb.on) return null
        val found = runCatching {
            val path = when (series) { true -> "search/tv"; false -> "search/movie"; null -> "search/multi" }
            val r = search(path, name).getJSONArray("results")
            (0 until r.length()).map(r::getJSONObject).firstOrNull { o ->
                val type = o.optString("media_type").ifEmpty { if (series == true) "tv" else "movie" }
                type in setOf("movie", "tv") && listOf("title", "name", "original_title", "original_name").any { norm(o.optString(it)) == want }
            }?.let { o ->
                val tv = o.optString("media_type").ifEmpty { if (series == true) "tv" else "movie" } == "tv"
                Details.key(!tv, o.getInt("id"))
            }
        }.onFailure { Log.w(TAG, "Title lookup failed: ${it.javaClass.simpleName}"); failed(it) }.getOrElse { return null }
        synchronized(this) {
            val all = matches(ctx)
            all.put(memo, JSONObject().put("k", found ?: "").put("at", System.currentTimeMillis()))
            matchFile(ctx).writeText(all.toString())
        }
        return found ?: ""
    }

    // ---------- A title's facts ----------

    private fun file(ctx: Context) = File(ctx.filesDir, "facts.json")
    @Volatile private var held: JSONObject? = null
    private var dirty = false

    @Synchronized
    private fun all(ctx: Context): JSONObject = held ?: runCatching { JSONObject(file(ctx).readText()) }.getOrDefault(JSONObject()).also { held = it }

    @Synchronized
    internal fun keep(ctx: Context, i: Info) {
        val a = all(ctx)
        a.put(i.key, toJson(i))
        if (a.length() > KEEP) {
            val old = a.keys().asSequence().toList().sortedBy { a.getJSONObject(it).optLong("at") }.take(a.length() - KEEP)
            old.forEach(a::remove)
        }
        dirty = true
    }

    /** Writes what's been learned since last time. Once at the end of a refresh, not after each title. */
    @Synchronized
    fun flush(ctx: Context) {
        if (!dirty) return
        val tmp = File(file(ctx).path + ".part")
        tmp.writeText(all(ctx).toString())
        tmp.renameTo(file(ctx))
        dirty = false
    }

    fun cached(ctx: Context, key: String): Info? = synchronized(this) { all(ctx).optJSONObject(key) }?.let { fromJson(key, it) }

    @Synchronized
    fun expire(ctx: Context, before: Long) {
        if (Upkeep.expire(all(ctx), before)) { dirty = true; flush(ctx) }
        val names = matches(ctx)
        if (Upkeep.expire(names, before)) matchFile(ctx).writeText(names.toString())
        val extra = runCatching { JSONObject(extraFile(ctx).readText()) }.getOrNull() ?: return
        if (Upkeep.expire(extra, before)) extraFile(ctx).writeText(extra.toString())
    }

    /** What's kept, or else asked for. An old answer still serves if TMDB can't be reached. Off the main thread. */
    fun get(ctx: Context, key: String, failed: (Throwable) -> Unit = {}): Info? {
        val old = cached(ctx, key)
        if (old != null && System.currentTimeMillis() - old.at < MAX_AGE_MS) return old
        return fetch(ctx, key, failed) ?: old
    }

    fun fetch(ctx: Context, key: String, failed: (Throwable) -> Unit = {}): Info? = runCatching {
        if (!Tmdb.on) return null
        val movie = key.startsWith("title:m")
        val id = key.substringAfter("title:").drop(1).toInt()
        val j = Tmdb.api(
            "${if (movie) "movie" else "tv"}/$id", "language" to Prefs.language,
            "append_to_response" to "credits,keywords,recommendations,watch/providers",
        )
        parse(key, j, movie, Prefs.region).also { keep(ctx, it) }
    }.onFailure { Log.w(TAG, "Title lookup failed: ${it.javaClass.simpleName}"); failed(it) }.getOrNull()

    internal fun parse(key: String, j: JSONObject, movie: Boolean, region: String): Info {
        val tags = ArrayList<Tag>()
        j.optString("original_language").takeIf { it.matches(Regex("[a-z]{2}")) && it != "xx" }
            ?.let { tags += Tag("language", it) }
        val origins = strings(j.optJSONArray("origin_country")).ifEmpty {
            j.optJSONArray("production_countries")?.let { countries ->
                List(countries.length()) { countries.optJSONObject(it)?.optString("iso_3166_1").orEmpty() }
            }.orEmpty()
        }
        origins.distinct().filter { it.matches(Regex("[A-Z]{2}")) }.take(3).forEach { tags += Tag("country", it) }
        val credits = j.optJSONObject("credits")
        credits?.optJSONArray("crew")?.let { crew ->
            var writers = 0
            for (n in 0 until crew.length()) {
                val c = crew.getJSONObject(n)
                val who = c.optString("name").ifBlank { continue }
                when (c.optString("job")) {
                    "Director" -> tags += Tag("director", who, c.optInt("id"))
                    "Director of Photography" -> tags += Tag("dp", who, c.optInt("id"))
                    "Original Music Composer" -> tags += Tag("music", who, c.optInt("id"))
                    "Screenplay", "Writer" -> if (writers++ < 2) tags += Tag("writer", who, c.optInt("id"))
                }
            }
        }
        j.optJSONArray("created_by")?.let { a -> for (n in 0 until a.length()) a.getJSONObject(n).optString("name").takeIf { it.isNotBlank() }?.let { tags += Tag("creator", it, a.getJSONObject(n).optInt("id")) } }
        credits?.optJSONArray("cast")?.let { cast -> for (n in 0 until minOf(4, cast.length())) cast.getJSONObject(n).optString("name").takeIf { it.isNotBlank() }?.let { tags += Tag("actor", it, cast.getJSONObject(n).optInt("id")) } }
        val kws = j.optJSONObject("keywords")?.let { it.optJSONArray("keywords") ?: it.optJSONArray("results") }
        if (kws != null) for (n in 0 until minOf(16, kws.length())) kws.getJSONObject(n).optString("name").takeIf { it.isNotBlank() }?.let { tags += Tag("kw", it, kws.getJSONObject(n).optInt("id")) }
        j.optJSONArray("genres")?.let { g -> for (n in 0 until g.length()) g.getJSONObject(n).optString("name").takeIf { it.isNotBlank() }?.let { tags += Tag("genre", it) } }
        val recs = ArrayList<String>()
        j.optJSONObject("recommendations")?.optJSONArray("results")?.let { r ->
            for (n in 0 until minOf(12, r.length())) {
                val o = r.getJSONObject(n)
                val tv = o.optString("media_type").ifEmpty { if (movie) "movie" else "tv" } == "tv"
                recs += Details.key(!tv, o.getInt("id"))
            }
        }
        val pkgs = ArrayList<String>()
        j.optJSONObject("watch/providers")?.optJSONObject("results")?.optJSONObject(region)?.optJSONArray("flatrate")?.let { f ->
            for (n in 0 until f.length()) Tmdb.pkgOf(f.getJSONObject(n).optInt("provider_id"))?.let { if (it !in pkgs) pkgs += it }
        }
        val date = j.optString(if (movie) "release_date" else "first_air_date")
        return Info(
            key, plain(j.optString(if (movie) "title" else "name")), date.take(4).toIntOrNull() ?: 0,
            tags.distinctBy { it.role + it.name }, recs, pkgs,
            j.optJSONObject("belongs_to_collection")?.optInt("id") ?: 0,
            j.optDouble("vote_average", 0.0), j.optInt("vote_count", 0), j.optDouble("popularity", 0.0),
            j.optString("backdrop_path").takeIf { it.startsWith("/") }, System.currentTimeMillis(),
        )
    }

    private fun toJson(i: Info) = JSONObject().put("originChecked", true)
        .put("t", i.title).put("y", i.year)
        .put("g", JSONArray().apply { i.tags.forEach { put(JSONArray().put(it.role).put(it.name).put(it.tmdbId)) } })
        .put("r", JSONArray(i.recs)).put("p", JSONArray(i.pkgs)).put("c", i.collection)
        .put("v", i.vote).put("n", i.votes).put("pop", i.popularity).put("b", i.backdrop ?: "").put("at", i.at)

    private fun strings(a: JSONArray?) = List(a?.length() ?: 0) { a!!.getString(it) }

    private fun fromJson(key: String, o: JSONObject): Info {
        val g = o.optJSONArray("g") ?: JSONArray()
        return Info(
            key, o.optString("t"), o.optInt("y"),
            List(g.length()) { g.getJSONArray(it).let { t -> Tag(t.getString(0), t.getString(1), t.optInt(2)) } },
            strings(o.optJSONArray("r")), strings(o.optJSONArray("p")), o.optInt("c"),
            o.optDouble("v"), o.optInt("n"), o.optDouble("pop"), o.optString("b").ifEmpty { null },
            // Keep older facts usable while refreshing them within the daily allowance.
            if (!o.optBoolean("originChecked") || g.optJSONArray(0)?.length() == 2) 0L else o.optLong("at"),
        )
    }

    // ---------- Series of films, keywords and lists by keyword ----------

    private fun extraFile(ctx: Context) = File(ctx.filesDir, "facts-extra.json")

    /** Small answers kept by name for a week: series of films, keyword ids, lists by keyword. */
    private fun <T> memo(ctx: Context, name: String, read: (JSONObject) -> T, ask: () -> JSONObject?): T? {
        val all = synchronized(this) { runCatching { JSONObject(extraFile(ctx).readText()) }.getOrDefault(JSONObject()) }
        all.optJSONObject(name)?.takeIf { System.currentTimeMillis() - it.optLong("at") < MAX_AGE_MS / 2 }?.let { return read(it) }
        val got = runCatching { ask() }.onFailure { Log.w(TAG, "Title lookup failed: ${it.javaClass.simpleName}") }.getOrNull()
            ?: return all.optJSONObject(name)?.let(read)
        got.put("at", System.currentTimeMillis())
        synchronized(this) {
            val a = runCatching { JSONObject(extraFile(ctx).readText()) }.getOrDefault(JSONObject())
            a.put(name, got)
            extraFile(ctx).writeText(a.toString())
        }
        return read(got)
    }

    /** The films in a series, released ones only, in the order they came out. */
    fun collection(ctx: Context, id: Int): List<Part> = memo(ctx, "col:$id", { o ->
        val a = o.optJSONArray("parts") ?: JSONArray()
        List(a.length()) { a.getJSONObject(it).let { p -> Part(p.getString("k"), p.getString("t"), p.getString("d")) } }
    }) {
        val r = Tmdb.api("collection/$id", "language" to Prefs.language).getJSONArray("parts")
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        val parts = (0 until r.length()).map(r::getJSONObject)
            .filter { it.optString("release_date").let { d -> d.isNotEmpty() && d <= today } }
            .sortedBy { it.optString("release_date") }
        JSONObject().put("parts", JSONArray().apply {
            parts.forEach { put(JSONObject().put("k", Details.key(true, it.getInt("id"))).put("t", plain(it.optString("title"))).put("d", it.optString("release_date"))) }
        })
    }.orEmpty()

    /** TMDB's id for a keyword, by its exact name. */
    fun keyword(ctx: Context, name: String): Int? = memo(ctx, "kw:$name", { it.optInt("id").takeIf { id -> id > 0 } }) {
        val r = Tmdb.api("search/keyword", "query" to name).getJSONArray("results")
        val hit = (0 until r.length()).map(r::getJSONObject).firstOrNull { it.optString("name").equals(name, ignoreCase = true) }
        JSONObject().put("id", hit?.optInt("id") ?: 0)
    }

    /** Popular films about any of [keywords] on the given services, by key. */
    fun about(ctx: Context, keywords: List<Int>, providers: List<Int>): List<String> {
        if (keywords.isEmpty() || providers.isEmpty()) return emptyList()
        val name = "about:${keywords.joinToString("|")}:${providers.sorted().joinToString("|")}:${Prefs.region}"
        return memo(ctx, name, { o -> strings(o.optJSONArray("k")) }) {
            val r = Tmdb.api(
                "discover/movie", "with_keywords" to keywords.joinToString("|"), "with_watch_providers" to providers.joinToString("|"),
                "watch_region" to Prefs.region, "sort_by" to "popularity.desc", "include_adult" to "false", "vote_count.gte" to "200",
            ).getJSONArray("results")
            JSONObject().put("k", JSONArray().apply { for (n in 0 until minOf(8, r.length())) put(Details.key(true, r.getJSONObject(n).getInt("id"))) })
        }.orEmpty()
    }

    /** A chat show someone was a guest on. Those are the most popular credits most actors have, and say nothing about their work. */
    private fun guest(o: JSONObject): Boolean {
        val skip = Tmdb.SKIP_GENRES.split(',').map(String::toInt)
        val genres = o.optJSONArray("genre_ids")
        return o.optString("character").startsWith("Self") || (0 until (genres?.length() ?: 0)).any { genres!!.optInt(it) in skip }
    }

    /** Discover supports people on films only. For shows, use TV credits and
     * require regional service availability in the same facts check as other candidates. */
    internal fun discover(
        ctx: Context, people: List<Int>, themes: List<Int>, providers: List<Int>,
        languages: List<String> = emptyList(),
        api: (String, Map<String, String>) -> JSONObject = { path, params -> Tmdb.api(path, *params.toList().toTypedArray()) },
    ): List<String> {
        if (providers.isEmpty()) return emptyList()
        val services = providers.distinct().sorted().joinToString("|")
        fun query(path: String, filter: String, ids: List<Any>): List<String> {
            if (ids.isEmpty()) return emptyList()
            val values = ids.map { it.toString() }.distinct().sorted().joinToString("|")
            val key = "discover:$path:$filter:$values:$services:${Prefs.region}"
            return memo(ctx, key, { strings(it.optJSONArray("k")) }) {
                val credits = filter.isEmpty()
                val params = if (credits) emptyMap() else mapOf(filter to values,
                    "with_watch_providers" to services, "watch_region" to Prefs.region,
                    "include_adult" to "false", "sort_by" to "popularity.desc") +
                    if (path == "discover/tv") mapOf("without_genres" to Tmdb.SKIP_GENRES) else emptyMap()
                val doc = api(path, params)
                val keys = (if (credits) listOf("cast", "crew") else listOf("results")).flatMap { field ->
                    val list = doc.optJSONArray(field) ?: return@flatMap emptyList()
                    List(list.length()) { list.getJSONObject(it) }
                }.filter { it.optInt("id") > 0 && !it.optBoolean("adult") && !(credits && guest(it)) }
                    .sortedByDescending { it.optDouble("popularity", 0.0) }
                    .map { Details.key(path == "discover/movie", it.getInt("id")) }.distinct().take(8)
                JSONObject().put("k", JSONArray(keys))
            }.orEmpty()
        }
        val groups = listOf(query("discover/movie", "with_people", people),
            query("discover/movie", "with_keywords", themes), query("discover/tv", "with_keywords", themes)) +
            languages.distinct().take(2).map { query("discover/movie", "with_original_language", listOf(it)) } +
            people.take(2).map { query("person/$it/tv_credits", "", listOf(it)) }
        return (0..7).flatMap { n -> groups.mapNotNull { it.getOrNull(n) } }.distinct()
    }

    /** Drops what's kept, after the key or the country changes. */
    fun forget(ctx: Context) = synchronized(this) { held = null; matchesHeld = null; dirty = false; file(ctx).delete(); extraFile(ctx).delete() }
}
