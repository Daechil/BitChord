package com.music.bitchord.data.sources

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.sources.lossless.LosslessProvider
import com.music.bitchord.data.sources.lossless.LosslessStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * KO: the listener's choice to keep Tidal and Qobuz verified without going to
 * Sources. With it on, an ended session leaves the source's switch on, and while
 * the app is open any source switched on but not verified gets its check opened
 * ([com.music.bitchord.auth.LosslessAutoVerifyHost]): first without a page, in
 * case the broker lets it through, then on screen when the captcha needs a person.
 * Nothing happens with the app in the background.
 */
object LosslessAutoVerify {
    private const val KEY = "ko_auto_verify"
    private const val TAG = "BitChord"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _pending = MutableStateFlow<List<LosslessProvider>>(emptyList())
    val pending: StateFlow<List<LosslessProvider>> = _pending.asStateFlow()

    private val foreground = MutableStateFlow(false)

    /** Follows whether the app is on screen. */
    private val foregroundObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) { foreground.value = true }
        override fun onStop(owner: LifecycleOwner) { foreground.value = false }
    }

    /** After [LosslessStore] is wired. */
    fun load() {
        _enabled.value = LosslessStore.read(KEY) == "1"
    }

    /**
     * After [SourceRegistry.init], with [scope] on the main thread. This is called
     * from the startup thread, so the observer is added from [scope]: the process
     * lifecycle throws for one added on any other thread, and auto verify would
     * then never see the app open.
     */
    fun install(
        scope: CoroutineScope,
        needsPerson: (LosslessProvider) -> Unit = {},
        observe: (DefaultLifecycleObserver) -> Unit = { ProcessLifecycleOwner.get().lifecycle.addObserver(it) },
    ) {
        scope.launch {
            runCatching { observe(foregroundObserver) }
                .onFailure { TrackLog.w(TAG, "Auto verify can't follow the app's foreground", it) }
        }
        LosslessProvider.all.forEach { provider ->
            val wanted = combine(_enabled, SourceRegistry.configs) { on, configs ->
                on && configs.any { it.kind == LosslessSource.kindOf(provider) && it.enabled }
            }.distinctUntilChanged()
            scope.launch {
                combine(wanted, foreground, provider.session.verified) { on, open, verified -> on && open && !verified }
                    .distinctUntilChanged().collect { due -> if (due) request(provider) }
            }
            // Its source switched off: a check under way (or about to start) is dropped.
            scope.launch { wanted.collect { if (!it) finished(provider) } }
            // KO: the session ran out with the app in the background (music playing on):
            // the broker may grant a new one outright, with no page; otherwise [needsPerson].
            scope.launch {
                combine(wanted, foreground, provider.session.verified, provider.session.expired) { on, open, verified, expired ->
                    on && !open && !verified && expired
                }.distinctUntilChanged().collect { due -> if (due) tryInBackground(provider, needsPerson) }
            }
        }
    }

    private suspend fun tryInBackground(provider: LosslessProvider, needsPerson: (LosslessProvider) -> Unit) {
        val granted = runCatching { provider.session.verificationUrl().isEmpty() }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .getOrDefault(false)
        TrackLog.d(TAG, "Auto verify ${provider.label} in the background: ${if (granted) "granted outright" else "needs a person"}")
        if (!granted) needsPerson(provider)
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        LosslessStore.write(KEY, if (on) "1" else null)
        if (!on) {
            _pending.value = emptyList()
            // Back to the usual rule: a source without a session is switched off.
            LosslessProvider.all.filterNot { it.session.verified.value }.forEach(LosslessSource::switchOffInRegistry)
        }
    }

    /** Queues [provider]'s check, once. */
    fun request(provider: LosslessProvider) {
        _pending.update { if (provider in it) it else it + provider }
    }

    /** The check closed, passed or not; a source still unverified is asked again next time the app opens. */
    fun finished(provider: LosslessProvider) {
        _pending.update { it - provider }
    }
}
