package com.music.bitchord.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** KO: the name Samples' artist button looks up, from YouTube's credit line. */
class SamplesArtistTest {
    @Test
    fun firstOfSeveral() {
        assertEquals("Travis Scott", KoSamples.leadArtist("Travis Scott, Drake & Swae Lee"))
        assertEquals("Imagine Dragons", KoSamples.leadArtist("Imagine Dragons x J.I.D"))
        assertEquals("NewJeans", KoSamples.leadArtist("NewJeans"))
    }

    @Test
    fun noneForBlank() {
        assertNull(KoSamples.leadArtist(""))
        assertNull(KoSamples.leadArtist("  "))
    }
}
