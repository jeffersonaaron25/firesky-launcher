package com.firesky.launcher

import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress

/** The phone beside the weather: every way to and from it with the remote, and what it says. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class PhoneIconTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private val s = HomeState()
    private val act = object : Actions {
        override fun open(c: Card) {}
        override fun amazonHome() {}
        override fun changed(key: String) {}
    }
    private val weather = Weather.parse(javaClass.classLoader!!.getResourceAsStream("open-meteo.json")!!.bufferedReader().readText())

    @Before fun setUp() {
        Phones.hub = PhoneHub(ctx, { InetAddress.getByName("127.0.0.1") }, 0) { _, _ -> JSONObject() }
        s.load(ctx)
        s.apps = listOf("Netflix", "Prime Video", "Hulu").mapIndexed { i, it -> AppEntry("app$i", it, Intent(), null, null, Color(0xFF204060)) }
        s.apps.forEach { s.addToDock(it.pkg) }
        s.resume = Resume.Info("app0", 60_000, 600_000, System.currentTimeMillis())
        s.wx = weather
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        settle()
    }

    @After fun close() { Phones.stop() }

    private fun settle(ms: Long = 700) = rule.mainClock.advanceTimeBy(ms)
    private fun press(k: Key) {
        rule.onRoot().performKeyInput { pressKey(k) }
        settle(120)
    }
    private fun says(text: String) = rule.onAllNodesWithText(text).assertCountEquals(1)

    @Test fun upIsStillTheWeatherAndThePhoneIsBesideIt() {
        val card = s.focusAt
        press(Key.DirectionUp)
        assertEquals(HomeState.WX, s.focusAt)
        press(Key.DirectionRight)
        press(Key.DirectionUp)
        assertEquals(HomeState.WX, s.focusAt)
        press(Key.DirectionLeft)
        assertEquals(HomeState.PHONE, s.focusAt)
        says("Connect your phone")
        press(Key.DirectionLeft)
        press(Key.DirectionUp)
        assertEquals(HomeState.PHONE, s.focusAt)
        press(Key.DirectionRight)
        assertEquals(HomeState.WX, s.focusAt)
        press(Key.DirectionLeft)
        press(Key.DirectionDown)
        assertEquals(card, s.focusAt)
    }

    @Test fun withoutWeatherUpIsThePhoneAndWithNeitherNothingBreaks() {
        s.wx = null
        settle()
        val card = s.focusAt
        press(Key.DirectionUp)
        assertEquals(HomeState.PHONE, s.focusAt)
        press(Key.DirectionRight)
        assertEquals(HomeState.PHONE, s.focusAt)
        // The weather arriving doesn't take the selection away.
        rule.runOnIdle { s.wx = weather }
        settle()
        assertEquals(HomeState.PHONE, s.focusAt)
        press(Key.DirectionDown)
        assertEquals(card, s.focusAt)
        rule.runOnIdle { s.wx = null; Phones.hub = null }
        settle()
        press(Key.DirectionUp)
        assertEquals(card, s.focusAt)
    }

    @Test fun okOpensThePanelAndBackComesHomeToTheIcon() {
        press(Key.DirectionUp)
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertTrue(s.managingPhones)
        assertFalse(s.settings)
        says("Connect a phone")
        // The panel has the remote: nothing moves behind it, and nothing else thinks Home is in view.
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        assertEquals(HomeState.PHONE, s.focusAt)
        assertFalse(s.onHome)
        press(Key.Back)
        assertFalse(s.managingPhones)
        assertFalse(s.settings)
        settle()
        assertEquals(HomeState.PHONE, s.focusAt)
        says("Connect your phone")
        // From FireSky's settings, Back still goes back to them.
        rule.runOnIdle { s.settings = true; s.openPhones() }
        settle()
        press(Key.Back)
        assertTrue(s.settings)
        rule.runOnIdle { s.openPhones(); s.home() }
        settle()
        assertFalse(s.managingPhones || s.settings)
        assertEquals(s.first(), s.focusAt)
    }

    @Test fun idleHidesItAndWakesBackOnIt() {
        press(Key.DirectionUp)
        press(Key.DirectionLeft)
        rule.runOnIdle { s.goIdle() }
        settle(1500)
        press(Key.DirectionCenter)
        assertFalse(s.idle || s.managingPhones)
        assertEquals(HomeState.PHONE, s.focusAt)
        press(Key.DirectionCenter)
        assertTrue(s.managingPhones)
    }

    @Test fun theWordsFollowThePhones() {
        val vault = PhoneVault(ctx)
        fun pair(name: String): Pair<String, String> {
            val (id, key) = vault.invite().split('.')
            vault.receive(PhoneWire.seal(id, key, 1, "request", JSONObject().put("op", "pair").put("name", name)).toString())
            return id to key
        }
        assertEquals("Connect your phone", s.phoneCard()!!.title)
        val first = pair("iPhone")
        Phones.hub = PhoneHub(ctx, { null }, 0) { _, _ -> JSONObject() }
        assertEquals("1 phone paired", s.phoneCard()!!.title)
        assertEquals(false, s.phoneCard()!!.on)
        pair("Android")
        Phones.hub = PhoneHub(ctx, { null }, 0) { _, _ -> JSONObject() }
        assertEquals("2 phones paired", s.phoneCard()!!.title)
        Phones.hub!!.remove(first.first)
        assertEquals("1 phone paired", s.phoneCard()!!.title)
    }
}
