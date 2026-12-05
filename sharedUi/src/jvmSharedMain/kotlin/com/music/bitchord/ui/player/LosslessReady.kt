package com.music.bitchord.ui.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * KO: queued tracks whose lossless copy is already read ahead, by media id, for the
 * queue's "FLAC" mark. Filled by the phone's read-ahead; the desktop leaves it empty.
 */
object LosslessReady {
    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    fun add(id: String) = _ids.update { it + id }

    fun drop(id: String) = _ids.update { it - id }
}
