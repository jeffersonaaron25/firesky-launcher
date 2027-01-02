package com.firesky.launcher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.util.LruCache
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A paired phone may choose a search target offered by the TV. Never let it
 * supply an intent, package, view id or key event. Only the final tap sends text. */
internal class AppSearch(
    private val ctx: Context,
    private val focus: () -> AccessibilityNodeInfo? = { null },
    private val focusGeneration: () -> Long = { 0L },
    private val canSearch: (String) -> Boolean = { pkg ->
        val activity = ctx.packageManager.resolveActivity(intent(pkg), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        activity?.packageName == pkg && activity.exported && activity.enabled && activity.permission.isNullOrBlank()
    },
    private val open: (String, String) -> Boolean = { pkg, query ->
        if (pkg == YOUTUBE) TvLaunch.youtube(ctx, query)
        else runCatching {
            ctx.startActivity(intent(pkg).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class Field(val window: Int, val node: Int, val id: String, val generation: Long)
    private data class Target(val pkg: String, val field: Field?, val expires: Long)
    private val targets = LruCache<String, Target>(96)
    private data class Offer(val generation: Long, val until: Long)
    private val offers = LruCache<String, Offer>(16)
    private var fieldGeneration = -1L
    private var prompt = ""

    /** The usual visible-phone check avoids reading nodes, loading Home or resolving activities.
     * The phone gets an opaque reference, never a window or view identifier. */
    fun unchanged(ref: String): Boolean {
        val offer = offers.get(ref) ?: return false
        return offer.generation == focusGeneration() && clock() < offer.until
    }

    private companion object {
        fun intent(pkg: String) = Intent(Intent.ACTION_SEARCH).setPackage(pkg)
        val searchIds = setOf("search", "search_view", "search_field", "search_text", "search_edit_text",
            "search_src_text", "search_input", "search_box", "search_bar", "search_query", "lb_search_text_editor")
        val sensitive = Regex("password|passcode|secret|payment|credit|debit|card|cvc|cvv|pin|code|login|sign.?in|email|address|account|phone|otp", RegexOption.IGNORE_CASE)
    }

    // Never traverse a window or read the value of the field. No node is retained between taps.
    @Suppress("DEPRECATION")
    private fun inspect(visible: Map<String, AppEntry>, use: (String, Field, AccessibilityNodeInfo) -> Boolean): Boolean =
        runCatching {
            val node = focus() ?: return false
            try {
                val pkg = node.packageName?.toString() ?: return false
                if (pkg !in visible || (pkg != YOUTUBE && pkg !in Taste.VIDEO)) return false
                if (!node.isVisibleToUser || !node.isFocused || !node.isEditable || !node.isEnabled || node.isPassword) return false
                val input = node.inputType
                if (input and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
                val variation = input and InputType.TYPE_MASK_VARIATION
                if (variation != InputType.TYPE_TEXT_VARIATION_NORMAL && variation != InputType.TYPE_TEXT_VARIATION_FILTER) return false
                if (node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) return false
                val id = node.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
                val hint = node.hintText?.toString()?.trim().orEmpty()
                if (sensitive.containsMatchIn(id) || sensitive.containsMatchIn(hint)) return false
                if (id !in searchIds && !hint.equals("Search", true) && !hint.equals("Search " + visible.getValue(pkg).label, true)) return false
                use(pkg, Field(node.windowId, node.hashCode(), id, focusGeneration()), node)
            } finally { node.recycle() }
        }.getOrDefault(false)

    suspend fun list(visible: Map<String, AppEntry>, allowed: () -> Boolean): JSONObject {
        val direct = withContext(Dispatchers.IO) {
            visible.keys.filter { it == YOUTUBE || (it in Taste.VIDEO && runCatching { canSearch(it) }.getOrDefault(false)) }
        }
        val items = JSONArray()
        if (!allowed()) return JSONObject().put("error", "Phone removed")
        val generation = focusGeneration()
        if (generation != fieldGeneration) {
            fieldGeneration = generation
            prompt = PhoneWire.random(12)
        }
        val revision = PhoneWire.random(12)
        val images = mutableListOf<Pair<JSONObject, AppEntry>>()
        fun add(pkg: String, field: Field?) {
            val ref = PhoneWire.random(12)
            targets.put(ref, Target(pkg, field, clock() + 90_000))
            val app = visible.getValue(pkg)
            val item = JSONObject().put("ref", ref).put("title", app.label).put("field", field != null)
            if (field != null) item.put("prompt", prompt)
            images += item to app
            items.put(item)
        }
        inspect(visible) { pkg, field, _ -> add(pkg, field); true }
        for (pkg in direct) add(pkg, null)
        withContext(Dispatchers.IO) {
            for ((item, app) in images) app.icon?.let { item.put("icon", PhoneMedia.icon(it)) }
        }
        offers.put(revision, Offer(generation, clock() + 60_000))
        return JSONObject().put("items", items).put("revision", revision)
    }

    suspend fun send(ref: String, query: String, visible: Map<String, AppEntry>, allowed: () -> Boolean): JSONObject {
        val target = targets.remove(ref)
        if (target != null) offers.evictAll()
        if (target == null || target.expires <= clock() || target.pkg !in visible || !allowed() ||
            query.isBlank() || query.length > 160 || query.any { it.isISOControl() }) {
            return JSONObject().put("error", "Choose the search on your TV again.")
        }
        val pkg = target.pkg
        val ok = if (target.field == null) {
            val ready = pkg == YOUTUBE || withContext(Dispatchers.IO) { runCatching { canSearch(pkg) }.getOrDefault(false) }
            ready && allowed() && open(pkg, query)
        } else inspect(visible) { current, field, node ->
            current == pkg && field == target.field && allowed() &&
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
                })
        }
        return if (ok) JSONObject().put("ok", true)
        else JSONObject().put("error", if (target.field == null) "This app couldn’t open search."
            else "Select the search field on the TV and try again. Some apps use their own keyboard.")
    }
}
