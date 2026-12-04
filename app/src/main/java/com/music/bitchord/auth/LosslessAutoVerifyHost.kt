package com.music.bitchord.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.sources.LosslessAutoVerify

/** KO: shows the check [LosslessAutoVerify] has queued, wherever the app is. */
@Composable
fun LosslessAutoVerifyHost() {
    val pending by LosslessAutoVerify.pending.collectAsStateWithLifecycle()
    val provider = pending.firstOrNull() ?: return
    key(provider) {
        LosslessVerifyDialog(provider) { LosslessAutoVerify.finished(provider) }
    }
}
