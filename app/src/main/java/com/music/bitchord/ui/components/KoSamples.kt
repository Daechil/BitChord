package com.music.bitchord.ui.components

// KO: YouTube Music's Samples — short parts of songs, one screen each, swiped
// through upwards. Each clip plays on a small player of its own, so nothing
// lands in the queue, the history or Replay; taking audio focus pauses
// whatever the app was playing, as opening any other player would.

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.Sample
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.ui.icons.SfIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The Samples feed: what has been fetched so far, and how to get more. */
object KoSamples {
    val open = MutableStateFlow(false)
    val items = MutableStateFlow<List<Sample>>(emptyList())
    val loading = MutableStateFlow(false)
    val failed = MutableStateFlow(false)
    /** Why the last fetch failed, shown small under the message (no keys or personal data in it). */
    val error = MutableStateFlow<String?>(null)
    private var next: String? = null
    private var started = false

    /** What the app does with a song or album picked from here (the charts' own handler). */
    var onItemClick: ((ShelfItem) -> Unit)? = null

    /** The page last looked at, to come back to while the app stays open. */
    var lastPage = 0

    private const val HINT_KEY = "ko_samples_hint_seen"
    fun hintSeen(context: Context) =
        context.getSharedPreferences("bitchord_settings", Context.MODE_PRIVATE).getBoolean(HINT_KEY, false)
    fun markHintSeen(context: Context) =
        context.getSharedPreferences("bitchord_settings", Context.MODE_PRIVATE).edit().putBoolean(HINT_KEY, true).apply()

    /** Clips with no end of their own play this long. */
    const val DEFAULT_CLIP_MS = 30_000L

    /** The status and YouTube's own reason, never the request (its URL can carry a key). */
    private fun describe(e: Throwable): String {
        val text = e.message.orEmpty()
        val status = Regex("invalid: (\\d{3}[^.]*)").find(text)?.groupValues?.get(1)?.trim()
        val reason = Regex("\"message\"\\s*:\\s*\"([^\"]{1,120})").find(text)?.groupValues?.get(1)
        return listOfNotNull(status ?: e.javaClass.simpleName, reason).joinToString(" · ")
    }

    /** Which shown sample the next radio top-up grows from. */
    private var seed = 0

    /**
     * Fetches more: the next page of YouTube's own samples, and — since a feed
     * asked without an account soon goes round the same handful — songs from
     * the radio of one already shown, played from their best part.
     */
    suspend fun loadMore() {
        if (loading.value) return
        loading.value = true
        failed.value = false
        error.value = null
        // Closing the screen cancels this midway; it must not stay "loading" for good.
        try {
            val before = items.value.size
            if (!started || next != null) {
                YtMusicRepository.samples(next.takeIf { started }).fold(
                    onSuccess = { page ->
                        add(page.samples)
                        next = page.continuation
                        started = true
                    },
                    onFailure = { e ->
                        if (items.value.isEmpty()) failed.value = true
                        error.value = describe(e)
                    },
                )
                // A page with nothing on it and nothing before it is a failure too.
                if (items.value.isEmpty() && !failed.value) {
                    failed.value = true
                    if (error.value == null) error.value = "empty page"
                }
            }
            if (items.value.size - before < 2 && items.value.isNotEmpty()) topUpFromRadio()
        } finally {
            loading.value = false
        }
    }

    private suspend fun topUpFromRadio() {
        repeat(3) {
            val shown = items.value
            val from = shown.getOrNull(seed++ % shown.size) ?: return
            val songs = YtMusicRepository.radio(from.videoId).getOrNull().orEmpty()
            val before = items.value.size
            add(
                songs.take(12).map { song ->
                    Sample(song.videoId, song.title, song.artist, song.thumbnailUrl, startMs = UNKNOWN_START, endMs = null, albumBrowseId = null, isVideo = song.isVideo)
                },
            )
            if (items.value.size - before >= 2) return
        }
    }

    private fun add(more: List<Sample>) {
        val known = items.value.mapTo(HashSet()) { it.videoId }
        items.value = items.value + more.filter { it.videoId.length == 11 && known.add(it.videoId) }
    }

    /** A start not yet known: looked up from the song's best part as it comes up. */
    const val UNKNOWN_START = -1L

    /** [sample] with a start to play from, finding its best part when it has none. */
    suspend fun withStart(context: Context, sample: Sample): Sample {
        if (sample.startMs != UNKNOWN_START) return sample
        val song = com.music.bitchord.data.model.Song(sample.videoId, sample.title, sample.artist, sample.thumbnailUrl)
        // A lookup cut short (the screen closed) is not a start of 0: it is asked again next time.
        val start = try {
            com.music.bitchord.ui.replay.year.BestParts.startFor(context, song).startMs
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            0L
        }.coerceAtLeast(0L)
        val resolved = sample.copy(startMs = start, endMs = start + DEFAULT_CLIP_MS)
        items.value = items.value.map { if (it.videoId == sample.videoId && it.startMs == UNKNOWN_START) resolved else it }
        return resolved
    }

    /** The first name of a credit like "A, B & C" (YouTube's own separators), or null for none. */
    fun leadArtist(credit: String): String? =
        credit.split(", ", " & ", " x ", " X ", " feat. ", " ft. ", " · ").firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** Sets or clears the like on [videoId], on screen first and undone if YouTube says no. */
    suspend fun setLike(videoId: String, liked: Boolean): Boolean {
        val status = if (liked) LikeStatus.LIKE else LikeStatus.INDIFFERENT
        val previous = LikeState.overrides.value[videoId] ?: LikeStatus.INDIFFERENT
        LikeState.set(videoId, status)
        return YtMusicRepository.rate(videoId, status).fold(
            onSuccess = { true },
            onFailure = { LikeState.set(videoId, previous); false },
        )
    }
}

/**
 * The players the clips play on: two, taking turns, so the next card's clip is
 * already loaded at its start while this one plays, and a swipe starts it at
 * once. Each clip is clipped to the sample's own part and looped, read off the
 * same YouTube Opus cache the lyrics share video uses — outside the app's
 * queue, so a clip is never a play.
 *
 * Only the deck being heard reports to the screen ([onError], [onStolen]): the
 * other one pausing as the turn passes is not the listener pausing.
 */
@OptIn(UnstableApi::class)
private class SampleClipPlayer(context: Context) {
    private class Deck(val player: ExoPlayer) {
        var key: String? = null
    }

    var onError: () -> Unit = {}
    /** Something else took the sound (a call, the app's own music). */
    var onStolen: () -> Unit = {}

    private val decks = Array(2) { Deck(newPlayer(context)) }
    private var live = 0

    /** The player being heard. */
    val player: ExoPlayer get() = decks[live].player

    /** The clip being heard, if any. */
    val key: String? get() = decks[live].key

    init {
        decks.forEach { deck ->
            deck.player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (deck === decks[live]) onError()
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    val p = deck.player
                    if (deck === decks[live] && !isPlaying && p.playbackState == Player.STATE_READY && !p.playWhenReady) onStolen()
                }
            })
        }
    }

    private fun newPlayer(context: Context): ExoPlayer = ExoPlayer.Builder(context)
        // A clip is half a minute: no need to read far ahead, least of all on the waiting deck.
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(5_000, 15_000, 1_000, 2_000)
                .build(),
        )
        .build().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            repeatMode = Player.REPEAT_MODE_ONE
        }

    private fun ready(deck: Deck, id: String) = deck.key == id && deck.player.playbackState != Player.STATE_IDLE

    /** Starts [sample]; false when there is nothing to read it from yet. */
    fun play(sample: Sample): Boolean {
        val current = decks[live]
        // The same clip carries on, unless it failed: then it is loaded afresh.
        if (ready(current, sample.videoId)) {
            current.player.play()
            return true
        }
        val waiting = decks[1 - live]
        if (ready(waiting, sample.videoId)) {
            current.player.pause()
            live = 1 - live
            waiting.player.seekTo(0)
            waiting.player.playWhenReady = true
            return true
        }
        current.player.pause()
        if (!load(current, sample)) return false
        current.player.playWhenReady = true
        return true
    }

    /** Loads [sample] on the waiting deck, at its start, silent until [play] turns to it. */
    fun prime(sample: Sample) {
        if (sample.startMs == KoSamples.UNKNOWN_START) return
        if (decks[live].key == sample.videoId || ready(decks[1 - live], sample.videoId)) return
        val waiting = decks[1 - live]
        waiting.player.playWhenReady = false
        load(waiting, sample)
    }

    private fun load(deck: Deck, sample: Sample): Boolean {
        val (factory, uri) = AudioCache.opusShareSource(sample.videoId) ?: return false
        val item = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(sample.startMs.coerceAtLeast(0))
                    .setEndPositionMs(clipEnd(sample))
                    .build(),
            )
            .build()
        deck.player.setMediaSource(DefaultMediaSourceFactory(factory).createMediaSource(item))
        deck.player.prepare()
        deck.key = sample.videoId
        return true
    }

    private fun clipEnd(sample: Sample) = sample.endMs ?: (sample.startMs.coerceAtLeast(0) + KoSamples.DEFAULT_CLIP_MS)

    fun clipLength(sample: Sample): Long = clipEnd(sample) - sample.startMs.coerceAtLeast(0)

    fun release() {
        decks.forEach {
            it.player.release()
            it.key = null
        }
    }
}

/** The way into Samples, at the top of Explore. */
@Composable
internal fun SamplesEntry() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PAGE_GUTTER, end = PAGE_GUTTER, bottom = 20.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable { KoSamples.open.value = true },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Icon(
                SfIcons.Waves,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.ko_samples),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(R.string.ko_samples_entry_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(SfIcons.Play, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The Samples screen, hosted with the other KO windows. */
@Composable
internal fun SamplesHost() {
    val open by KoSamples.open.collectAsStateWithLifecycle()
    if (!open) return
    val close = { KoSamples.open.value = false }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let {
                it.setDimAmount(0f)
                WindowCompat.getInsetsController(it, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
        SamplesScreen(onClose = close)
    }
}

@Composable
private fun SamplesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by KoSamples.items.collectAsStateWithLifecycle()
    val loading by KoSamples.loading.collectAsStateWithLifecycle()
    val failed by KoSamples.failed.collectAsStateWithLifecycle()
    val clips = remember { SampleClipPlayer(context.applicationContext) }
    DisposableEffect(clips) { onDispose { clips.release() } }

    // Back where it was left, this time the app is open.
    val pager = rememberPagerState(initialPage = KoSamples.lastPage.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    // How to use it, the first time only: gone with the first swipe.
    var showHint by remember { mutableStateOf(!KoSamples.hintSeen(context)) }
    var paused by remember { mutableStateOf(false) }
    var unplayable by remember { mutableStateOf(false) }
    // A line under the title for what an action just did ("saved to …").
    var notice by remember { mutableStateOf<String?>(null) }
    var savingFor by remember { mutableStateOf<Sample?>(null) }
    val artistMissing = stringResource(R.string.ko_samples_artist_missing)
    var progress by remember { mutableFloatStateOf(0f) }

    // Out of sight (home, another app, the screen off), the clip waits.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val onScreen by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val hidden = !onScreen.isAtLeast(Lifecycle.State.STARTED)

    LaunchedEffect(Unit) { if (KoSamples.items.value.isEmpty()) KoSamples.loadMore() }

    DisposableEffect(clips) {
        // A clip that fails to load says so rather than sitting silent; one whose
        // sound was taken shows as paused.
        clips.onError = { unplayable = true }
        clips.onStolen = { paused = true }
        onDispose {
            clips.onError = {}
            clips.onStolen = {}
        }
    }

    // The page settled on is the clip heard. Keyed on its video, not the list:
    // the feed growing (or a best part being filled in) mustn't restart it.
    LaunchedEffect(clips) {
        snapshotFlow { pager.settledPage to items.getOrNull(pager.settledPage)?.videoId }.collect { (page, id) ->
            if (id == null) return@collect
            val sample = KoSamples.items.value.getOrNull(page) ?: return@collect
            KoSamples.lastPage = page
            if (showHint && page > 0) {
                showHint = false
                KoSamples.markHintSeen(context)
            }
            paused = false
            unplayable = false
            notice = null
            val ready = KoSamples.withStart(context.applicationContext, sample)
            if (pager.settledPage != page) return@collect
            unplayable = !clips.play(ready)
            // The next one's best part is found while this one plays.
            // ...and its clip loaded on the other deck, so the swipe starts it at once.
            KoSamples.items.value.getOrNull(page + 1)?.let { next ->
                launch {
                    val primed = KoSamples.withStart(context.applicationContext, next)
                    if (pager.settledPage == page && !unplayable) clips.prime(primed)
                }
            }
        }
    }
    // Three from the end, more is asked for.
    LaunchedEffect(pager.settledPage, items.size) {
        if (items.isNotEmpty() && items.size - pager.settledPage <= 3) KoSamples.loadMore()
    }
    LaunchedEffect(paused, hidden) {
        if (paused || hidden) clips.player.pause() else if (clips.key != null) clips.player.play()
    }
    LaunchedEffect(clips) {
        while (true) {
            val sample = KoSamples.items.value.getOrNull(pager.settledPage)
            progress = if (sample == null) 0f
            else (clips.player.currentPosition.toFloat() / clips.clipLength(sample).coerceAtLeast(1)).coerceIn(0f, 1f)
            delay(100)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (failed && !loading) {
                    val reason by KoSamples.error.collectAsStateWithLifecycle()
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        MessageState(
                            stringResource(R.string.ko_samples_failed),
                            actionLabel = stringResource(R.string.ko_charts_retry),
                            onAction = { scope.launch { KoSamples.loadMore() } },
                        )
                        reason?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.5f),
                                modifier = Modifier.padding(horizontal = 32.dp),
                            )
                        }
                    }
                } else {
                    CircularProgressIndicator(color = Color.White)
                }
            }
        } else {
            VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                val sample = items[page]
                SamplePage(
                    sample = sample,
                    current = page == pager.settledPage,
                    paused = paused,
                    unplayable = unplayable && page == pager.settledPage,
                    progress = if (page == pager.settledPage) progress else 0f,
                    onTogglePause = { paused = !paused },
                    onPlaySong = {
                        clips.player.pause()
                        onClose()
                        KoSamples.onItemClick?.invoke(
                            ShelfItem(sample.title, sample.artist, sample.thumbnailUrl, sample.videoId, null, isVideo = sample.isVideo),
                        )
                    },
                    onAlbum = sample.albumBrowseId?.let { album ->
                        {
                            onClose()
                            KoSamples.onItemClick?.invoke(ShelfItem(sample.title, sample.artist, sample.thumbnailUrl, null, album))
                        }
                    },
                    // Samples name the artist but don't link them: the page is looked up by
                    // the first credited name, and opened only on an exact match.
                    onArtist = KoSamples.leadArtist(sample.artist)?.let { name ->
                        {
                            scope.launch {
                                val id = YtMusicRepository.findArtistPageId(name).getOrNull()
                                if (id == null) {
                                    notice = artistMissing
                                } else {
                                    onClose()
                                    KoSamples.onItemClick?.invoke(ShelfItem(name, "", null, null, id))
                                }
                            }
                        }
                    },
                    onSave = { savingFor = sample },
                    notice = notice.takeIf { page == pager.settledPage },
                )
            }
        }

        AnimatedVisibility(
            visible = showHint && items.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center).padding(top = 260.dp),
        ) {
            Text(
                stringResource(R.string.ko_samples_hint),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        savingFor?.let { sample ->
            SamplesSavePicker(
                sample = sample,
                onDone = { message ->
                    savingFor = null
                    if (message != null) notice = message
                },
            )
        }

        // The bar over it all: close, and the screen's name.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = onClose) {
                Icon(SfIcons.Close, contentDescription = stringResource(R.string.ko_samples_close), tint = Color.White)
            }
            Text(
                stringResource(R.string.ko_samples),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun SamplePage(
    sample: Sample,
    current: Boolean,
    paused: Boolean,
    unplayable: Boolean,
    progress: Float,
    onTogglePause: () -> Unit,
    onPlaySong: () -> Unit,
    onAlbum: (() -> Unit)?,
    onArtist: (() -> Unit)?,
    onSave: () -> Unit,
    notice: String?,
) {
    val scope = rememberCoroutineScope()
    val overrides by LikeState.overrides.collectAsStateWithLifecycle()
    val liked = overrides[sample.videoId] == LikeStatus.LIKE
    var likeFailed by remember(sample.videoId) { mutableStateOf<Int?>(null) }
    val signedIn = Innertube.cookie != null
    // YouTube's frame-at-a-time art, else the video's own still if that won't load.
    val art = sample.thumbnailUrl ?: "https://i.ytimg.com/vi/${sample.videoId}/hqdefault.jpg"
    val fallbackArt = androidx.compose.ui.graphics.painter.ColorPainter(Color.DarkGray).let { dark ->
        coil3.compose.rememberAsyncImagePainter("https://i.ytimg.com/vi/${sample.videoId}/hqdefault.jpg", error = dark)
    }

    val likedNow = androidx.compose.runtime.rememberUpdatedState(liked)
    // A heart over the cover for a moment, after a double tap.
    var burst by remember(sample.videoId) { mutableStateOf(0) }
    fun like(to: Boolean) {
        if (!signedIn) {
            likeFailed = R.string.ko_samples_sign_in
            return
        }
        scope.launch {
            likeFailed = if (KoSamples.setLike(sample.videoId, to)) null else R.string.ko_samples_like_failed
        }
    }
    LaunchedEffect(burst) { if (burst > 0) { delay(700); burst = -burst } }

    Box(
        Modifier
            .fillMaxSize()
            // One tap holds or plays on; two like it, as YouTube Music's own samples do.
            .pointerInput(sample.videoId, signedIn) {
                detectTapGestures(
                    onTap = { onTogglePause() },
                    onDoubleTap = {
                        burst = kotlin.math.abs(burst) + 1
                        if (!likedNow.value) like(true)
                    },
                )
            },
    ) {
        // The cover twice: blurred across the screen, and whole in the middle.
        AsyncImage(
            model = art,
            contentDescription = null,
            error = fallbackArt,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .blur(40.dp),
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
        AsyncImage(
            model = art,
            contentDescription = null,
            error = fallbackArt,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
        AnimatedVisibility(
            visible = burst > 0,
            enter = fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.6f),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Icon(SfIcons.HeartFill, contentDescription = null, tint = Color.White, modifier = Modifier.size(96.dp))
        }
        AnimatedVisibility(
            visible = current && paused,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                Modifier
                    .size(72.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(SfIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
            }
        }

        // Title, credits and actions, over a shade so they read on any cover.
        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 20.dp, end = 12.dp, top = 48.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(
                        sample.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sample.artist.isNotBlank()) {
                        Text(
                            sample.artist,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val note = when {
                        unplayable -> stringResource(R.string.ko_samples_unplayable)
                        likeFailed != null -> stringResource(likeFailed!!)
                        else -> notice
                    }
                    note?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SampleAction(
                        icon = if (liked) SfIcons.HeartFill else SfIcons.Heart,
                        label = stringResource(R.string.ko_samples_like),
                    ) {
                        like(!liked)
                    }
                    SampleAction(icon = SfIcons.AddToPlaylist, label = stringResource(R.string.ko_samples_save)) {
                        if (signedIn) onSave() else likeFailed = R.string.ko_samples_sign_in_save
                    }
                    SampleAction(icon = SfIcons.PlayCircle, label = stringResource(R.string.ko_samples_full_song), onClick = onPlaySong)
                    onAlbum?.let { SampleAction(icon = SfIcons.Album, label = stringResource(R.string.ko_samples_album), onClick = it) }
                    onArtist?.let { SampleAction(icon = SfIcons.Artist, label = stringResource(R.string.ko_samples_artist), onClick = it) }
                }
            }
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
                progress = { progress },
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.25f),
                drawStopIndicator = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        }
    }
}

@Composable
private fun SampleAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.16f))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The account's own playlists, to save the sample's song to one. */
@Composable
private fun SamplesSavePicker(sample: Sample, onDone: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<com.music.bitchord.data.model.UserPlaylist>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val savedFormat = stringResource(R.string.ko_samples_saved)
    val saveFailed = stringResource(R.string.ko_samples_save_failed)
    val loadFailed = stringResource(R.string.ko_samples_playlists_failed)
    val retry = stringResource(R.string.ko_charts_retry)
    val none = stringResource(R.string.ko_samples_no_playlists)
    LaunchedEffect(attempt) {
        failed = false
        YtMusicRepository.userPlaylists().fold(
            onSuccess = { playlists = it },
            onFailure = { failed = true },
        )
    }
    KoWindow(title = stringResource(R.string.ko_samples_save_title), onBack = { onDone(null) }) {
        val list = playlists
        when {
            failed -> windowError(loadFailed, retry = retry) { attempt++ }
            list == null -> windowText("…")
            list.isEmpty() -> windowText(none)
            else -> windowCard(rows = list, header = sample.title, key = { it.playlistId }) { playlist ->
                WindowLine(title = playlist.title, detail = playlist.subtitle.ifBlank { null }) {
                    if (busy) return@WindowLine
                    busy = true
                    scope.launch {
                        val ok = YtMusicRepository.addToPlaylist(playlist.playlistId, listOf(sample.videoId)).isSuccess
                        busy = false
                        onDone(if (ok) savedFormat.format(playlist.title) else saveFailed)
                    }
                }
            }
        }
    }
}
