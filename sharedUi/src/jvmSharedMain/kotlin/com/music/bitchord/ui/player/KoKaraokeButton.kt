package com.music.bitchord.ui.player

// KO: karaoke's mic disc, adapted from Laya's KaraokeToggleButton
// (https://github.com/04pril/Laya, GPL-3.0) to this player's chrome and to strings the
// host supplies (this app keeps its own words in the app module).

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.playback.Karaoke
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** KO: the karaoke disc's words, from the host (see [PlayerHost.karaokeStrings]). */
data class KaraokeStrings(
    val singAlong: String = "Sing along",
    val restoreVocals: String = "Bring the vocals back",
    val level: String = "Vocal removal",
    val mono: String = "This track is mono, so the vocal can't be taken out",
    val remote: String = "Karaoke works only on this phone's own output",
    val downloading: String = "Getting the vocal model ready…",
)

/**
 * Karaoke: takes the vocal out of what is playing while the lyrics carry on — see
 * [com.music.bitchord.playback.KaraokeProcessor]. A disc beside the translate disc, lit
 * while it is on, wearing a mic.
 *
 * A tap switches it. Holding it grows the disc upward into a capsule — how much of the
 * vocal goes, 0–100% — and the same finger drags it there without lifting; the capsule
 * stays a moment for another touch, then shrinks back. Holding while off switches on too.
 *
 * Dimmed where it can't do its job: the music is coming out of another device (a tap says
 * so), or this track is mono (said once). A spinning ring means the song's vocal is still
 * being prepared; the song keeps its voice until it is, or the spectral remover stands in.
 */
@Composable
internal fun KaraokeToggleButton(enabled: Boolean) {
    val on by Karaoke.enabled.collectAsStateWithLifecycle()
    val mono by Karaoke.unavailable.collectAsStateWithLifecycle()
    val level by Karaoke.level.collectAsStateWithLifecycle()
    val neural by Karaoke.neural.collectAsStateWithLifecycle()
    val cast by PlayerPlatform.host.castState.collectAsStateWithLifecycle()
    val watch by PlayerPlatform.host.watchOutput.collectAsStateWithLifecycle()
    val words = PlayerPlatform.host.karaokeStrings()
    val remote = cast.connectedName != null || watch.active
    val preparing = on && !neural && !remote
    var announced by remember { mutableStateOf(on && mono) }
    LaunchedEffect(on && mono) {
        if (on && mono && !announced) PlayerPlatform.host.showMessage(words.mono)
        announced = on && mono
    }

    var expanded by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(0) }
    LaunchedEffect(expanded, touched) {
        if (!expanded) return@LaunchedEffect
        delay(KARAOKE_SLIDER_IDLE_MS)
        expanded = false
    }
    if (!on || !enabled) expanded = false
    val grown by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(if (expanded) 220 else 180),
        label = "karaokeGrow",
    )

    val chrome = LocalPlayerChrome.current
    val tint = when {
        !enabled || remote || (on && mono) -> chromeWhite(0.42f)
        on -> Color.White.copy(alpha = if (chrome) CHROME_FULL_ALPHA else 1f)
        else -> chromeWhite(0.78f)
    }
    val discAlpha by animateFloatAsState(
        targetValue = if (on && !remote) 0.34f else 0.18f,
        label = "karaokeDisc",
    )
    val description = if (on) words.restoreVocals else words.singAlong
    val capsulePx = with(LocalDensity.current) { KARAOKE_CAPSULE_HEIGHT.toPx() }
    val tap = {
        if (remote) PlayerPlatform.host.showMessage(words.remote) else Karaoke.setEnabled(!on)
    }
    Box(Modifier.size(KARAOKE_DISC)) {
        Box(
            modifier = Modifier
                .size(KARAOKE_DISC)
                .graphicsLayer { alpha = if (grown > 0f) 0f else 1f }
                .clip(CircleShape)
                .additiveChrome(chrome)
                .background(Color.White.copy(alpha = discAlpha))
                .semantics {
                    contentDescription = description
                    role = Role.Button
                    onClick { tap(); true }
                    onLongClick(words.level) {
                        if (!remote) {
                            if (!on) Karaoke.setEnabled(true)
                            expanded = true
                        }
                        true
                    }
                }
                .pointerInput(enabled, remote, on) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var lifted = false
                        val finished = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            lifted = waitForUpOrCancellation() != null
                        } != null
                        if (finished) {
                            if (lifted) tap()
                            return@awaitEachGesture
                        }
                        if (remote) {
                            PlayerPlatform.host.showMessage(words.remote)
                            return@awaitEachGesture
                        }
                        if (!on) Karaoke.setEnabled(true)
                        expanded = true
                        touched++
                        var last = down.position.y
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            val moved = last - change.position.y
                            last = change.position.y
                            if (moved != 0f) {
                                Karaoke.setLevel(Karaoke.level.value + moved / capsulePx)
                                touched++
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (preparing) {
                CircularProgressIndicator(modifier = Modifier.size(31.dp), color = tint, strokeWidth = 1.5.dp)
            }
            Icon(imageVector = Icons.Rounded.Mic, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        }
        if (grown > 0f) {
            Popup(alignment = Alignment.BottomCenter, onDismissRequest = { expanded = false }) {
                KaraokeLevelCapsule(
                    level = level,
                    grown = grown,
                    tint = tint,
                    description = words.level,
                    onLevel = {
                        Karaoke.setLevel(it)
                        touched++
                    },
                )
            }
        }
    }
}

@Composable
private fun KaraokeLevelCapsule(level: Float, grown: Float, tint: Color, description: String, onLevel: (Float) -> Unit) {
    val height = KARAOKE_DISC + (KARAOKE_CAPSULE_HEIGHT - KARAOKE_DISC) * grown
    fun levelAt(y: Float, height: Int) = (1f - y / height).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .width(KARAOKE_DISC)
            .height(height)
            .clip(RoundedCornerShape(KARAOKE_DISC / 2))
            .background(Color.Black.copy(alpha = 0.42f * grown))
            .background(Color.White.copy(alpha = 0.34f))
            .pointerInput(Unit) { detectTapGestures { onLevel(levelAt(it.y, size.height)) } }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    onLevel(levelAt(change.position.y, size.height))
                }
            }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f)
                setProgress { onLevel(it); true }
            },
    ) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(level * grown)
                .background(Color.White.copy(alpha = 0.92f)),
        )
        Text(
            text = "${(level * 100).roundToInt()}%",
            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = if (level > 0.88f) Color.Black.copy(alpha = 0.7f) else Color.White,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 9.dp)
                .graphicsLayer { alpha = ((grown - 0.6f) / 0.4f).coerceIn(0f, 1f) },
        )
        Box(Modifier.align(Alignment.BottomCenter).size(KARAOKE_DISC), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = if (level * grown > 0.15f) Color.Black.copy(alpha = 0.7f) else tint,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

private val KARAOKE_DISC = 34.dp
private val KARAOKE_CAPSULE_HEIGHT = 156.dp

/** How long the level capsule stays out untouched. */
private const val KARAOKE_SLIDER_IDLE_MS = 2_500L
