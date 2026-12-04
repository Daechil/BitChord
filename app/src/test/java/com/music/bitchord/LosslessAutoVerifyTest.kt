package com.music.bitchord

import com.music.bitchord.data.sources.LosslessAutoVerify
import com.music.bitchord.data.sources.lossless.LosslessProvider
import com.music.bitchord.data.sources.lossless.LosslessStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LosslessAutoVerifyTest {
    private val store = mutableMapOf<String, String>()

    @Before
    fun wire() {
        LosslessStore.read = { store[it] }
        LosslessStore.write = { k, v -> if (v == null) store.remove(k) else store[k] = v }
    }

    @After
    fun reset() {
        LosslessAutoVerify.setEnabled(false)
        LosslessStore.read = { null }
        LosslessStore.write = { _, _ -> }
    }

    @Test
    fun `the choice is kept and read back`() {
        LosslessAutoVerify.setEnabled(true)
        LosslessAutoVerify.load()
        assertTrue(LosslessAutoVerify.enabled.value)
        LosslessAutoVerify.setEnabled(false)
        assertFalse("off leaves nothing stored", store.isNotEmpty())
        LosslessAutoVerify.load()
        assertFalse(LosslessAutoVerify.enabled.value)
    }

    @Test
    fun `each provider is queued once, and turning off clears the queue`() {
        LosslessAutoVerify.setEnabled(true)
        LosslessAutoVerify.request(LosslessProvider.Tidal)
        LosslessAutoVerify.request(LosslessProvider.Qobuz)
        LosslessAutoVerify.request(LosslessProvider.Tidal)
        assertEquals(listOf(LosslessProvider.Tidal, LosslessProvider.Qobuz), LosslessAutoVerify.pending.value)
        LosslessAutoVerify.setEnabled(false)
        assertEquals(emptyList<LosslessProvider>(), LosslessAutoVerify.pending.value)
    }
}
