package com.music.bitchord.data.charts

import com.music.bitchord.data.innertube.InnertubeParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** KO: Samples (FEmusic_immersive, phone client), shaped as the charts probe saw it (trimmed). */
class SamplesParseTest {
    private fun item(id: String, title: String, clip: Boolean) = """
        {"itemSectionRenderer":{"contents":[{"musicImmersiveVideoRenderer":{
          "inlinePlaybackCommand":{"inlinePlaybackCommand":{"watchEndpoint":{"watchEndpoint":{
            "videoId":"$id","playlistId":"RDAToY","startTimeSeconds":38,"endTimeSeconds":67
            ${if (clip) ""","watchEndpointClipConfig":{"clipConfig":{"startTimeMs":"38000","endTimeMs":"67000"}}""" else ""}}}}},
          "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"small"},{"url":"big"}]}}},
          "overlay":{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{"musicSamplesOverlayModel":{"data":{
            "trackMetadataOverlayData":{"trackTitle":"$title","artistName":"Imagine Dragons","onTapCommand":{"innertubeCommand":{
              "commandExecutorCommand":{"commands":[{"browseEndpoint":{"browseId":"MPREb_album"}}]}}}}}}}}}}}}
        }}]}}
    """

    @Test
    fun firstPage() {
        val page = Json.parseToJsonElement(
            """
            {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{
              "contents":[${item("7wtfhZwyrcc", "Believer", clip = true)},${item("7wtfhZwyrcc", "Believer", clip = true)}],
              "continuations":[{"nextContinuationData":{"continuation":"NEXT"}}]}}}}]}}}
            """,
        ).jsonObject
        val parsed = InnertubeParser.parseSamples(page)
        assertEquals("NEXT", parsed.continuation)
        assertEquals(1, parsed.samples.size)
        val sample = parsed.samples.single()
        assertEquals("Believer", sample.title)
        assertEquals("Imagine Dragons", sample.artist)
        assertEquals(38_000L, sample.startMs)
        assertEquals(67_000L, sample.endMs)
        assertEquals("MPREb_album", sample.albumBrowseId)
        assertEquals("big", sample.thumbnailUrl)
    }

    @Test
    fun continuationPageWithSecondsOnly() {
        val page = Json.parseToJsonElement(
            """
            {"continuationContents":{"sectionListContinuation":{"contents":[${item("xpVfcZ0ZcFM", "God's Plan", clip = false)}]}}}
            """,
        ).jsonObject
        val parsed = InnertubeParser.parseSamples(page)
        assertNull(parsed.continuation)
        assertEquals(38_000L, parsed.samples.single().startMs)
        assertEquals(67_000L, parsed.samples.single().endMs)
    }
}
