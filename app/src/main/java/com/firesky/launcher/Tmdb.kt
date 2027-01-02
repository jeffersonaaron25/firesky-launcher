package com.firesky.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * New and popular films and shows on your services, with their art. TMDB supplies the titles and
 * pictures, and which service has them. Wikidata supplies each service's own ID where it knows one,
 * which lets Play/Pause go straight to the show. Checked once a day.
 */
object Tmdb {
    private const val TAG = "FireSkyTitles"
    private const val API = "https://api.themoviedb.org/3/"
    private const val PER_LIST = 6
    private const val NEUTRAL = 0xFF6A6A78.toInt()
    /** A selected Tonight card is about this many pixels wide on a 1080p screen. */
    private const val CARD_PX = 400
    private const val NEW_DAYS = 60
    /** News, reality, soap and talk: not what a home screen should lead with. */
    internal const val SKIP_GENRES = "10763,10764,10766,10767"

    val on get() = Prefs.tmdbKey.isNotBlank()

    class Item(
        val id: Int, val movie: Boolean, val title: String, val isNew: Boolean,
        val pkg: String, val backdrop: String, val popularity: Double, val link: String?,
    ) {
        val key get() = "title:${if (movie) "m" else "t"}$id"
    }

    private class Service(val pkg: String, val provider: Int, val tvProp: String, val movieProp: String, val link: (Boolean, String) -> String?)

    private val disneyId = Regex("entity-[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val peacockId = Regex("(movies|tv)/[a-z0-9-]+")
    private val SERVICES = listOf(
        Service("com.disney.disneyplus", 337, "P13902", "P13902") { _, id ->
            if (disneyId.matches(id)) "https://www.disneyplus.com/browse/$id" else null
        },
        Service("com.peacocktv.peacockandroid", 386, "P11815", "P11815") { movie, id ->
            if (peacockId.matches(id) && movie == id.startsWith("movies/")) "https://www.peacocktv.com/stream-$id" else null
        },
        // Paramount's Wikidata property is for videos. Neither sample resolved to a title page.
        Service("com.cbs.ott", 531, "", "") { _, _ -> null },
        Service("com.netflix.ninja", 8, "P1874", "P1874") { _, id -> "https://www.netflix.com/title/$id" },
        Service("com.apple.atve.amazon.appletv", 350, "P9751", "P9586") { m, id -> "https://tv.apple.com/${Prefs.region.lowercase()}/${if (m) "movie" else "show"}/x/$id" },
        Service("com.amazon.firebat", 9, "P8055", "P8055") { _, id -> "https://watch.amazon.com/detail?asin=$id" },
        Service("com.hbo.hbonow", 1899, "P8298", "P8298") { _, id -> "https://play.hbomax.com/$id" },
        Service("com.hulu.plus", 15, "P6467", "P6466") { m, id -> "https://www.hulu.com/${if (m) "movie" else "series"}/$id" },
    )

    /**
     * The best few titles to show. Services you use most go first and take turns, so one service
     * can't fill the row. Within a service, what's new comes before what's merely popular.
     */
    fun pick(items: List<Item>, useMinutes: Map<String, Double>, hidden: Set<String>, n: Int): List<Item> {
        val perService = items
            .filter { it.key !in hidden }
            .distinctBy { it.key }
            .groupBy { it.pkg }
            .mapValues { (_, l) -> ArrayDeque(l.sortedWith(compareBy<Item> { !it.isNew }.thenByDescending { it.popularity })) }
        val order = perService.keys.sortedByDescending { useMinutes[it] ?: 0.0 }
        val out = ArrayList<Item>()
        val seen = HashSet<String>()
        while (out.size < n) {
            var any = false
            for (s in order) {
                val q = perService.getValue(s)
                while (q.isNotEmpty()) {
                    val i = q.removeFirst()
                    // The same show can be on two services; it appears once.
                    if (seen.add(i.key)) { out += i; any = true; break }
                }
                if (out.size == n) break
            }
            if (!any) break
        }
        return out
    }

    /** Said without the address, which has the TMDB key in it. */
    private class Refused(code: Int) : java.io.IOException("HTTP $code")
    private class Declined(code: String) : java.io.IOException(code.filter { it.isLetterOrDigit() || it in "-_" }.take(60))

    /** No answer came at all: no network, rather than TMDB saying no. */
    internal fun unreached(e: Throwable) = e is java.io.IOException && e !is Refused

    private fun get(url: String, agent: String = "FireSky/0.1", quick: Boolean = false): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = if (quick) 2000 else 10_000
        c.readTimeout = if (quick) 2500 else 15_000
        c.setRequestProperty("User-Agent", agent)
        if (c.responseCode >= 400) throw Refused(c.responseCode)
        return c.inputStream.use { it.bufferedReader().readText() }
    }

    // Standalone subscription tiers only. Amazon and Roku channels have separate apps.
    private val tiers = mapOf(386 to listOf(386, 387), 531 to listOf(531, 2303, 2616))
    fun pkgOf(provider: Int): String? = when (provider) {
        119 -> "com.amazon.firebat"
        else -> SERVICES.firstOrNull { it.provider == provider || tiers[it.provider]?.contains(provider) == true }?.pkg
    }

    internal fun providersOf(pkg: String): List<Int> = providerOf(pkg)?.let { tiers[it] ?: listOf(it) }.orEmpty()

    /** TMDB's number for an app's service. */
    fun providerOf(pkg: String): Int? = SERVICES.firstOrNull { it.pkg == pkg }?.provider

    /** Direct links into each title's app, from Wikidata, where it knows the app's own ID. */
    fun linksFor(items: List<Item>, quick: Boolean = false): Map<String, String> {
        val links = serviceLinks(items, quick)
        return items.mapNotNull { i -> links[i.pkg + i.key]?.let { i.key to it } }.toMap()
    }

    /** Group by title across all providers. A film available in three apps is one
     * search term, but its three different links must stay attached to their apps. */
    internal fun serviceLinks(
        items: List<Item>, quick: Boolean = false,
        request: (String) -> JSONObject = { JSONObject(get(it, quick = quick)) },
    ): Map<String, String> {
        val ask = items.filter { i -> SERVICES.any { it.pkg == i.pkg && it.movieProp.isNotEmpty() } }
            .distinctBy { it.pkg + it.key }
        val out = HashMap<String, String>()
        val pending = ask.filter { i ->
            val known = Links.known(i.pkg + i.key)
            if (known != null) out[i.pkg + i.key] = known
            known == null
        }
        for (batch in pending.groupBy { it.key }.values.chunked(50)) {
            val group = batch.flatten()
            runCatching { links(group, request) }.onSuccess { found ->
                out += found
                Links.keep(group.associate { (it.pkg + it.key) to found[it.pkg + it.key].orEmpty() })
            }.onFailure {
                if (!quick) owed = owed + group
                Log.w(TAG, "no links: ${if (it is Refused || it is Declined) it.message else it.javaClass.simpleName}")
            }
        }
        return out.filterValues { it.isNotEmpty() }
    }

    /** Titles Wikidata wouldn't say anything about just now. */
    @Volatile private var owed = emptyList<Item>()
    val owing get() = owed.isNotEmpty()

    /** Asks about them again. What's found is kept in [Links], where the cards look. */
    fun askAgain() {
        val items = owed
        owed = emptyList()
        serviceLinks(items)
    }

    internal fun api(path: String, vararg q: Pair<String, String>, quick: Boolean = false): JSONObject {
        val query = (q.toList() + ("api_key" to Prefs.tmdbKey))
            .joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        return JSONObject(get("$API$path?$query", quick = quick))
    }

    private fun list(s: Service, movie: Boolean, since: String?): List<Item> {
        val q = mutableListOf(
            "watch_region" to Prefs.region, "with_watch_providers" to providersOf(s.pkg).joinToString("|"),
            "sort_by" to "popularity.desc", "include_adult" to "false", "language" to Prefs.language,
        )
        if (since != null) q += (if (movie) "primary_release_date.gte" else "first_air_date.gte") to since
        if (!movie) q += "without_genres" to SKIP_GENRES
        val r = api(if (movie) "discover/movie" else "discover/tv", *q.toTypedArray()).getJSONArray("results")
        val out = ArrayList<Item>()
        for (i in 0 until r.length()) {
            val o = r.getJSONObject(i)
            val art = o.optString("backdrop_path").takeIf { it.startsWith("/") } ?: continue
            out += Item(o.getInt("id"), movie, plain(o.optString(if (movie) "title" else "name")), since != null, s.pkg, art, o.optDouble("popularity", 0.0), null)
            if (out.size == PER_LIST) break
        }
        return out
    }

    /** Asks Wikidata which of these titles it knows their service's own ID for: two requests, whatever the services. */
    private fun links(items: List<Item>, request: (String) -> JSONObject): Map<String, String> {
        if (items.isEmpty()) return emptyMap()
        val wiki = "https://www.wikidata.org/w/api.php?format=json&action="
        val search = items.distinctBy { it.key }.joinToString("|") { "${if (it.movie) "P4947" else "P4983"}=${it.id}" }
        // Wikidata turns a request down with a plain 200 and an error inside.
        fun ask(url: String) = request(url).also { o -> o.optJSONObject("error")?.let { throw Declined(it.optString("code")) } }
        val hits = ask("${wiki}query&list=search&srlimit=50&srsearch=${URLEncoder.encode("haswbstatement:$search", "UTF-8")}")
            .getJSONObject("query").getJSONArray("search")
        if (hits.length() == 0) return emptyMap()
        val ids = List(hits.length()) { hits.getJSONObject(it).getString("title") }.joinToString("|")
        val ents = ask("${wiki}wbgetentities&props=claims&ids=${URLEncoder.encode(ids, "UTF-8")}").getJSONObject("entities")
        val out = HashMap<String, String>()
        for (q in ents.keys()) {
            val c = ents.getJSONObject(q).optJSONObject("claims") ?: continue
            fun first(p: String) = c.optJSONArray(p)?.optJSONObject(0)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value")
            val tv = first("P4983"); val movie = first("P4947")
            for (it in items) {
                val s = SERVICES.firstOrNull { s -> s.pkg == it.pkg } ?: continue
                val mine = if (it.movie) movie == it.id.toString() else tv == it.id.toString()
                if (!mine) continue
                first(if (it.movie) s.movieProp else s.tvProp)?.let { v -> s.link(it.movie, v)?.let { url -> out[it.pkg + it.key] = url } }
            }
        }
        return out
    }

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "titles.json")
    private fun artDir(ctx: Context) = File(ctx.filesDir, "art").apply { mkdirs() }

    /** A preview may use a completed download, never a partial file or a network request. */
    fun cachedArt(ctx: Context, name: String) = File(artDir(ctx), name).takeIf { it.isFile }

    private fun toJson(items: List<Item>) = JSONArray().apply {
        items.forEach {
            put(JSONObject().put("id", it.id).put("movie", it.movie).put("title", it.title).put("new", it.isNew)
                .put("pkg", it.pkg).put("art", it.backdrop).put("pop", it.popularity).put("link", it.link ?: ""))
        }
    }

    private fun fromJson(a: JSONArray) = List(a.length()) {
        val o = a.getJSONObject(it)
        Item(o.getInt("id"), o.getBoolean("movie"), plain(o.getString("title")), o.getBoolean("new"), o.getString("pkg"),
            o.getString("art"), o.getDouble("pop"), o.getString("link").ifBlank { null })
    }

    /** The titles as last read or fetched, so coming home doesn't read and parse the file each time. */
    @Volatile private var held: List<Item>? = null

    fun cached(ctx: Context): List<Item> = held
        ?: runCatching { fromJson(JSONArray(cacheFile(ctx).readText())) }.getOrDefault(emptyList()).also { if (it.isNotEmpty()) held = it }

    fun stale(ctx: Context) = Passed.today(cacheFile(ctx).lastModified()) != Passed.today()

    /** Drops what's kept, after the key or the country changes. */
    fun forget(ctx: Context) { held = null; cacheFile(ctx).delete(); Links.forget() }

    /** The day's list is replaced whole, so its age is the file's. Pictures too. */
    fun expire(ctx: Context, before: Long) {
        if (cacheFile(ctx).lastModified() in 1 until before) { held = null; cacheFile(ctx).delete() }
        artDir(ctx).listFiles()?.filter { it.lastModified() < before }?.forEach { it.delete() }
    }

    /** Fetches today's titles. One service failing doesn't lose the others. */
    fun refresh(ctx: Context, installed: Set<String>): List<Item>? {
        if (!on) return null
        val since = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() - NEW_DAYS * 86_400_000L))
        val candidates = ArrayList<Item>()
        for (s in SERVICES) {
            if (s.pkg !in installed) continue
            runCatching {
                val found = list(s, false, since) + list(s, true, since) + list(s, false, null) + list(s, true, null)
                candidates += found.distinctBy { it.key }
            }.onFailure { Log.w(TAG, "couldn't load ${s.pkg}: ${it.javaClass.simpleName}") }
        }
        if (candidates.isEmpty()) return null
        val ids = serviceLinks(candidates)
        val all = candidates.map { Item(it.id, it.movie, it.title, it.isNew, it.pkg, it.backdrop, it.popularity, ids[it.pkg + it.key]) }
        cacheFile(ctx).writeText(toJson(all).toString())
        held = all
        Log.i(TAG, "loaded ${all.size} titles, ${all.count { it.link != null }} with direct links")
        return all
    }

    /** The picture on disk, fetched the first time it's needed. */
    fun art(ctx: Context, backdrop: String): File? = fetch(ctx, "https://image.tmdb.org/t/p/w1280$backdrop", backdrop.trimStart('/'))

    /** Any picture, kept on disk under [name] alongside TMDB's. */
    fun fetch(ctx: Context, url: String, name: String): File? = runCatching {
        val f = File(artDir(ctx), name)
        if (!f.exists()) {
            val tmp = File(f.path + ".part")
            URL(url).openStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(f)
            trim(ctx)
        }
        f
    }.getOrNull()

    private fun trim(ctx: Context) {
        artDir(ctx).listFiles()?.sortedByDescending { it.lastModified() }?.drop(80)?.forEach { it.delete() }
    }

    class CardArt(val thumb: ImageBitmap, val accent: Int)

    /**
     * Whether a title's lettering will read on a dark page: what's drawn, not the clear around it, has
     * to be bright in some colour. Red lettering is fine; black or navy lettering isn't.
     */
    fun light(b: android.graphics.Bitmap): Boolean {
        val small = android.graphics.Bitmap.createScaledBitmap(b, 64, (64 * b.height / b.width.coerceAtLeast(1)).coerceIn(4, 64), true)
        val px = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        if (small !== b) small.recycle()
        var lum = 0.0; var n = 0.0
        for (p in px) {
            val a = (p ushr 24) / 255.0
            if (a < .5) continue
            lum += a * maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) / 255; n += a
        }
        return n > 0 && lum / n > .45
    }

    /** The colour a picture is known for: its most vivid tones, averaged. */
    fun accent(px: IntArray): Int {
        var r = 0.0; var g = 0.0; var b = 0.0; var total = 0.0
        for (p in px) {
            val pr = p shr 16 and 255; val pg = p shr 8 and 255; val pb = p and 255
            val hi = maxOf(pr, pg, pb); val lo = minOf(pr, pg, pb)
            if (hi < 40) continue
            val sat = (hi - lo) / hi.toDouble()
            val w = sat * sat * (hi / 255.0)
            r += pr * w; g += pg * w; b += pb * w; total += w
        }
        if (total < px.size * .01) return NEUTRAL
        return (0xFF shl 24) or ((r / total).toInt() shl 16) or ((g / total).toInt() shl 8) or (b / total).toInt()
    }

    /** A card-sized copy and its colour. The art stays on the card; the backdrop only takes the colour. */
    fun card(f: File): CardArt? = runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, size)
        // Halved only while that still leaves enough for a selected card on a 1080p screen.
        var sample = 1
        while (size.outWidth / (sample * 2) >= CARD_PX) sample *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }) ?: return null
        val small = android.graphics.Bitmap.createScaledBitmap(b, 32, 18, true)
        val px = IntArray(32 * 18)
        small.getPixels(px, 0, 32, 0, 0, 32, 18)
        if (small !== b) small.recycle()
        CardArt(b.asImageBitmap(), accent(px))
    }.getOrNull()

    /** Art for something Kodi is playing, found by its title and remembered. */
    fun find(ctx: Context, title: String): String? {
        if (!on) return null
        val p = ctx.getSharedPreferences("titles", Context.MODE_PRIVATE)
        p.getString("art:$title", null)?.let { return it.ifBlank { null } }
        return runCatching {
            val r = api("search/multi", "query" to title).getJSONArray("results")
            val hit = (0 until r.length()).map(r::getJSONObject).firstOrNull { it.optString("backdrop_path").startsWith("/") }
            val art = hit?.getString("backdrop_path")
            p.edit().putString("art:$title", art ?: "").apply()
            art
        }.getOrNull()
    }
}
