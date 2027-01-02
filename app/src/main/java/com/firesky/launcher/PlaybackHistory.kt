package com.firesky.launcher

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Local media-session fallback for players without a Fire TV Continue list.
 * Keep at most one unnamed position per app. Never store stream URLs or tokens. */
internal object PlaybackHistory {
    private const val LIMIT = 12
    private const val WEEK = 7 * 86_400_000L
    private const val SHORT = 12 * 3_600_000L
    private val episode = Regex("""(?i)\bS(?:eason)?\s*(\d{1,3})\s*[,•·-]?\s*E(?:pisode)?\s*(\d{1,4})\b""")
    private val artWorker = ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(2),
        ThreadPoolExecutor.DiscardOldestPolicy())

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("resume", Context.MODE_PRIVATE)

    /** Read the pre-1.18 position until the first new report. */
    private fun records(ctx: Context): List<JSONObject> {
        val p = prefs(ctx)
        val raw = p.getString("recent", null)
        if (raw == null) {
            val pkg = p.getString("pkg", null) ?: return emptyList()
            return listOf(JSONObject().put("pkg", pkg).put("at", p.getLong("at", 0))
                .put("pos", p.getLong("pos", 0)).put("dur", p.getLong("dur", 0)))
        }
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return List(array.length()) { array.optJSONObject(it) }.filterNotNull()
    }

    private fun live(r: JSONObject, now: Long): Boolean {
        val age = now - r.optLong("at")
        val dur = r.optLong("dur")
        val ttl = if (r.has("title") && (dur >= 20 * 60_000L || r.optInt("episode") > 0)) WEEK else SHORT
        return age in 0..ttl && (dur <= 0 || r.optLong("pos") <= dur - 180_000)
    }

    fun unnamed(ctx: Context, now: Long = System.currentTimeMillis()) = records(ctx)
        .filter { !it.has("title") && live(it, now) }.map {
            Resume.Info(it.getString("pkg"), it.getLong("pos"), it.getLong("dur"), it.getLong("at"))
        }

    fun named(ctx: Context, now: Long): List<Watching.Item> = records(ctx)
        .filter { it.has("title") && live(it, now) }.map {
            val title = it.getString("title")
            val pkg = it.getString("pkg")
            val series = it.optInt("season") > 0 || it.getLong("dur") in 1L until 70 * 60_000L
            val key = Facts.known(ctx, title, series)?.takeIf { k -> k.isNotEmpty() }
            Watching.Item(pkg, it.getString("id"), title,
                it.optInt("season").takeIf { n -> n > 0 }, it.optInt("episode").takeIf { n -> n > 0 },
                null, null, 0, key?.let { k -> Links.to(pkg, k) }, it.getLong("pos"), it.getLong("dur"), it.getLong("at"), key)
        }

    private fun titleOf(meta: MediaMetadata?) = (meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.ifBlank { null }
        ?: meta?.getString(MediaMetadata.METADATA_KEY_TITLE))?.trim()?.take(180)?.takeIf { it.isNotBlank() }?.let(::plain)

    private fun episodeOf(meta: MediaMetadata?) = episode.find(meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty())

    /** Whether [now] names a different film or episode from [before], rather than adding to what was known. */
    fun another(before: MediaMetadata?, now: MediaMetadata): Boolean {
        val was = titleOf(before) ?: return false
        val title = titleOf(now) ?: return false
        if (was != title) return true
        val from = episodeOf(before) ?: return false
        val to = episodeOf(now) ?: return false
        return from.groupValues.drop(1).map(String::toInt) != to.groupValues.drop(1).map(String::toInt)
    }

    private fun art(ctx: Context, id: String) = File(ctx.cacheDir, "resume-$id.jpg")
    fun picture(ctx: Context, item: Watching.Item): File? =
        if (item.id.startsWith("session-") && item.id.matches(Regex("session-[0-9a-f-]{36}")))
            art(ctx, item.id).takeIf { it.isFile } else null

    @Synchronized
    fun save(ctx: Context, pkg: String, pos: Long, duration: Long, meta: MediaMetadata?, now: Long) {
        val before = records(ctx)
        val old = before.filter { live(it, now) }
        // Netflix and Kodi have first-party title records. Don't infer titles from
        // web pages, music players or short clips without an episode label.
        val ep = episodeOf(meta)
        val named = pkg in Taste.VIDEO && pkg != "com.netflix.ninja" && pkg != Kodi.PKG &&
            (duration == 0L || duration >= 20 * 60_000L || ep != null)
        val title = if (named) titleOf(meta) else null
        val season = ep?.takeIf { title != null }?.groupValues?.get(1)?.toIntOrNull()
        val number = ep?.takeIf { title != null }?.groupValues?.get(2)?.toIntOrNull()
        val previous = old.firstOrNull { it.optString("pkg") == pkg && it.optString("title") == title.orEmpty() }
        val same = previous?.takeIf { number == null || (it.optInt("season") == season && it.optInt("episode") == number) }
        val dur = duration.takeIf { it > 0 } ?: same?.optLong("dur") ?: 0L
        // Repeated metadata notifications are not fresh viewing days.
        val at = if (same != null && same.optLong("pos") == pos) same.optLong("at") else now
        val id = same?.optString("id")?.ifBlank { null } ?: "session-" + UUID.randomUUID()
        val record = JSONObject().put("pkg", pkg).put("id", id).put("pos", pos).put("dur", dur)
            .put("title", title).put("at", at).put("season", season ?: same?.optInt("season"))
            .put("episode", number ?: same?.optInt("episode"))
        val next = old.filterNot { it === previous || it.optString("pkg") == pkg && !it.has("title") }
            .toMutableList()
        if (live(record, now)) next.add(0, record)
        val keep = next.sortedByDescending { it.optLong("at") }.take(LIMIT)
        prefs(ctx).edit().putString("recent", JSONArray(keep).toString())
            .remove("pkg").remove("pos").remove("dur").remove("at").apply()
        val remove = before.filter { r -> r.has("title") && keep.none { it.optString("id") == r.optString("id") } }
        val bitmap = if (title != null && record in keep) meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) else null
        if (bitmap != null || remove.isNotEmpty()) artWorker.execute {
            remove.forEach { art(ctx, it.optString("id")).delete() }
            if (bitmap != null) runCatching {
                val file = art(ctx, id)
                if (!file.exists() && !bitmap.isRecycled) {
                    val ratio = minOf(1f, 640f / maxOf(bitmap.width, bitmap.height))
                    val small = Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1),
                        (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
                    val tmp = File(file.path + ".part")
                    tmp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    tmp.renameTo(file)
                }
            }
        }
    }
}
