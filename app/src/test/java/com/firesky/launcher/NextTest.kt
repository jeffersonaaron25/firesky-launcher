package com.firesky.launcher

import android.content.Intent
import android.view.KeyEvent
import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NextTest {
    private val now = Calendar.getInstance().apply { clear(); set(2026, 11, 23, 20, 0) }.timeInMillis
    private fun used(pkg: String, day: Int, mins: Int, offset: Int = 0): Session {
        val start = now - day * 86_400_000L + offset * 60_000L
        return Session(pkg, start, start + mins * 60_000L)
    }
    private fun usual(vararg sessions: Session) =
        Usage.usual(Usage.History(sessions.toList(), 0), setOf("a", "b"), now)

    @Test fun threeDifferentDaysAndDoubleTheMinutesAreBothRequired() {
        val days = arrayOf(used("a", 1, 20), used("a", 2, 20), used("a", 3, 20))
        assertTrue(usual(*days, used("b", 4, 30))!!.strong)
        assertFalse(usual(*days, used("b", 4, 31))?.strong == true)
        assertFalse(usual(used("a", 1, 60), used("a", 1, 20, 65), used("a", 2, 60))?.strong == true)
        assertFalse(usual(used("a", 1, 60), used("a", 2, 60), used("a", 3, 60, 91))?.strong == true)
        assertNull(Usage.usual(null, setOf("a"), now))
        assertNull(usual())
    }

    private val s = HomeState().apply {
        apps = listOf("a", "b").map { AppEntry(it, it.uppercase(), Intent(), null, null, Color.Gray) }
    }
    private fun title(pkg: String, at: Long) = Watching.Item(pkg, pkg, "Film $pkg", null, null,
        null, "link-$pkg", Long.MAX_VALUE, "page", 60000, 180000, at)

    @Test fun theBriefAndHomeAgreeOnTheAppOrItsNamedTitle() {
        s.usual = Usage.Usual("a", "Most evenings", true)
        s.watching = listOf(title("b", 200))
        assertEquals("t-usual", s.first())
        assertEquals("Open A", s.nextAction().label)
        s.watching += title("a", 100)
        assertEquals("t-w-a", s.first())
        assertEquals("Resume Film a", s.nextAction().label)
        assertEquals(2, s.tonight().size)
        s.hiddenApps = setOf("a")
        assertEquals("t-w-b", s.first())
        assertEquals("Resume Film b", s.nextAction().label)
        s.hiddenApps = emptySet()
        s.apps = s.apps.drop(1)
        assertEquals("t-w-b", s.first())
        s.watching = emptyList()
        assertEquals("Go to home", s.nextAction().label)
    }

    @Test fun aHabitComesAfterWhatsHappeningNowAndBeforeAnUpdate() {
        s.usual = Usage.Usual("a", "Most evenings", true)
        s.homeReady = false
        assertEquals(listOf("t-setup", "t-usual"), s.tonight().map { it.key })
        assertEquals("Go to home", s.nextAction().label)
        s.homeReady = true
        s.hdmi = Hdmi.Inputs(true, listOf(Hdmi.Dev("PlayStation 5", 2, true)))
        assertEquals(listOf("t-ps5", "t-usual"), s.tonight().map { it.key })
        assertEquals("Switch to PlayStation 5", s.nextAction().label)
        // A console in standby, or one that doesn't say, never takes the lead.
        for (on in listOf(false, null)) {
            s.hdmi = Hdmi.Inputs(true, listOf(Hdmi.Dev("PlayStation 5", 2, on)))
            assertEquals("Open A", s.nextAction().label)
        }
    }

    @Test fun aWeakHabitStaysAFallbackAndAnUnnamedResumeIsNeverAutoChosen() {
        s.usual = Usage.Usual("a", "Most evenings")
        assertEquals("t-usual", s.first())
        assertNull(s.nextAction().card)
        s.resume = Resume.Info("a", 1000, 30000, 123)
        assertNull(s.nextAction().card)
        s.watching = listOf(title("b", 10))
        assertEquals("t-w-b", s.first())
        assertEquals("Resume Film b", s.nextAction().label)
        s.usual = null
        assertEquals("t-w-b", s.nextAction().card?.key)
        s.hiddenCards = setOf("watch:b:b")
        assertNull(s.nextAction().card)
    }

    @Test fun thePreviewCanCombineAHabitATitleAndANewEpisode() {
        s.previewBrief(Intent().putExtra("habit", "a").putExtra("title", "b").putExtra("episode", true))
        assertEquals("Open A", s.nextAction().label)
        assertEquals(listOf("Usually now", "Continue", "New episode"), s.tonight().map { it.label })
        s.previewBrief(Intent().putExtra("habit", "a").putExtra("weak", true).putExtra("title", "b"))
        assertEquals("Open B", s.nextAction().label)
        assertEquals(listOf("Continue", "Usually now"), s.tonight().map { it.label })
        s.previewBrief(Intent())
        assertEquals("Go to home", s.nextAction().label)
    }

    @Test fun onlyAFreshMatchingTapOfTheVisibleButtonCanOpenIt() {
        s.watching = listOf(title("a", 100))
        val gate = BriefPress()
        val action = s.nextAction()
        fun key(down: Long, at: Long, up: Boolean = false, repeats: Int = 0, code: Int = KeyEvent.KEYCODE_DPAD_CENTER) =
            gate.key(KeyEvent(down, at, if (up) 1 else 0, code, repeats), s.nextAction())
        assertNull(key(10, 10))
        gate.shown(action, 100)
        assertNull(key(10, 150, true))
        assertNull(key(60, 60))
        assertNull(key(60, 180, true))
        key(200, 200)
        key(200, 350, repeats = 1)
        assertNull(key(200, 400, true))
        key(500, 500)
        assertNull(key(500, 1300, true))
        key(1400, 1400)
        assertNull(key(1400, 1410, true, code = KeyEvent.KEYCODE_BACK))
        key(1500, 1500)
        s.watching = listOf(title("b", 200))
        assertNull(key(1500, 1600, true))
        gate.shown(s.nextAction(), 1700)
        key(1800, 1800)
        assertEquals("t-w-b", key(1800, 1900, true)?.key)
        assertNull(key(1800, 1900, true))
    }
}
