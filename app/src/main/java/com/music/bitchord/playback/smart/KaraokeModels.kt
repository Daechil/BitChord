package com.music.bitchord.playback.smart

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.music.bitchord.data.Http
import com.music.bitchord.playback.Karaoke
import com.music.bitchord.playback.karaoke.KaraokeModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * KO: karaoke's vocal model (UVR-MDX-NET 9482, MIT, 30 MB), fetched the first time
 * karaoke is switched on rather than riding in every APK — the way [AutomixModels]
 * fetches Automix's.
 *
 * Until it is on disk [KaraokeModel] is not installed, so karaoke runs on its spectral
 * remover (Laya's fallback) and the song never stops for want of it. Once the file is
 * here and matches the size and SHA-256 below, the model is installed and the next
 * segment is separated by the network.
 *
 * Sources, tried in turn: Ultimate Vocal Remover's own public release, then the copy in
 * Laya's repository at a pinned commit. Both serve the same bytes (checked 2026-12-02).
 */
object KaraokeModels {

    const val FILE_NAME = KaraokeModel.ASSET
    const val BYTES = 29_704_436L
    private const val SHA256 = "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184"

    private val SOURCES = listOf(
        "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/$FILE_NAME",
        "https://raw.githubusercontent.com/04pril/Laya/430f9d8/app/src/main/assets/$FILE_NAME",
    )

    sealed interface State {
        data object Ready : State
        data object Missing : State
        data class Downloading(val fraction: Float) : State
        data object Failed : State
    }

    private val _state = MutableStateFlow<State>(State.Missing)
    val state: StateFlow<State> = _state.asStateFlow()

    private const val TAG = "KaraokeModels"
    private const val RETRY_AFTER_MS = 2 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    @Volatile private var filesDir: File? = null
    private var job: Job? = null
    private var failedAt = 0L

    /** Called once at launch: installs the model if it is here, and fetches it whenever karaoke is turned on without it. */
    fun install(context: Context) {
        synchronized(lock) {
            if (filesDir != null) return
            filesDir = context.applicationContext.filesDir
        }
        if (isPresent()) ready()
        scope.launch {
            Karaoke.enabled.collect { on -> if (on) request(force = false) }
        }
    }

    /** Settings' retry. */
    fun download() = request(force = true)

    private fun file(): File? = filesDir?.let { File(it, FILE_NAME) }

    private fun isPresent(): Boolean = file()?.length() == BYTES

    private fun ready() {
        val path = file()?.absolutePath ?: return
        KaraokeModel.install { path }
        _state.value = State.Ready
    }

    private fun request(force: Boolean) {
        synchronized(lock) {
            if (filesDir == null || job?.isActive == true) return
            if (isPresent()) {
                ready()
                return
            }
            if (!force && failedAt != 0L && SystemClock.elapsedRealtime() - failedAt < RETRY_AFTER_MS) return
            job = scope.launch { fetch() }
        }
    }

    private fun fetch() {
        _state.value = State.Downloading(0f)
        var last: Exception? = null
        for (url in SOURCES) {
            try {
                fetchFrom(url)
                synchronized(lock) { failedAt = 0L }
                ready()
                Log.i(TAG, "Karaoke model ready")
                return
            } catch (e: Exception) {
                Log.w(TAG, "Karaoke model download failed from $url", e)
                last = e
            }
        }
        Log.w(TAG, "Karaoke model unavailable", last)
        synchronized(lock) { failedAt = SystemClock.elapsedRealtime() }
        _state.value = State.Failed
    }

    private fun fetchFrom(url: String) {
        val target = file() ?: return
        val part = File(target.parentFile, "$FILE_NAME.part")
        Http.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty body")
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        read += n
                        if (read > BYTES) throw IOException("larger than expected")
                        if (read - lastReport >= 256 * 1024) {
                            lastReport = read
                            _state.value = State.Downloading((read.toFloat() / BYTES).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (read != BYTES || hash != SHA256) {
                part.delete()
                throw IOException("failed verification ($read bytes, sha256 $hash)")
            }
        }
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("could not move the model into place")
        }
    }
}
