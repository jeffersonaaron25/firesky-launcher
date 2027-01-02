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
    /** A field in the app in front, by its package and id. */
    private val named: (String, String) -> AccessibilityNodeInfo? = { _, _ -> null },
    /** The app in front, if reading its fields has to wait for the TV to restart. */
    private val waiting: () -> String? = { null },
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
    private var last: Field? = null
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
        /** Apps with letters of their own beside a real search box. The remote moves over the letters and
         * never selects the box, so it's found by its id. */
        val boxes = mapOf("com.suntv.sunnxt" to "search_text")
        /** Short words count only on their own: "Start typing" isn't a PIN. */
        val sensitive = Regex("password|passcode|pincode|secret|payment|credit|debit|login|sign.?in|email|address|account|phone|" +
            "(?<![a-z])(card|cvc|cvv|pin|code|otp)(?![a-z])", RegexOption.IGNORE_CASE)
    }

    // Never read the value of a field. No node is retained between taps.
    private fun inspect(visible: Map<String, AppEntry>, use: (String, Field, AccessibilityNodeInfo) -> Boolean): Boolean =
        inspect(focus, visible, false, use) ||
            boxes.any { (pkg, id) -> pkg in visible && inspect({ named(pkg, id) }, visible, true, use) }

    @Suppress("DEPRECATION")
    private fun inspect(
        find: () -> AccessibilityNodeInfo?, visible: Map<String, AppEntry>, box: Boolean,
        use: (String, Field, AccessibilityNodeInfo) -> Boolean,
    ): Boolean = runCatching {
        val node = find() ?: return false
        try {
            val pkg = node.packageName?.toString() ?: return false
            if (pkg !in visible || (pkg != YOUTUBE && pkg !in Taste.VIDEO && pkg !in boxes)) return false
            // Fire TV's own keyboard covers the screen, so the field it's filling counts as out of sight.
            if (if (box) !node.isVisibleToUser else !node.isFocused) return false
            if (!node.isEditable || !node.isEnabled || node.isPassword) return false
            val input = node.inputType
            if (input and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
            val variation = input and InputType.TYPE_MASK_VARIATION
            if (variation != InputType.TYPE_TEXT_VARIATION_NORMAL && variation != InputType.TYPE_TEXT_VARIATION_FILTER) return false
            if (node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) return false
            val id = node.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
            val hint = node.hintText?.toString()?.trim().orEmpty()
            if (sensitive.containsMatchIn(id) || sensitive.containsMatchIn(hint)) return false
            if (id !in searchIds && !hint.equals("Search", true) && !hint.equals("Search " + visible.getValue(pkg).label, true)) return false
            // Moving over an app's letters doesn't change which box they fill.
            use(pkg, Field(node.windowId, node.hashCode(), id, if (box) 0 else focusGeneration()), node)
        } finally { node.recycle() }
    }.getOrDefault(false)

    suspend fun list(visible: Map<String, AppEntry>, allowed: () -> Boolean): JSONObject {
        val direct = withContext(Dispatchers.IO) {
            // Kodi says it takes a search from another app, and then closes on getting one (21.3).
            visible.keys.filter { it == YOUTUBE || (it in Taste.VIDEO && it != Kodi.PKG && runCatching { canSearch(it) }.getOrDefault(false)) }
        }
        val items = JSONArray()
        if (!allowed()) return JSONObject().put("error", "Phone removed")
        val generation = focusGeneration()
        val revision = PhoneWire.random(12)
        val images = mutableListOf<Pair<JSONObject, AppEntry>>()
        fun add(pkg: String, field: Field?) {
            val ref = PhoneWire.random(12)
            targets.put(ref, Target(pkg, field, clock() + 90_000))
            val app = visible.getValue(pkg)
            val item = JSONObject().put("ref", ref).put("title", app.label).put("field", field != null)
            if (field != null) {
                if (field != last) prompt = PhoneWire.random(12)
                last = field
                item.put("prompt", prompt)
            }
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
            .put("restart", waiting()?.takeIf { it in boxes }?.let { visible[it]?.label })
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
