package com.firesky.launcher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DockTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val s = HomeState()
    private val act = object : Actions {
        override fun open(c: Card) {}
        override fun amazonHome() {}
    }
    private val playStation = Hdmi.Inputs(true, listOf(Hdmi.Dev("PlayStation 5", 2, true)))

    @Before fun setUp() { Prefs.init(ctx); s.load(ctx) }

    @After fun tearDown() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        Prefs.forget()
    }

    private fun ps5Row(): SettingRow {
        s.openSettings(SettingsPage.HIDDEN, act)
        return settingRows(s, act).first { it.key == Prefs.PS5 }.also { s.closeSettings() }
    }

    /** AirPlay and screen mirroring work without opening Fire TV's AirPlay app, which FireSky isn't allowed to open anyway. */
    @Test fun theAirPlayReceiverIsNeverATile() {
        assertFalse(Apps.shown("com.apple.airplay.amazon.airplay"))
        assertTrue(Apps.shown("com.netflix.ninja"))
    }

    /** A TV without a PlayStation never shows a tile for one. */
    @Test fun noPlayStationNoTile() {
        Prefs.set(Prefs.PS5, "0")
        assertTrue(s.dock().none { it.dockId == "ps5" })
        assertTrue(s.tonight().none { it.kind == Kind.PS5 })
    }

    /** Hiding the tile turns it off in the settings, where it can be brought back, and takes its card too. */
    @Test fun hidingThePlayStationTurnsItOff() {
        Prefs.set(Prefs.PS5, "0")
        s.hdmi = playStation
        val tile = s.dock().first { it.dockId == "ps5" }
        assertTrue(s.tonight().any { it.kind == Kind.PS5 })

        s.hide(tile, null)
        assertTrue(Prefs.ps5Off)
        assertTrue(s.dock().none { it.dockId == "ps5" })
        assertTrue(s.tonight().none { it.kind == Kind.PS5 })
        assertEquals("Off", ps5Row().value)
        assertTrue(s.toast!!.contains("settings"))

        Prefs.set(Prefs.PS5, "0")
        assertTrue(s.dock().any { it.dockId == "ps5" })
        assertEquals("When it's plugged in", ps5Row().value)
    }

    /** A fresh start shows placeholders until everything is in, then remembers how many tiles there were. */
    @Test fun placeholdersMatchWhatWasThereLastTime() {
        assertTrue(s.loading)
        assertEquals(7, s.expectDock)
        assertEquals(2, s.expectCards)
        s.apps = listOf("com.netflix.ninja", "com.hulu.plus", "com.amazon.firebat").map { AppEntry(it, it, android.content.Intent(), null, null, androidx.compose.ui.graphics.Color.Gray) }
        // Fewer cards than last time: the placeholders wait for the rest, until it's been long enough.
        s.loaded()
        if (s.tonight().size < s.expectCards) { assertTrue(s.loading); s.loaded(force = true) }
        assertFalse(s.loading)
        assertEquals(s.dock().count { it.kind == Kind.APP }, s.expectDock)
        assertEquals(0, s.expectCards)
        // A later start, in a new state, expects the same.
        val again = HomeState()
        assertEquals(s.expectDock, again.expectDock)
        assertEquals(0, again.expectCards)
    }

    /** Off holds even for a PlayStation kept in the dock at a set port. */
    @Test fun offBeatsAlways() {
        s.hdmi = playStation
        Prefs.set(Prefs.PS5, "2")
        assertTrue(s.dock().any { it.dockId == "ps5" })
        Prefs.set(Prefs.PS5, "off")
        assertTrue(s.dock().none { it.dockId == "ps5" })
        assertEquals(0, Prefs.ps5Port)
    }

    @Test fun sourcesKeepSavedPositionsAndRespectThePlayStationSwitch() {
        s.order = listOf("all", "ps5", "settings")
        s.hdmi = Hdmi.preview("2:PlayStation_5:on,3:Xbox,1:Nintendo_Switch,4:Soundbar")
        assertEquals(listOf("all", "ps5", "settings", "hdmi-1", "hdmi-3"), s.dock().map { it.dockId })
        val xbox = s.dock().last()
        assertEquals("Xbox", xbox.title)
        assertEquals(3, xbox.port)
        assertEquals("", xbox.meta)
        assertEquals("HDMI 3", xbox.label)
        assertTrue(s.tonight().none { it.title == "Xbox" })
        assertTrue(s.shift("hdmi-3", -1))
        val moved = s.dock().map { it.dockId }
        s.hdmi = Hdmi.preview("2:PlayStation_5:on,1:Nintendo_Switch")
        assertTrue(s.dock().none { it.dockId == "hdmi-3" })
        s.hdmi = Hdmi.preview("2:PlayStation_5:on,1:Nintendo_Switch,3:Xbox")
        assertEquals(moved, s.dock().map { it.dockId })
        Prefs.set(Prefs.PS5, "off")
        assertEquals(moved - "ps5", s.dock().map { it.dockId })
    }

    @Test fun aManualPlayStationNeedsATvAndNeverInventsStandbyOrDuplicatesAPort() {
        Prefs.set(Prefs.PS5, "2")
        s.hdmi = Hdmi.Inputs()
        assertTrue(s.dock().none { it.port != 0 })
        s.hdmi = Hdmi.Inputs(true)
        assertEquals("", s.dock().single { it.port == 2 }.meta)
        s.hdmi = Hdmi.preview("2:Xbox,2:Second,4:AV_Receiver")
        assertEquals(listOf("Xbox"), s.dock().filter { it.port != 0 }.map { it.title })
    }

    @Test fun aNewSourceOnTheSamePortKeepsItsPlaceButDropsOldKeyPresses() {
        s.hdmi = Hdmi.preview("3:Xbox")
        val shape = s.shape("d-hdmi-3")
        s.hdmi = Hdmi.preview("3:Switch")
        assertEquals("d-hdmi-3", s.dock().first().key)
        assertFalse(shape == s.shape("d-hdmi-3"))
    }

    @Test fun hidingAnInputNeverHidesAnAppAndResetRestoresIt() {
        s.hdmi = Hdmi.preview("1:Cable_Box,2:PlayStation_5:standby")
        val box = s.dock().single { it.port == 1 }
        assertEquals("Standby", s.dock().single { it.port == 2 }.meta)
        assertFalse(s.tonight().any { it.port > 0 })
        s.hide(box, null)
        assertTrue(s.dock().none { it.port == 1 })
        assertFalse(s.toast!!.contains("All apps"))
        s.resetDock()
        assertTrue(s.dock().any { it.port == 1 })
    }
}
