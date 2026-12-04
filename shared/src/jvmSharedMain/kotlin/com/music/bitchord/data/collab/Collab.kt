package com.music.bitchord.data.collab

// KO: collaborative playlists. A collaborative playlist's song rows say who added each
// song (`contributorsAvatars`) and carry an up/down vote (`engagementBar`), whose buttons
// each hold the feedback token YouTube wants sent for that exact change. Read here off
// the playlist's pages, kept by each row's playlist-entry id, and voted on with those tokens.

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Who added a song: their name (for reading aloud), picture and channel. */
data class Contributor(val name: String?, val avatarUrl: String?, val channelId: String?)

/** A listener's own vote on a row, and what it adds to the row's score. */
enum class Vote(val weight: Int) { NONE(0), UP(1), DOWN(-1) }

/** The four feedback tokens of a row's vote buttons: cast and take back, each way. */
data class VoteTokens(val up: String?, val upUndo: String?, val down: String?, val downUndo: String?)

/**
 * A row's vote: the score without the listener's own vote ([others]), the listener's
 * vote ([mine]), and the tokens that change it.
 */
data class VoteState(val others: Int, val mine: Vote, val tokens: VoteTokens) {
    val score: Int get() = others + mine.weight

    /** One request on the way to a new vote, and the vote once it has gone through. */
    data class Step(val token: String, val after: VoteState)

    /**
     * What tapping [button] (UP or DOWN) asks for, as the requests to send in order.
     *
     * Tapping the vote already cast takes it back. Tapping the other one first takes the
     * cast one back, then casts: whether YouTube swaps them on its own isn't known, and
     * this order is right either way. Null when a token it needs is missing.
     */
    fun tap(button: Vote): List<Step>? {
        require(button != Vote.NONE)
        val none = copy(mine = Vote.NONE)
        return when {
            mine == button -> listOf(Step(undoToken(button) ?: return null, none))
            mine == Vote.NONE -> listOf(Step(castToken(button) ?: return null, copy(mine = button)))
            else -> listOf(
                Step(undoToken(mine) ?: return null, none),
                Step(castToken(button) ?: return null, copy(mine = button)),
            )
        }
    }

    private fun castToken(v: Vote) = if (v == Vote.UP) tokens.up else tokens.down
    private fun undoToken(v: Vote) = if (v == Vote.UP) tokens.upUndo else tokens.downUndo
}

/** One song row of a collaborative playlist, by its playlist-entry id. */
data class CollabRow(val setVideoId: String, val contributor: Contributor?, val vote: VoteState?)

object CollabParser {
    /** Every collaborative row in [response] (a playlist page or one of its continuations). */
    fun rows(response: JsonElement): List<CollabRow> {
        val out = ArrayList<CollabRow>()
        fun walk(el: JsonElement?) {
            when (el) {
                is JsonObject -> {
                    val row = el["musicResponsiveListItemRenderer"] as? JsonObject
                    if (row != null) {
                        row(row)?.let(out::add)
                        return
                    }
                    el.values.forEach(::walk)
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(response)
        return out
    }

    /** A row that says who added it or can be voted on; null for any other row. */
    fun row(r: JsonObject): CollabRow? {
        val setVideoId = r.o("playlistItemData").s("playlistSetVideoId") ?: return null
        val contributor = r.o("contributorsAvatars")?.let(::contributor)
        val vote = r.o("engagementBar")?.let(::vote)
        if (contributor == null && vote == null) return null
        return CollabRow(setVideoId, contributor, vote)
    }

    private fun contributor(el: JsonObject): Contributor? {
        val stack = el.o("avatarStackViewModel") ?: return null
        val avatar = stack.a("avatars")?.firstOrNull().o("avatarViewModel") ?: return null
        val url = avatar.o("image").a("sources")?.lastOrNull().s("url")
        val channel = stack.o("rendererContext").o("commandContext").o("onTap").o("innertubeCommand")
            .o("browseEndpoint").s("browseId")
        return Contributor(avatar.s("accessibilityText")?.ifBlank { null }, url, channel)
    }

    private fun vote(el: JsonObject): VoteState? {
        val voting = el.o("engagementBarViewModel").a("actions").orEmpty()
            .firstNotNullOfOrNull { it.o("votingViewModel") } ?: return null
        val up = voting.o("upvoteButton").o("toggleButtonViewModel")
        val down = voting.o("downvoteButton").o("toggleButtonViewModel")
        // What the listener has cast is what the buttons show toggled; the status
        // field's names beyond "unspecified" haven't been seen.
        val mine = when {
            up.b("isToggled") == true -> Vote.UP
            down.b("isToggled") == true -> Vote.DOWN
            else -> Vote.NONE
        }
        val votes = (voting.o("initialState")?.get("votes") as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: 0
        val tokens = VoteTokens(
            up = token(up.o("defaultButtonViewModel")),
            upUndo = token(up.o("toggledButtonViewModel")),
            down = token(down.o("defaultButtonViewModel")),
            downUndo = token(down.o("toggledButtonViewModel")),
        )
        if (tokens.up == null && tokens.down == null) return null
        return VoteState(others = votes - mine.weight, mine = mine, tokens = tokens)
    }

    private fun token(button: JsonObject?): String? =
        button.o("buttonViewModel").o("onTap").o("innertubeCommand").o("feedbackEndpoint").s("feedbackToken")

    private fun JsonElement?.o(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
    private fun JsonElement?.a(key: String): JsonArray? = (this as? JsonObject)?.get(key) as? JsonArray
    private fun JsonElement?.s(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.b(key: String): Boolean? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull
}

/**
 * The collaborative rows seen so far and the votes cast on them. [send] delivers one
 * feedback token and says whether YouTube took it.
 */
class CollabVotes(private val send: suspend (String) -> Boolean) {
    private val _rows = MutableStateFlow<Map<String, CollabRow>>(emptyMap())
    val rows: StateFlow<Map<String, CollabRow>> = _rows.asStateFlow()

    /** Rows with a vote on its way: a second tap waits for the first to land. */
    private val busy = HashSet<String>()

    /** Takes in rows read off a page; a row with a vote on its way keeps its own. */
    fun absorb(more: List<CollabRow>) {
        if (more.isEmpty()) return
        _rows.update { now ->
            now + more.filter { synchronized(busy) { it.setVideoId !in busy } }.associateBy { it.setVideoId }
        }
    }

    /** How a tap went: through, not sent at all, or refused and taken back. */
    enum class Tap { DONE, IGNORED, FAILED }

    /**
     * Taps a row's [button]. The new vote shows at once; if a request fails, the row
     * goes back to the vote that last went through. Ignored for an unknown row, a
     * missing token, or while the row's previous vote is still on its way.
     */
    suspend fun tap(setVideoId: String, button: Vote): Tap {
        val start = _rows.value[setVideoId]?.vote ?: return Tap.IGNORED
        val steps = start.tap(button) ?: return Tap.IGNORED
        if (!synchronized(busy) { busy.add(setVideoId) }) return Tap.IGNORED
        var confirmed = start
        try {
            set(setVideoId, steps.last().after)
            for (step in steps) {
                val ok = try {
                    send(step.token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                if (!ok) {
                    set(setVideoId, confirmed)
                    return Tap.FAILED
                }
                confirmed = step.after
            }
            return Tap.DONE
        } catch (e: CancellationException) {
            set(setVideoId, confirmed)
            throw e
        } finally {
            synchronized(busy) { busy.remove(setVideoId) }
        }
    }

    private fun set(setVideoId: String, vote: VoteState) {
        _rows.update { now -> now[setVideoId]?.let { now + (setVideoId to it.copy(vote = vote)) } ?: now }
    }
}

/**
 * Songs in vote order: highest score first, ties in the order they came. [scoreOf] is
 * null for a song that can't be voted on, which goes after all that can.
 */
fun <T> List<T>.byVotes(scoreOf: (T) -> Int?): List<T> = withIndex()
    .sortedWith(
        compareByDescending<IndexedValue<T>> { scoreOf(it.value) ?: Int.MIN_VALUE }
            .thenBy { it.index },
    )
    .map { it.value }

/** The app's one store of collaborative rows, voting as the signed-in account. */
object CollabStore {
    val votes = CollabVotes { token -> com.music.bitchord.data.YtMusicRepository.collabVote(token).getOrDefault(false) }
}
