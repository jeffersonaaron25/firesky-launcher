package com.firesky.launcher

import android.content.Intent
import android.media.MediaMetadata
import android.media.session.PlaybackState
import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlaybackHistoryTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val apple = "com.apple.atve.amazon.appletv"
    private val prime = "com.amazon.firebat"
    private val now = System.currentTimeMillis()
    private val hour = 3_600_000L
    private val s = HomeState().apply {
        apps = listOf(apple, prime, YOUTUBE).map { AppEntry(it, it, Intent(), null, null, Color.Gray) }
    }

    private fun meta(title: String) = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "S2 E5 · The bridge")
        .putLong(MediaMetadata.METADATA_KEY_DURATION, hour).build()

    @Test fun applePauseCanSurviveAnAppSwitchButCannotPromiseADeepLink() {
        val pause = PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, hour / 2, 0f).build()
        Resume.save(ctx, apple, pause, null, meta("Cloudrail"))
        Resume.save(ctx, prime, pause, null, meta("Moonstar"))
        s.watching = Watching.latest(ctx, now + 24 * hour)
        val cards = s.tonight().atHome()
        assertEquals(2, cards.size)
        val c = cards.single { it.pkg == apple }
        assertEquals("Cloudrail", c.title)
        assertEquals(.5f, c.progress!!, .01f)
        assertTrue(c.meta.contains("S2 E5"))
        assertEquals("Open Apple TV", s.playback(c).label("Apple TV"))
        assertTrue(Watching.latest(ctx, now + 169 * hour).isEmpty())
    }

    @Test fun aFullEpisodeLabelAlsoIdentifiesTheNewEpisode() {
        PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Cloudrail"), now)
        val next = MediaMetadata.Builder(meta("Cloudrail"))
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "Season 2, Episode 6").build()
        PlaybackHistory.save(ctx, apple, hour/3, hour, next, now + 1)
        val item = Watching.latest(ctx, now + 2).single()
        assertEquals(2, item.season)
        assertEquals(6, item.episode)
    }

    @Test fun shortEpisodesCanQualifyButClipsCannotFillTheHistory() {
        val clip = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Preview").build()
        PlaybackHistory.save(ctx, apple, 6 * 60_000L, 12 * 60_000L, clip, now)
        assertTrue(Watching.latest(ctx, now + 1).isEmpty())
        for (i in 1..14) PlaybackHistory.save(ctx, apple, 6 * 60_000L, 12 * 60_000L, meta("Series $i"), now + i)
        val titles = Watching.latest(ctx, now + 24 * hour)
        assertEquals((14 downTo 3).map { "Series $it" }, titles.map { it.title })
        assertTrue(PlaybackHistory.unnamed(ctx, now + 20).isEmpty())
    }

    @Test fun aPlayerThatDisappearsWithoutPausingKeepsItsLastKnownPosition() {
        val playing = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, hour/2, 1f).build()
        Resume.save(ctx, apple, null, playing, meta("Northstairs"))
        val first = Watching.latest(ctx, now + hour).single()
        assertEquals("Northstairs", first.title)
        assertTrue(first.progressMs in hour/2..hour/2 + 60_000)
        val stale = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, hour/2, 1f,
            android.os.SystemClock.elapsedRealtime() + hour).build()
        Resume.save(ctx, prime, null, stale, meta("Unreliable"))
        assertEquals(1, Watching.latest(ctx, now + hour).size)
    }

    @Test fun repeatedMetadataCannotRefreshAStalePositionOrBringBackItsCard() {
        PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Cloudrail"), now)
        PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Cloudrail"), now + 48 * hour)
        assertEquals(now, Watching.latest(ctx, now + 48 * hour).single().watchedAt)
        assertTrue(Watching.latest(ctx, now + 169 * hour).isEmpty())
    }

    @Test fun providerBeatsDuplicateAndFinishedSessionsClearOnlyThatTitle() {
        PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Cloudrail"), now)
        PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Bluebird"), now + 1)
        assertEquals(2, Watching.latest(ctx, now + 2).size)
        PlaybackHistory.save(ctx, apple, hour - 100, hour, meta("Bluebird"), now + 3)
        assertEquals("Cloudrail", Watching.latest(ctx, now + 4).single().title)
        val provider = Watching.Item(apple, "app", "Cloudrail", 2, 5, null, "link", Long.MAX_VALUE, null,
            hour/4, hour, now - 10)
        Watching.save(ctx, apple, listOf(provider))
        val merged = Watching.latest(ctx, now + 5).single()
        assertEquals("link", merged.link)
        assertEquals(hour / 2, merged.progressMs)
    }

    @Test fun legacyAndUnnamedPositionsRemainSeparateAndExpireSooner() {
        ctx.getSharedPreferences("resume", 0).edit().putString("pkg", apple).putLong("pos", hour/2)
            .putLong("dur", hour).putLong("at", now).commit()
        PlaybackHistory.save(ctx, prime, hour/3, hour, null, now + 1)
        s.resumes = PlaybackHistory.unnamed(ctx, now + 2)
        assertEquals(listOf(prime, apple), s.tonight().map { it.pkg })
        assertTrue(s.tonight().none { it.hasTitle })
        assertNull(s.nextAction().card)
        assertTrue(PlaybackHistory.unnamed(ctx, now + 13 * hour).isEmpty())
    }

    @Test fun habitAndFilmShareHomeWithOtherTitlesStillReachableAndUndoWorks() {
        for (n in 0..2) PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Tide $n"), now + n)
        s.watching = Watching.latest(ctx, now + 4)
        s.usual = Usage.Usual(YOUTUBE, "Most evenings")
        assertEquals(listOf("Tide 2", YOUTUBE), s.tonight().atHome().map { it.title })
        assertEquals(4, s.tonight().size)
        val c = s.tonight().first()
        s.skipTonight(c)
        assertEquals("Tide 1", s.tonight().first().title)
        assertTrue(s.hiddenCards.isEmpty())
        s.undoTonight()
        assertEquals(c.key, s.tonight().first().key)
    }

    @Test fun repeatedPassesCountOncePerDayAndNewProgressBringsATitleBack() {
        Passed.init(ctx)
        Passed.trial(0)
        try {
            PlaybackHistory.save(ctx, apple, hour/2, hour, meta("Cloudrail"), now)
            s.watching = Watching.latest(ctx, now + 1)
            s.usual = Usage.Usual(YOUTUBE, "Most evenings")
            val id = s.tonight().first().progressId!!
            for (n in 0L..2L) {
                Passed.trial(n)
                repeat(2) { Passed.seen(listOf(id)) }
                val end = System.currentTimeMillis() + 1500
                while (Passed.ignored(id, Passed.today()+1) < n+1 && System.currentTimeMillis() < end) Thread.sleep(5)
                if (n < 2) assertEquals(apple, s.firstApp()) else assertEquals(YOUTUBE, s.firstApp())
            }
            Passed.trial(3)
            assertEquals(YOUTUBE, s.tonight().single().pkg)
            PlaybackHistory.save(ctx, apple, hour/2 + 120_000, hour, meta("Cloudrail"), now + 3)
            s.watching = Watching.latest(ctx, now + 4)
            assertEquals(apple, s.firstApp())
        } finally { Passed.trial(null) }
    }

    @Test fun aPositionIsNeverGivenToTheNextTitleOpened() {
        fun named(title: String?, sub: String? = null) = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub).build()
        assertTrue(PlaybackHistory.another(named("Cloudrail"), named("Bluebird")))
        assertTrue(PlaybackHistory.another(named("Cloudrail", "S1 E2"), named("Cloudrail", "Season 1, Episode 3")))
        // A title or an episode number that only arrives after the pause belongs to what was paused.
        assertFalse(PlaybackHistory.another(null, named("Cloudrail")))
        assertFalse(PlaybackHistory.another(named(null), named("Cloudrail")))
        assertFalse(PlaybackHistory.another(named("Cloudrail"), named("Cloudrail", "S1 E2")))
        assertFalse(PlaybackHistory.another(named("Cloudrail", "S1 E2"), named("Cloudrail", "Season 1 · Episode 2")))
        assertFalse(PlaybackHistory.another(named("Cloudrail"), named(null)))
    }

    @Test fun twoEpisodesOfAShowShareOneCardButFilmsDoNot() {
        fun item(id: String, title: String, episode: Int?, at: Long) = Watching.Item(prime, id, title, episode?.let { 1 }, episode,
            null, "link-$id", Long.MAX_VALUE, null, hour / 4, hour, at)
        Watching.save(ctx, prime, listOf(item("a", "Cloudrail", 3, now - 9), item("b", "Cloudrail", 4, now - 5),
            item("c", "Bluebird", null, now - 7), item("d", "Bluebird", null, now - 8)))
        assertEquals(listOf("b", "c", "d"), Watching.latest(ctx, now).map { it.id })
    }

    private fun HomeState.firstApp() = tonight().first().pkg
}
