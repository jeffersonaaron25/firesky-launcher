package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.DexFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What only a real Android can say. The other tests run on a computer, whose Java is more forgiving:
 * a pattern it accepted once stopped FireSky from opening on every TV.
 */
@RunWith(AndroidJUnit4::class)
class OnAndroidTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val ctx = test.targetContext

    /** Everything a class sets up as it loads is set up here, whether or not a screen needs it today. */
    @Suppress("DEPRECATION")
    @Test fun everyClassLoads() {
        val failed = mutableListOf<String>()
        var loaded = 0
        val names = ctx.packageManager.getApplicationInfo(ctx.packageName, 0).let { listOf(it.sourceDir) + it.splitSourceDirs.orEmpty() }
            .flatMap { DexFile(it).entries().asSequence().toList() }.filter { it.startsWith("com.firesky.launcher.") }
        for (name in names) try {
            Class.forName(name, true, ctx.classLoader)
            loaded++
        } catch (e: Throwable) {
            failed += "$name: ${generateSequence<Throwable>(e) { it.cause }.last()}"
        }
        assertEquals("", failed.joinToString("\n"))
        assertTrue("Only $loaded classes", loaded > 200)
    }

    @Test fun titlesInEveryScriptKeepTheirLetters() {
        assertEquals("amelie", Facts.norm("Amélie"))
        assertEquals("எந்திரன்", Facts.norm("எந்திரன்"))
        assertEquals("മഴ 2", Facts.norm("മഴ: 2"))
    }

    private fun meta(title: String, subtitle: String? = null) = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
        .putLong(MediaMetadata.METADATA_KEY_DURATION, 90 * 60_000L).build()

    private fun words(s: String) = test.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(s).orEmpty().isNotEmpty()

    private fun waitFor(what: String, seconds: Int = 40, there: () -> Boolean) {
        repeat(seconds * 4) { if (there()) return; Thread.sleep(250) }
        picture("missing")
        assertTrue("Never saw $what", false)
    }

    private fun picture(name: String) {
        val dir = ctx.getExternalFilesDir(null) ?: return
        test.uiAutomation.takeScreenshot()?.let { b -> File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }

    private fun press(vararg keys: Int) = keys.forEach { test.sendKeyDownUpSync(it); Thread.sleep(400) }

    /** FireSky opens with things to continue, and its settings can be walked through with the remote. */
    @Test fun homeOpensWithUnfinishedTitlesAndTheSettingsOpen() {
        val now = System.currentTimeMillis()
        // Its own app stands in for a video app here: it's the one that's sure to be installed.
        val items = listOf("Night Harbour" to "S1 E4", "எந்திரன்" to null)
        items.forEachIndexed { i, (title, sub) ->
            PlaybackHistory.save(ctx, Prefs.DEFAULT_DOCK.first(), (20 + i) * 60_000L, 90 * 60_000L, meta(title, sub), now - i)
        }
        Watching.latest(ctx)
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("the dock") { words("Settings") || test.uiAutomation.rootInActiveWindow?.packageName == ctx.packageName }
        Thread.sleep(6_000)
        picture("home")
        // The settings, by way of the tile's options: hold OK, then OK.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        repeat(12) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("the settings", 15) { words("Check this TV") }
        repeat(7) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("what Fire TV allows", 15) { words("Fast Home and consoles") }
        picture("check")
        press(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BACK)
    }
}
