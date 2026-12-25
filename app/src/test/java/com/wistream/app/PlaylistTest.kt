package com.wistream.app

import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.PlaylistLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistTest {

    private fun episode(
        id: Long,
        season: Int,
        episode: Int,
        seriesKey: String? = "series|show",
        episodeTitle: String? = null
    ) = MediaEntry(
        id = id,
        mediaKey = "series|show|s${season}e$episode",
        seriesKey = seriesKey,
        title = "Show",
        year = 2024,
        type = MediaType.EPISODE,
        season = season,
        episode = episode,
        addedAt = id,
        sources = emptyList(),
        episodeTitle = episodeTitle
    )

    private fun movie(id: Long) = MediaEntry(
        id = id,
        mediaKey = "movie|film|2024",
        seriesKey = null,
        title = "Film",
        year = 2024,
        type = MediaType.MOVIE,
        season = null,
        episode = null,
        addedAt = id,
        sources = emptyList()
    )

    @Test
    fun episodesOrderedBySeasonThenEpisode() {
        val library = listOf(
            episode(3, 2, 1),
            episode(1, 1, 2),
            episode(2, 1, 1),
            episode(4, 1, 1, seriesKey = "series|other"),
            movie(5)
        )
        val playlist = PlaylistLogic.orderedEpisodes(
            library, library[1]
        )
        assertEquals(listOf(2L, 1L, 3L), playlist.map { it.id })
        assertTrue(PlaylistLogic.showPlaylist(playlist))
    }

    @Test
    fun movieAndSingleEpisodeGetNoPlaylist() {
        val film = movie(1)
        assertTrue(
            PlaylistLogic.orderedEpisodes(listOf(film), film)
                .isEmpty()
        )
        val only = episode(2, 1, 1)
        val single = PlaylistLogic.orderedEpisodes(
            listOf(only), only
        )
        assertEquals(1, single.size)
        assertFalse(PlaylistLogic.showPlaylist(single))
    }

    @Test
    fun currentNextPreviousFollowPlaylistOrder() {
        val playlist = listOf(
            episode(1, 1, 1),
            episode(2, 1, 2),
            episode(3, 2, 1)
        )
        assertEquals(1, PlaylistLogic.currentIndex(playlist, 2))
        assertEquals(3L, PlaylistLogic.next(playlist, 2)?.id)
        assertEquals(1L, PlaylistLogic.previous(playlist, 2)?.id)
        assertNull(PlaylistLogic.next(playlist, 3))
        assertNull(PlaylistLogic.previous(playlist, 1))
        assertNull(PlaylistLogic.next(playlist, 99))
    }

    @Test
    fun episodeLabelShowsCodeAndName() {
        assertEquals(
            "S01E03",
            PlaylistLogic.episodeLabel(episode(1, 1, 3))
        )
        assertEquals(
            "S02E10 · Finale",
            PlaylistLogic.episodeLabel(
                episode(2, 2, 10, episodeTitle = "Finale")
            )
        )
    }

    @Test
    fun yearLedLabelNeverShowsYearAsEpisode() {
        val entry = episode(
            1, 1, 2, episodeTitle = "1928 \u00b7 Champagne"
        )
        assertEquals(
            "1928 \u00b7 Champagne",
            PlaylistLogic.episodeLabel(entry)
        )
        assertEquals(
            "Show \u00b7 1928 \u00b7 Champagne",
            entry.displayTitle
        )
        // Normal episode label unchanged.
        assertEquals(
            "S01E05",
            PlaylistLogic.episodeLabel(episode(2, 1, 5))
        )
    }
}
