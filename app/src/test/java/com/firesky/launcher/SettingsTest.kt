package com.firesky.launcher

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** FireSky's settings, page by page, with the remote. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class SettingsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private val s = HomeState()
    private var repaired = 0
    private var looked = 0
    private val asked = mutableListOf<String>()
    private val act = object : Actions {
        override fun open(c: Card) = error("Nothing should open")
        override fun amazonHome() {}
        override fun repairHome() { repaired++ }
        override fun checkTv() { looked++ }
        override fun system(action: String) { asked += action }
    }

    @Before fun setUp() {
        Prefs.init(ctx)
        // From Auto, whatever this build's own defaults are.
        for (k in listOf(Prefs.TEMPERATURE, Prefs.PLACE, Prefs.PS5)) Prefs.set(k, "")
        s.load(ctx)
        s.liveOk = false
        s.loading = false
        s.apps = listOf("a" to "Orchard", "b" to "Lantern", YOUTUBE to "YouTube").map { (p, n) -> AppEntry(p, n, Intent(), null, null, Color.Gray) }
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        settle()
    }

    @After fun tearDown() {
        ctx.getSharedPreferences("settings", 0).edit().clear().commit()
        Prefs.forget()
    }

    private fun settle() = rule.mainClock.advanceTimeBy(700)
    private fun press(key: Key) { rule.onRoot().performKeyInput { pressKey(key) }; rule.mainClock.advanceTimeBy(120) }
    private fun labels() = settingRows(s, act).map { it.label }
    private fun show(page: SettingsPage) { s.openSettings(page, act); settle() }
    private fun texts(t: String, n: Int) = rule.onAllNodesWithText(t, substring = true).assertCountEquals(n)

    /** Set FIRESKY_PICTURES to a folder to keep what a page looks like. */
    private fun picture(name: String) {
        val dir = System.getenv("FIRESKY_PICTURES") ?: return
        settle()
        File(dir, "$name.png").outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun nineLinesFitAndEachPageReturnsToTheLineThatOpenedIt() {
        show(SettingsPage.MAIN)
        assertEquals(listOf("Look", "Units", "Streaming", "While you watch", "Morning brief", "Phone", "Hidden items", "Check this TV", "About"), labels())
        labels().forEach { texts(it, 1) }
        picture("settings")
        press(Key.DirectionDown); press(Key.DirectionCenter)
        assertEquals(SettingsPage.UNITS, s.settingsPage)
        assertEquals(listOf("Temperature", "Wind", "Clock"), labels())
        press(Key.DirectionRight)
        assertEquals("celsius", Prefs.chosen(Prefs.TEMPERATURE))
        picture("settings-units")
        press(Key.Back)
        assertTrue(s.settings)
        assertEquals(1, s.settingsIndex)
        texts("°C", 1)
        press(Key.Back); settle()
        assertFalse(s.settings)
        s.openSettings(SettingsPage.MAIN, act)
        assertEquals(0, s.settingsIndex)
    }

    /** Everything that used to be a line of its own is still there. */
    @Test fun nothingWasLostOnTheWayToNineLines() {
        val all = SettingsPage.entries.flatMap { show(it); settingRows(s, act) }
        assertEquals(
            setOf(Prefs.PLACE, Prefs.MOTION, Prefs.APP_COLOURS, Prefs.TEMPERATURE, Prefs.WIND, Prefs.CLOCK, Prefs.REGION, Prefs.PS5, Prefs.WATCH, Prefs.BRIEF),
            all.mapNotNull { it.key }.toSet(),
        )
        assertTrue(all.map { it.label }.containsAll(listOf("Phone", "Suggestions and search", "Home button", "Hidden items", LEARN_FIRESKY, "Version")))
    }

    @Test fun oneHiddenThingComesBackWithoutTheRest() {
        s.hideApp("a"); s.hideApp("b")
        s.hdmi = Hdmi.Inputs(true, listOf(Hdmi.Dev("Xbox", 3)))
        s.hide(s.dock().first { it.kind == Kind.HDMI }, null)
        s.setHidden("title:m1", "Cloudrail", true)
        s.setHidden("title:t9", "", true)
        s.setHidden("watch:a:1", "Night Harbour", true)
        s.setHidden("resume:a:123", "Orchard", true)
        show(SettingsPage.HIDDEN)
        assertEquals(listOf("PlayStation tile", "Xbox", "Lantern", "Orchard", "A film or show", "Cloudrail", "Night Harbour"), labels())
        picture("settings-hidden")
        press(Key.DirectionDown); press(Key.DirectionDown); press(Key.DirectionCenter)
        assertEquals(setOf("a"), s.hiddenApps)
        press(Key.DirectionUp); press(Key.DirectionCenter)
        assertTrue(s.dock().any { it.kind == Kind.HDMI })
        val cloudrail = labels().indexOf("Cloudrail")
        s.settingsIndex = cloudrail
        press(Key.DirectionCenter)
        assertFalse("title:m1" in s.hiddenCards)
        assertNull(s.hiddenName("title:m1"))
        assertTrue("watch:a:1" in s.hiddenCards)
        // Kept across a restart, like anything else you've chosen.
        val again = HomeState().apply { load(ctx); apps = s.apps }
        assertEquals(listOf("Orchard", "A film or show", "Night Harbour"), again.hiddenItems().map { it.name })
    }

    @Test fun checkSaysWhatWorksAndPutsRightWhatItCan() {
        show(SettingsPage.MAIN)
        assertEquals(1, looked)
        texts("Everything works", 1)
        s.tv = TvCheck(name = "AFTX · Fire OS 7.7")
        show(SettingsPage.CHECK)
        assertEquals(2, looked)
        assertTrue(settingRows(s, act).none { it.mark == Mark.LOOK })
        // Nothing to put right, so OK does nothing.
        press(Key.DirectionCenter)
        assertEquals(0, repaired)
        picture("settings-check")
        s.tv = TvCheck(home = false, repair = true, online = false, typing = false)
        settle()
        assertEquals(2, s.tv.toFix)
        press(Key.DirectionCenter)
        assertEquals(1, repaired)
        assertFalse(s.guide)
        s.settingsIndex = labels().indexOf("Internet")
        press(Key.DirectionCenter)
        assertEquals(listOf(Settings.ACTION_WIFI_SETTINGS), asked)
        picture("settings-check-trouble")
        // Without leave to repair it, a computer has to.
        s.tv = TvCheck(home = false)
        s.settingsIndex = 0; settle()
        press(Key.DirectionCenter); settle()
        assertTrue(s.guide)
        assertEquals(1, repaired)
    }

    /** A newer Fire TV can give the permission and still keep the log quiet. That's a limit, not a fault. */
    @Test fun aQuietLogIsALimitAndNotSomethingToFix() {
        s.tv = TvCheck(log = false)
        assertEquals(0, s.tv.toFix)
        show(SettingsPage.MAIN)
        texts("Working, with a limit", 1)
        show(SettingsPage.CHECK)
        val row = settingRows(s, act).first { it.label == "Fast Home and consoles" }
        assertEquals(Mark.LIMITED, row.mark)
        assertNull(row.run)
        // Typing waits for a restart after an update, which is one thing to do.
        assertEquals(1, TvCheck(typing = false).toFix)
        assertEquals(1, TvCheck(home = false, typing = false, logAllowed = false).toFix)
    }

    @Test fun creditsCarryTmdbsOwnWordsAndLogo() {
        show(SettingsPage.ABOUT)
        press(Key.DirectionDown); press(Key.DirectionDown); press(Key.DirectionCenter); rule.waitForIdle(); settle()
        texts("is not endorsed, certified, or otherwise approved by TMDB", 1)
        rule.onAllNodesWithContentDescription("TMDB").assertCountEquals(1)
        texts("JustWatch", 2)
        picture("credits")
        press(Key.Back); settle()
        assertFalse(s.credits)
        assertTrue(s.settings)
        press(Key.Menu); settle()
        assertFalse(s.settings)
    }

    @Test fun repairOnlyEverTouchesFireSkysOwnEntry() {
        val mine = ComponentName("com.firesky.launcher", "com.firesky.launcher.HomeKey")
        val own = "com.firesky.launcher/.HomeKey"
        assertEquals("other/.S:$own", Repair.with("other/.S", mine, true))
        assertEquals("other/.S:more/x.Y:$own", Repair.with("other/.S:com.firesky.launcher/com.firesky.launcher.HomeKey:more/x.Y", mine, true))
        assertEquals("other/.S", Repair.with("$own:other/.S", mine, false))
        assertEquals(own, Repair.with("null", mine, true))
        assertEquals("", Repair.with(own, mine, false))
        fun list() = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "other/.S")
        assertFalse(Repair.home(ctx))
        assertEquals("other/.S", list())
        shadowOf(ctx).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        assertFalse(Repair.working(ctx))
        assertTrue(Repair.home(ctx))
        assertTrue(Repair.working(ctx))
        assertTrue(list().startsWith("other/.S:${ctx.packageName}/"))
    }

    /** An update that's cut off between leaving Fire TV's list and joining it again is finished next time. */
    @Test fun aRejoinThatWasCutOffIsFinished() {
        shadowOf(ctx).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "other/.S")
        Repair.finish(ctx)
        assertFalse(Repair.working(ctx))
        ctx.getSharedPreferences("repair", 0).edit().putBoolean("out", true).commit()
        Repair.finish(ctx)
        assertTrue(Repair.working(ctx))
        assertFalse(ctx.getSharedPreferences("repair", 0).getBoolean("out", false))
    }
}
