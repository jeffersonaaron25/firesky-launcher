package com.firesky.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Nothing TMDB said is kept for more than six months, and nothing you chose is lost for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpkeepTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L

    @Test fun everyStoreLetsGoAfterSixMonths() {
        fun both(at: String = "at") = JSONObject().put("old", JSONObject().put(at, now - 181 * day)).put("new", JSONObject().put(at, now - 179 * day)).toString()
        val stores = listOf("details.json", "facts.json", "matches.json", "facts-extra.json", "shows.json")
        Details.forget(ctx); Facts.forget(ctx)
        for (f in stores) File(ctx.filesDir, f).writeText(both())
        val whole = listOf("titles.json", "picks.json", "art/old.jpg").map { File(ctx.filesDir, it) }
        for (f in whole) { f.parentFile!!.mkdirs(); f.writeText("[]"); f.setLastModified(now - 181 * day) }
        val recent = File(ctx.filesDir, "art/new.jpg").apply { writeText("x"); setLastModified(now - 20 * day) }
        Upkeep.sweep(ctx, now)
        for (f in stores) assertEquals(f, listOf("new"), JSONObject(File(ctx.filesDir, f).readText()).keys().asSequence().toList())
        whole.forEach { assertFalse(it.path, it.exists()) }
        assertTrue(recent.exists())
    }

    @Test fun titlesYouKeptAreAskedAboutAgainAndOnlyLetGoOfTheirWords() {
        val s = HomeState().apply { load(ctx) }
        s.saveTitle(SavedTitle("title:m1", "Cloudrail", "app", "page", "/old.jpg", 90, 1))
        s.setHidden("title:t2", "Bluebird", true)
        val asked = mutableListOf<String>()
        fun run(at: Long, answer: Upkeep.Renewed?) = Upkeep.renew(ctx, s.mine(), at, { asked += it; answer }, s::renewed)
        // The first look only starts the clock.
        run(now, null)
        run(now + 149 * day, null)
        assertTrue(asked.isEmpty())
        // Out of reach: everything stays as it was until the six months are up.
        run(now + 160 * day, null)
        assertEquals(setOf("title:m1", "title:t2"), asked.toSet())
        assertEquals("Cloudrail", s.saved.getValue("title:m1").title)
        assertEquals("Bluebird", s.hiddenName("title:t2"))
        // An answer starts it again, with what TMDB says now.
        run(now + 170 * day, Upkeep.Renewed("Cloudrail (Restored)", "/new.jpg", 94))
        s.saved.getValue("title:m1").let { assertEquals(listOf("Cloudrail (Restored)", "/new.jpg", 94, "page"), listOf(it.title, it.backdrop, it.minutes, it.link)) }
        asked.clear()
        run(now + 300 * day, null)
        assertTrue(asked.isEmpty())
        // Six months without an answer: the words go, and the choices stay.
        run(now + 351 * day, null)
        val kept = HomeState().apply { load(ctx) }
        kept.saved.getValue("title:m1").let { assertEquals("A saved film", it.title); assertNull(it.backdrop); assertEquals("page", it.link) }
        assertTrue("title:t2" in kept.hiddenCards)
        assertNull(kept.hiddenName("title:t2"))
        run(now + 352 * day, Upkeep.Renewed("Cloudrail", "/new.jpg", 94))
        assertEquals("Cloudrail", s.saved.getValue("title:m1").title)
    }

    @Test fun aLongListIsSpreadOverDaysOldestFirst() {
        val many = (1..50).mapTo(LinkedHashSet()) { "title:m$it" }
        Upkeep.renew(ctx, many, now, { null }) { _, _ -> }
        val asked = mutableListOf<String>()
        Upkeep.renew(ctx, many, now + 151 * day, { asked += it; Upkeep.Renewed(it, null, 0) }) { _, r -> assertNotNull(r) }
        assertEquals(Upkeep.A_DAY, asked.size)
        Upkeep.renew(ctx, many, now + 152 * day, { asked += it; Upkeep.Renewed(it, null, 0) }) { _, _ -> }
        assertEquals(40, asked.toSet().size)
    }
}
