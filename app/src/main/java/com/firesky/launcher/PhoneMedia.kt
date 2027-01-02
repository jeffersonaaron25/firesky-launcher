package com.firesky.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Small inline images travel inside the sealed reply. Never accept image paths from a phone. */
internal object PhoneMedia {
    private val icons = WeakHashMap<ImageBitmap, String>()

    private fun Bitmap.encode(icon: Boolean): String? {
        val width = if (icon) 144 else 384
        val bitmap = if (this.width <= width) this else Bitmap.createScaledBitmap(
            this, width, (height * width / this.width).coerceAtLeast(1), true)
        val data = ByteArrayOutputStream()
        val format = if (icon) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        if (!bitmap.compress(format, 78, data) || data.size() > 36_000) return null
        return "data:image/" + (if (icon) "png" else "jpeg") + ";base64," +
            Base64.getEncoder().encodeToString(data.toByteArray())
    }

    fun icon(image: ImageBitmap) = synchronized(icons) {
        icons[image] ?: image.asAndroidBitmap().encode(true)?.also { icons[image] = it }
    }

    suspend fun tiles(cards: List<Card>, apps: Map<String, AppEntry>) = withContext(Dispatchers.IO) {
        var budget = 512_000
        JSONArray(cards.map { c ->
            val result = JSONObject().put("ref", c.pkg ?: "input-${c.port}").put("title", c.title).put("input", c.port)
            val icon = apps[c.pkg]?.icon
            if (icon != null && budget > 0) {
                val png = PhoneMedia.icon(icon)
                if (png != null && png.length <= budget) {
                    result.put("icon", png)
                    budget -= png.length
                }
            }
            result
        })
    }

    fun thumbnail(ctx: Context, image: ImageBitmap?, path: String?): String? {
        val bitmap = image?.asAndroidBitmap() ?: run {
            val name = path?.trimStart('/')?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+[.]jpg")) } ?: return null
            val file = Tmdb.cachedArt(ctx, name) ?: return null
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 2 })
        }
        return bitmap?.encode(false)
    }

    fun summary(out: JSONObject, info: Details.Info?) {
        if (info == null) return
        out.put("year", info.years).put("length", info.length).put("rated", info.rated)
            .put("genres", info.genres.joinToString(" · ")).put("overview", info.overview.take(1800))
    }

    /** Only a tap on Info can ask for fresh details. Keep trailer IDs and links on the TV. */
    suspend fun details(ctx: Context, t: PhoneTitle, youtube: Boolean): JSONObject = withContext(Dispatchers.IO) {
        val out = JSONObject()
        val id = t.key.drop(7).toIntOrNull() ?: return@withContext out
        val info = Details.get(ctx, t.key.startsWith("title:m"), id) ?: return@withContext out
        summary(out, info)
        out.put("cast", info.cast.joinToString(", ")).put("by", info.by)
            .put("trailer", youtube && trailer(info) != null)
        if (info.votes > 0) out.put("score", info.score)
        out
    }

    fun trailer(info: Details.Info?) = info?.takeIf {
        it.trailer?.matches(Regex("[a-zA-Z0-9_-]{11}")) == true
    }?.trailerLink
}
