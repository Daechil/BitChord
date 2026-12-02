package com.music.bitchord.playback.karaoke

// KO: ported from Laya (https://github.com/04pril/Laya, GPL-3.0), a fellow BitChord fork.

import com.music.bitchord.playback.smart.MelSpectrogram

internal class WakeSignal constructor() {
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()

    fun await(millis: Long) {
        synchronized(lock) { lock.wait(millis) }
    }

    fun signal() {
        synchronized(lock) { lock.notifyAll() }
    }
}

internal fun startKaraokeThread(name: String, lowPriority: Boolean, body: () -> Unit) {
    Thread(body, name).apply {
        isDaemon = true
        if (lowPriority) priority = Thread.NORM_PRIORITY - 1
        start()
    }
}

internal fun sleepMillis(millis: Long) = Thread.sleep(millis)

internal fun cpuCount(): Int = Runtime.getRuntime().availableProcessors()

internal fun resampleAudio(samples: FloatArray, from: Int, to: Int): FloatArray? =
    MelSpectrogram.resample(samples, from.toDouble(), to.toDouble())
