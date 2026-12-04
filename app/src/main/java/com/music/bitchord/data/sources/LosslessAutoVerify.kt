package com.music.bitchord.data.sources

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.music.bitchord.data.sources.lossless.LosslessProvider
import com.music.bitchord.data.sources.lossless.LosslessStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * KO: the listener's choice to have an ended Tidal or Qobuz session verified again
 * without going to Sources: the check opens by itself (the captcha still needs a
 * person), and a pass turns the source back on.
 *
 * [pending] is what [com.music.bitchord.auth.LosslessAutoVerifyHost] shows, one
 * provider at a time. With the app in the background a notification stands in,
 * since Android won't let an app bring itself forward.
 */
object LosslessAutoVerify {
    private const val KEY = "ko_auto_verify"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _pending = MutableStateFlow<List<LosslessProvider>>(emptyList())
    val pending: StateFlow<List<LosslessProvider>> = _pending.asStateFlow()

    /** After [LosslessStore] is wired. */
    fun load() {
        _enabled.value = LosslessStore.read(KEY) == "1"
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        LosslessStore.write(KEY, if (on) "1" else null)
        if (!on) _pending.value = emptyList()
    }

    /** Queues [provider]'s check, once. */
    fun request(provider: LosslessProvider) {
        _pending.update { if (provider in it) it else it + provider }
    }

    /**
     * [provider]'s session ended (its switch already went off). False when auto
     * verify is off, so the caller gives its usual notice.
     */
    fun onExpired(context: Context, provider: LosslessProvider): Boolean {
        if (!_enabled.value) return false
        request(provider)
        if (!inForeground()) LosslessReminderAlarms.notifyEnded(context.applicationContext, provider)
        return true
    }

    /** The check closed: on a pass, [provider]'s rows go back on. */
    fun finished(provider: LosslessProvider) {
        _pending.update { it - provider }
        if (!provider.session.verified.value) return
        val kind = LosslessSource.kindOf(provider)
        SourceRegistry.configs.value.filter { it.kind == kind && !it.enabled }
            .forEach { SourceRegistry.setEnabled(it.id, true) }
    }

    private fun inForeground(): Boolean = runCatching {
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }.getOrDefault(false)
}
