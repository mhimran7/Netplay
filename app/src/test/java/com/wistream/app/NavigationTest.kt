package com.wistream.app

import com.wistream.app.ui.Destination
import com.wistream.app.ui.DoubleBackLogic
import com.wistream.app.ui.NavLogic
import com.wistream.app.ui.NavState
import com.wistream.app.ui.PipLogic
import com.wistream.app.ui.SettingsPage
import com.wistream.app.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.4.5 navigation/back state machine. */
class NavigationTest {

    private val home = Destination.TabScreen(Tab.HOME)

    @Test
    fun searchBackReturnsHomeNotExit() {
        var nav = NavLogic.navigate(NavState(), Destination.Search)
        assertEquals(Destination.Search, nav.current)
        assertFalse(nav.canExit)
        nav = NavLogic.back(nav)!!
        assertEquals(home, nav.current)
        assertTrue(nav.canExit)
    }

    @Test
    fun pipDismissPausesAndArmsResumeOnlyWhenPlaying() {
        // PiP window closed mid-playback: pause now, resume
        // only on return to the app.
        assertEquals(
            PipLogic.StopAction.PAUSE_AND_RESUME_ON_RETURN,
            PipLogic.onStop(pipActive = true, wasPlaying = true)
        )
        // Paused in PiP, then closed: stays paused on return.
        assertEquals(
            PipLogic.StopAction.PAUSE_ONLY,
            PipLogic.onStop(pipActive = true, wasPlaying = false)
        )
        // Normal backgrounding (no PiP): pause, no auto-resume.
        assertEquals(
            PipLogic.StopAction.PAUSE_ONLY,
            PipLogic.onStop(pipActive = false, wasPlaying = true)
        )
        assertEquals(
            PipLogic.StopAction.PAUSE_ONLY,
            PipLogic.onStop(pipActive = false, wasPlaying = false)
        )
    }

    @Test
    fun doubleBackExitWindow() {
        // First back (nothing armed) never exits.
        assertFalse(DoubleBackLogic.shouldExit(0L, 10_000L))
        // Second back within 2s exits, exactly at 2s too.
        assertTrue(DoubleBackLogic.shouldExit(10_000L, 11_500L))
        assertTrue(DoubleBackLogic.shouldExit(10_000L, 12_000L))
        // After the window it re-arms instead of exiting.
        assertFalse(DoubleBackLogic.shouldExit(10_000L, 12_001L))
    }

    @Test
    fun homeRootBackExits() {
        assertNull(NavLogic.back(NavState()))
    }

    @Test
    fun nonHomeTabBackGoesHome() {
        val nav = NavLogic.selectTab(NavState(), Tab.COLLECTION)
        assertFalse(nav.canExit)
        val back = NavLogic.back(nav)!!
        assertEquals(home, back.current)
        assertNull(NavLogic.back(back))
    }

    @Test
    fun detailFromSearchBackReturnsToSearch() {
        var nav = NavLogic.navigate(NavState(), Destination.Search)
        nav = NavLogic.navigate(nav, Destination.Detail(7))
        nav = NavLogic.back(nav)!!
        assertEquals(Destination.Search, nav.current)
        nav = NavLogic.back(nav)!!
        assertEquals(home, nav.current)
    }

    @Test
    fun settingsSubPageBackReturnsToHub() {
        var nav = NavLogic.selectTab(NavState(), Tab.SETTINGS)
        nav = NavLogic.navigate(
            nav, Destination.SettingsSubPage(SettingsPage.SERVERS)
        )
        nav = NavLogic.navigate(nav, Destination.ServerForm(null))
        nav = NavLogic.back(nav)!!
        assertEquals(
            Destination.SettingsSubPage(SettingsPage.SERVERS),
            nav.current
        )
        nav = NavLogic.back(nav)!!
        assertEquals(Destination.TabScreen(Tab.SETTINGS), nav.current)
        // Tab root back goes Home, never exits.
        nav = NavLogic.back(nav)!!
        assertEquals(home, nav.current)
    }

    @Test
    fun playerBackReturnsToPrevious() {
        var nav = NavLogic.navigate(NavState(), Destination.Series("k"))
        nav = NavLogic.navigate(
            nav, Destination.Player(1, null, null, 0)
        )
        nav = NavLogic.back(nav)!!
        assertEquals(Destination.Series("k"), nav.current)
    }

    @Test
    fun nextEpisodeReplaceDoesNotGrowStack() {
        var nav = NavLogic.navigate(NavState(), Destination.Series("k"))
        nav = NavLogic.navigate(
            nav, Destination.Player(1, null, null, 0)
        )
        val depth = nav.stack.size
        nav = NavLogic.replace(
            nav, Destination.Player(2, null, null, 0)
        )
        assertEquals(depth, nav.stack.size)
        nav = NavLogic.back(nav)!!
        assertEquals(Destination.Series("k"), nav.current)
    }

    @Test
    fun selfPushAndDoubleTapDoNotStack() {
        var nav = NavLogic.navigate(NavState(), Destination.Search)
        nav = NavLogic.navigate(nav, Destination.Search)
        assertEquals(listOf(home), nav.stack)
        nav = NavLogic.navigate(nav, Destination.Detail(3))
        nav = NavLogic.navigate(nav, Destination.Detail(3))
        assertEquals(2, nav.stack.size)
    }

    @Test
    fun navigateToPreviousIsBackNotLoop() {
        var nav = NavLogic.navigate(NavState(), Destination.Search)
        nav = NavLogic.navigate(nav, home)
        assertEquals(home, nav.current)
        assertTrue(nav.stack.isEmpty())
        assertTrue(nav.canExit)
    }

    @Test
    fun tabSwitchClearsStack() {
        var nav = NavLogic.navigate(NavState(), Destination.Search)
        nav = NavLogic.navigate(nav, Destination.Detail(1))
        nav = NavLogic.selectTab(nav, Tab.COLLECTION)
        assertTrue(nav.stack.isEmpty())
        assertEquals(
            Destination.TabScreen(Tab.COLLECTION), nav.current
        )
    }

    @Test
    fun watchLaterAndCollectionSearchBack() {
        var nav = NavLogic.navigate(
            NavState(), Destination.WatchLater
        )
        assertEquals(home, NavLogic.back(nav)!!.current)
        nav = NavLogic.selectTab(NavState(), Tab.COLLECTION)
        nav = NavLogic.navigate(nav, Destination.SearchDownloads)
        nav = NavLogic.back(nav)!!
        assertEquals(
            Destination.TabScreen(Tab.COLLECTION), nav.current
        )
    }

    @Test
    fun seeAllPagesBackAndRoundTrip() {
        for (dest in listOf(
            Destination.ContinueWatchingAll,
            Destination.RecentlyAddedAll
        )) {
            val nav = NavLogic.navigate(NavState(), dest)
            assertEquals(home, NavLogic.back(nav)!!.current)
            assertEquals(nav, NavLogic.decode(NavLogic.encode(nav)))
        }
    }

    @Test
    fun encodeDecodeRoundTrip() {
        var nav = NavLogic.selectTab(NavState(), Tab.SETTINGS)
        nav = NavLogic.navigate(
            nav, Destination.SettingsSubPage(SettingsPage.SERVERS)
        )
        nav = NavLogic.navigate(nav, Destination.Import)
        val restored = NavLogic.decode(NavLogic.encode(nav))
        assertEquals(nav, restored)

        val player = NavState(
            Destination.Player(9, 4, "/tmp/a:b.mkv", 1234),
            listOf(home, Destination.Search)
        )
        assertEquals(
            player, NavLogic.decode(NavLogic.encode(player))
        )
        assertEquals(NavState(), NavLogic.decode(emptyList()))
        assertEquals(
            NavState(), NavLogic.decode(listOf("bogus:1"))
        )
    }
}

class PageMotionTest {
    @org.junit.Test fun gentleDurationAndDirection() {
        org.junit.Assert.assertTrue(
            com.wistream.app.ui.PageMotion.DURATION_MS in 300..350
        )
        org.junit.Assert.assertTrue(
            com.wistream.app.ui.PageMotion.slideDp(true) > 0f
        )
        org.junit.Assert.assertTrue(
            com.wistream.app.ui.PageMotion.slideDp(false) < 0f
        )
    }
}
