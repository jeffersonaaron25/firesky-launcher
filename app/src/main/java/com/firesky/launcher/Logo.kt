package com.firesky.launcher

import androidx.compose.ui.graphics.ImageBitmap

sealed interface Logo {
    data object Unloaded : Logo
    data object Text : Logo
    class Ready(val image: ImageBitmap) : Logo
}

/** Shared by Info and Finish by. Only decoded results enter the cache, so an absent
 * file can still be found later. Keep disk and bitmap work outside the lock. */
internal class LogoCache {
    private val entries = object : LinkedHashMap<String, Logo>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Logo>) = size > 12
    }

    @Synchronized operator fun get(path: String): Logo = entries[path] ?: Logo.Unloaded

    @Synchronized operator fun set(path: String, image: ImageBitmap?) {
        entries[path] = image?.let(Logo::Ready) ?: Logo.Text
    }
}
