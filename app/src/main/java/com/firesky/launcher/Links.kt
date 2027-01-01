package com.firesky.launcher

import android.content.Context
import android.content.SharedPreferences

/**
 * Direct links into the apps, as Wikidata last gave them. It answers a few requests at a time and then
 * turns an address down for a while, so what it has said is kept on the TV, and only titles that are
 * new to FireSky are asked about. One it had no link for is asked about again after a week.
 */
internal object Links {
    private const val LINK_DAYS = 60
    private const val NONE_DAYS = 7
    @Volatile private var store: SharedPreferences? = null

    fun init(c: Context) { store = c.applicationContext.getSharedPreferences("links", Context.MODE_PRIVATE) }

    private fun today() = System.currentTimeMillis() / 86_400_000L

    private fun read(value: String?): String? {
        val link = value?.substringAfter('|') ?: return null
        val age = today() - (value.substringBefore('|').toLongOrNull() ?: return null)
        return link.takeIf { age in 0..(if (it.isEmpty()) NONE_DAYS else LINK_DAYS) }
    }

    /** "" when Wikidata lately had none, null when it's yet to be asked. */
    fun known(id: String): String? = read(store?.getString(id, null))

    /** The link to a title in an app, if there is one. */
    fun to(pkg: String, key: String): String? = known(pkg + key)?.ifEmpty { null }

    fun keep(found: Map<String, String>) {
        val s = store ?: return
        s.edit().apply {
            for ((id, value) in s.all) if (read(value as? String) == null) remove(id)
            for ((id, link) in found) putString(id, "${today()}|$link")
        }.apply()
    }

    /** Some links name the country, so they go when it changes. */
    fun forget() { store?.edit()?.clear()?.apply() }
}
