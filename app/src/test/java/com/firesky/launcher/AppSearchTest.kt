package com.firesky.launcher

import android.content.Intent
import android.text.InputType
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@Suppress("DEPRECATION")
class AppSearchTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val netflix = "com.netflix.ninja"
    private val apps = listOf(netflix, YOUTUBE, "mail").associateWith {
        AppEntry(it, if (it == netflix) "Netflix" else it, Intent(), null, null, Color.Gray)
    }
    private var generation = 0L
    private var view = View(ctx)
    private var pkg = netflix
    private var input = InputType.TYPE_CLASS_TEXT
    private var id = "search_src_text"
    private var secret = false
    private var focused = true
    private var now = 0L
    private val sent = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val api = AppSearch(ctx, focus = {
        AccessibilityNodeInfo.obtain(view).apply {
            packageName = pkg
            viewIdResourceName = "$pkg:id/$id"
            text = "Private TV contents"
            inputType = input
            isVisibleToUser = true
            isEditable = true
            isFocused = focused
            isEnabled = true
            isPassword = secret
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT)
            shadowOf(this).setOnPerformActionListener { action, args ->
                assertEquals(AccessibilityNodeInfo.ACTION_SET_TEXT, action)
                sent += args.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString()
                true
            }
        }
    }, focusGeneration = { generation }, canSearch = { true }, open = { app, text -> opened.add("$app/$text") }, clock = { now })
    private fun list() = runBlocking { api.list(apps) { true }.getJSONArray("items") }
    private fun ref() = list().getJSONObject(0).getString("ref")
    private fun send(ref: String, value: String = "மழை", allowed: Boolean = true, visible: Map<String, AppEntry> = apps) =
        runBlocking { api.send(ref, value, visible) { allowed }.optBoolean("ok") }

    @Test fun theVisiblePageCanCheckForFocusChangesWithoutRepeatedInspections() {
        val first = runBlocking { api.list(apps) { true } }
        val revision = first.getString("revision")
        assertTrue(api.unchanged(revision))
        generation++
        assertFalse(api.unchanged(revision))
        val second = runBlocking { api.list(apps) { true } }
        assertNotEquals(first.getJSONArray("items").getJSONObject(0).getString("prompt"),
            second.getJSONArray("items").getJSONObject(0).getString("prompt"))
        now += 61_000
        assertFalse(api.unchanged(second.getString("revision")))
    }

    @Test fun onlyAnExplicitTapCanReplaceTheFocusedSearch() {
        val targets = list()
        assertFalse(targets.toString().contains("Private TV"))
        assertTrue(targets.getJSONObject(0).getBoolean("field"))
        assertTrue(sent.isEmpty())
        val key = targets.getJSONObject(0).getString("ref")
        assertTrue(send(key))
        assertFalse(send(key))
        assertEquals(listOf("மழை"), sent)
        assertTrue(opened.isEmpty())
    }

    @Test fun rejectDifferentFocusSensitiveFieldsAndRevocation() {
        val original = ref()
        view = View(ctx)
        generation++ // TYPE_VIEW_FOCUSED
        assertFalse(send(original))
        val beforeChange = ref()
        id = "search_input"
        assertFalse(send(beforeChange))
        assertFalse(send(ref(), allowed = false))
        assertFalse(send(ref(), visible = apps - netflix))
        val stale = ref()
        now += 91_000L
        assertFalse(send(stale))
        val moved = ref()
        focused = false
        assertFalse(send(moved))
        focused = true
        fun noField() = assertEquals(2, list().length())
        secret = true
        noField()
        secret = false
        for (type in listOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            input = type
            noField()
        }
        input = InputType.TYPE_CLASS_TEXT
        for (name in listOf("pin", "credit_card", "password", "email", "unlabelled")) {
            id = name
            noField()
        }
        id = "search"
        pkg = "mail"
        noField()
        assertTrue(sent.isEmpty() && opened.isEmpty())
    }

    @Test fun directTargetsAreIssuedByTheTvAndCannotBeChosenByPackage() {
        focused = false
        assertFalse(send(netflix))
        assertFalse(send(ref(), "x\nmore"))
        assertFalse(send(ref(), "x".repeat(161)))
        val targets = list()
        assertEquals(2, targets.length())
        repeat(2) { assertTrue(send(targets.getJSONObject(it).getString("ref"))) }
        assertEquals(listOf("$netflix/மழை", "$YOUTUBE/மழை"), opened)
        assertTrue(sent.isEmpty())
    }
}
