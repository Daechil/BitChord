package com.music.bitchord.playback.karaoke

// KO: ported from Laya (https://github.com/04pril/Laya, GPL-3.0), a fellow BitChord fork.

/**
 * An MDX-Net vocal model and the STFT it was trained on, from UVR's own model
 * table (MIT).
 */
enum class MdxModel(
    val nFft: Int,
    val dimF: Int,
    /** UVR's per-model gain on the vocal before it is subtracted from the mix. */
    val compensate: Float,
) {
    /**
     * UVR-MDX-NET 9482, the one karaoke ships: a third of the work of UVR's
     * larger Voc_FT, which runs slower than real time on a phone's CPU.
     */
    MDX_9482(nFft = 6_144, dimF = 2_048, compensate = 1.035f);

    /** Context the model needs either side of what is kept from a chunk. */
    val trim: Int get() = nFft / 2
}

/** The vocal in one 44.1 kHz chunk of [MdxSeparator.CHUNK] frames. */
fun interface ChunkSeparator {
    fun separate(left: FloatArray, right: FloatArray, vocalLeft: FloatArray, vocalRight: FloatArray)
}

