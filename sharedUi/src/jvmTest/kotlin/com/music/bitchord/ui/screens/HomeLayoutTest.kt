package com.music.bitchord.ui.screens

import com.music.bitchord.data.model.HomeShelf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeLayoutTest {
    private val feed = listOf(
        HomeShelf("Quick picks", emptyList()),
        HomeShelf("최근 재생", emptyList()),
        HomeShelf("Mixed for you", emptyList()),
        HomeShelf("Something new", emptyList()),
    )

    private fun titles(shelves: List<HomeShelf>) = shelves.map { it.title }

    @Test
    fun `an untouched layout leaves the feed exactly as it was`() {
        assertEquals(feed, HomeLayout().applyTo(feed, "My playlists"))
    }

    @Test
    fun `hidden sections go, recents stays first, the listener's order holds`() {
        val layout = HomeLayout(
            order = listOf(HomeSection.MIXES.id, "feed:something new", HomeSection.QUICK_PICKS.id),
            hidden = setOf(HomeSection.QUICK_PICKS.id),
        )
        assertEquals(listOf("최근 재생", "Mixed for you", "Something new"), titles(layout.applyTo(feed, "My playlists")))
    }

    @Test
    fun `pinned playlists come in as one section, at the top until moved`() {
        val pinned = HomePlaylist("VLPL123", "Drive", null, "YouTube Music")
        val layout = HomeLayout(playlists = listOf(pinned))
        val arranged = layout.applyTo(feed, "내 플레이리스트")
        assertEquals("최근 재생", arranged[0].title)
        assertEquals("내 플레이리스트", arranged[1].title)
        assertEquals("VLPL123", arranged[1].items.single().browseId)
    }

    @Test
    fun `only real playlist links are taken`() {
        assertEquals("VLPLabc_123", HomePlaylist.youtubeBrowseId("https://music.youtube.com/playlist?list=PLabc_123"))
        assertNull(HomePlaylist.youtubeBrowseId("https://music.youtube.com/watch?v=x&list=RDAMVM1"))
        assertNull(HomePlaylist.youtubeBrowseId("https://example.com/playlist?list=PLabc"))
    }
}
