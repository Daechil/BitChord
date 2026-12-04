package com.music.bitchord.data.collab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Collaborative playlists: rows read the way a collaborative playlist's page gave them
 * (shape from the in-app check, values made up), and the voting rules.
 */
class CollabTest {
    private fun button(icon: String, token: String) =
        """{"buttonViewModel":{"iconName":"$icon","onTap":{"innertubeCommand":{"clickTrackingParams":"x","feedbackEndpoint":{"feedbackToken":"$token"}}},"accessibilityText":"vote","style":"BUTTON_VIEW_MODEL_STYLE_MONO"}}"""

    private fun toggle(dir: String, toggled: Boolean, id: String) =
        """{"toggleButtonViewModel":{"defaultButtonViewModel":${button("OUTLINE_ARROW_SOLID_$dir", "$id-$dir")},"toggledButtonViewModel":${button("ARROW_SOLID_$dir", "$id-$dir-undo")},"isToggled":$toggled,"identifier":"","trackingParams":"t"}}"""

    private fun collabRow(id: String, votes: Int, up: Boolean = false, down: Boolean = false) = """
        {"musicResponsiveListItemRenderer":{
          "flexColumns":[],
          "contributorsAvatars":{"avatarStackViewModel":{
            "avatars":[{"avatarViewModel":{"image":{"sources":[{"url":"https://example.invalid/a-$id"}],"processor":{"borderImageProcessor":{"circular":true}}},"accessibilityText":"Person $id","avatarImageSize":"AVATAR_SIZE_XS"}}],
            "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"UCperson$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_USER_CHANNEL"}}}}}}}}},
          "engagementBar":{"engagementBarViewModel":{"actions":[{"votingViewModel":{
            "upvoteButton":${toggle("UP", up, id)},
            "downvoteButton":${toggle("DOWN", down, id)},
            "initialState":{"votes":$votes,"status":"VOTE_STATUS_UNSPECIFIED","compactVotes":"$votes"},
            "itemId":"item$id","enableOptimisticReordering":true}}]}},
          "playlistItemData":{"playlistSetVideoId":"set$id","videoId":"video$id","voteSortValue":1796294880}
        }}
    """

    private val plainRow = """
        {"musicResponsiveListItemRenderer":{"flexColumns":[],"fixedColumns":[],"playlistItemData":{"playlistSetVideoId":"setPlain","videoId":"videoPlain"}}}
    """

    private fun page(vararg rows: String): JsonObject = Json.parseToJsonElement(
        """{"contents":{"twoColumnBrowseResultsRenderer":{"secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${rows.joinToString(",")}]}}]}}}}}""",
    ).jsonObject

    @Test
    fun readsWhoAddedEachSongAndItsVote() {
        val rows = CollabParser.rows(page(collabRow("1", 0), plainRow, collabRow("2", 3, up = true)))
        assertEquals(listOf("set1", "set2"), rows.map { it.setVideoId })
        val first = rows[0]
        assertEquals(Contributor("Person 1", "https://example.invalid/a-1", "UCperson1"), first.contributor)
        assertEquals(VoteTokens("1-UP", "1-UP-undo", "1-DOWN", "1-DOWN-undo"), first.vote!!.tokens)
        assertEquals(Vote.NONE, first.vote!!.mine)
        assertEquals(0, first.vote!!.score)
        // Upvoted by the listener already: 3 in all, 2 of them others'.
        val second = rows[1].vote!!
        assertEquals(Vote.UP, second.mine)
        assertEquals(2, second.others)
        assertEquals(3, second.score)
    }

    @Test
    fun aPlainRowIsNoCollabRow() {
        assertNull(CollabParser.row(Json.parseToJsonElement(plainRow).jsonObject["musicResponsiveListItemRenderer"]!!.jsonObject))
        assertTrue(CollabParser.rows(page(plainRow)).isEmpty())
    }

    private val tokens = VoteTokens("up", "upUndo", "down", "downUndo")
    private fun state(mine: Vote) = VoteState(others = 2, mine = mine, tokens = tokens)

    @Test
    fun everyTapFromEveryVote() {
        // (vote now, button) -> (tokens sent, vote after, score after); others' votes are 2.
        val cases = listOf(
            Triple(Vote.NONE, Vote.UP, Triple(listOf("up"), Vote.UP, 3)),
            Triple(Vote.NONE, Vote.DOWN, Triple(listOf("down"), Vote.DOWN, 1)),
            Triple(Vote.UP, Vote.UP, Triple(listOf("upUndo"), Vote.NONE, 2)),
            Triple(Vote.UP, Vote.DOWN, Triple(listOf("upUndo", "down"), Vote.DOWN, 1)),
            Triple(Vote.DOWN, Vote.DOWN, Triple(listOf("downUndo"), Vote.NONE, 2)),
            Triple(Vote.DOWN, Vote.UP, Triple(listOf("downUndo", "up"), Vote.UP, 3)),
        )
        for ((now, button, expected) in cases) {
            val steps = state(now).tap(button)!!
            assertEquals("$now + $button", expected.first, steps.map { it.token })
            assertEquals("$now + $button", expected.second, steps.last().after.mine)
            assertEquals("$now + $button", expected.third, steps.last().after.score)
        }
        // A switch passes through no vote at all on its way.
        assertEquals(Vote.NONE, state(Vote.UP).tap(Vote.DOWN)!!.first().after.mine)
    }

    @Test
    fun aMissingTokenSendsNothing() {
        val noUndo = VoteState(0, Vote.UP, tokens.copy(upUndo = null))
        assertNull(noUndo.tap(Vote.UP))
        assertNull(noUndo.tap(Vote.DOWN))
        assertEquals(listOf("down"), noUndo.copy(mine = Vote.NONE).tap(Vote.DOWN)!!.map { it.token })
    }

    private fun store(send: suspend (String) -> Boolean) = CollabVotes(send).apply {
        absorb(listOf(CollabRow("s", null, state(Vote.NONE))))
    }

    @Test
    fun aVoteThatGoesThroughStays() = runBlocking {
        val sent = ArrayList<String>()
        val votes = store { sent += it; true }
        assertEquals(CollabVotes.Tap.DONE, votes.tap("s", Vote.UP))
        assertEquals(listOf("up"), sent)
        assertEquals(Vote.UP, votes.rows.value["s"]!!.vote!!.mine)
        assertEquals(3, votes.rows.value["s"]!!.vote!!.score)
    }

    @Test
    fun aRefusedVoteGoesBack() = runBlocking {
        val votes = store { false }
        assertEquals(CollabVotes.Tap.FAILED, votes.tap("s", Vote.UP))
        assertEquals(state(Vote.NONE), votes.rows.value["s"]!!.vote)
        val throwing = store { error("offline") }
        assertEquals(CollabVotes.Tap.FAILED, throwing.tap("s", Vote.DOWN))
        assertEquals(state(Vote.NONE), throwing.rows.value["s"]!!.vote)
    }

    @Test
    fun aSwitchCutShortKeepsWhatWentThrough() = runBlocking {
        // Up to down: the take-back goes through, the downvote doesn't — no vote at all.
        val votes = CollabVotes { it != "down" }.apply { absorb(listOf(CollabRow("s", null, state(Vote.UP)))) }
        assertEquals(CollabVotes.Tap.FAILED, votes.tap("s", Vote.DOWN))
        assertEquals(Vote.NONE, votes.rows.value["s"]!!.vote!!.mine)
        assertEquals(2, votes.rows.value["s"]!!.vote!!.score)
    }

    @Test
    fun aSecondTapWaitsForTheFirst() = runBlocking {
        val gate = CompletableDeferred<Boolean>()
        val sent = ArrayList<String>()
        val votes = store { sent += it; gate.await() }
        val first = async { votes.tap("s", Vote.UP) }
        yield()
        // Shown at once, before YouTube answers.
        assertEquals(Vote.UP, votes.rows.value["s"]!!.vote!!.mine)
        assertEquals(CollabVotes.Tap.IGNORED, votes.tap("s", Vote.UP))
        // A page reloaded meanwhile doesn't undo the vote on its way.
        votes.absorb(listOf(CollabRow("s", null, state(Vote.NONE))))
        assertEquals(Vote.UP, votes.rows.value["s"]!!.vote!!.mine)
        gate.complete(true)
        assertEquals(CollabVotes.Tap.DONE, first.await())
        assertEquals(listOf("up"), sent)
        assertEquals(Vote.UP, votes.rows.value["s"]!!.vote!!.mine)
    }

    @Test
    fun unknownRowsAreLeftAlone() = runBlocking {
        val votes = store { true }
        assertEquals(CollabVotes.Tap.IGNORED, votes.tap("other", Vote.UP))
    }

    @Test
    fun voteOrderIsScoreThenPlace() {
        val scores = mapOf("a" to 0, "b" to 2, "c" to 0, "d" to -1, "e" to 2)
        val order = listOf("a", "b", "c", "x", "d", "e").byVotes { scores[it] }
        assertEquals(listOf("b", "e", "a", "c", "d", "x"), order)
    }
}
