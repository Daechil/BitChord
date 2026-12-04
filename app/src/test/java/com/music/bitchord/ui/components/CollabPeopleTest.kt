package com.music.bitchord.ui.components

import com.music.bitchord.data.collab.CollabRow
import com.music.bitchord.data.collab.Contributor
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollabPeopleTest {
    private fun song(n: Int) = Song(videoId = "v$n", title = "t$n", artist = "a", thumbnailUrl = null, fromAutoplay = false, setVideoId = "s$n")
    private fun row(n: Int, channel: String) = "s$n" to CollabRow("s$n", Contributor("p$channel", null, channel), null)

    @Test
    fun eachPersonOnceInTheOrderTheyFirstAdded() {
        val rows = mapOf(row(1, "B"), row(2, "A"), row(3, "B"))
        val people = KoCollab.people((1..4).map(::song), rows)
        assertEquals(listOf("B", "A"), people.map { it.channelId })
    }

    @Test
    fun onlyAPageWithCollaborativeRowsIsCollaborative() {
        val rows = mapOf(row(1, "A"))
        assertTrue(KoCollab.isCollaborative(listOf(song(9), song(1)), rows))
        assertFalse(KoCollab.isCollaborative(listOf(song(9)), rows))
        assertFalse(KoCollab.isCollaborative(listOf(song(1)), emptyMap()))
    }
}
