package com.music.bitchord.data.charts

import com.music.bitchord.data.innertube.InnertubeParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** KO: the charts page, shaped as YouTube Music sent it in the charts probe (trimmed). */
class ChartsParseTest {
    private val page = Json.parseToJsonElement(
        """
        {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
          {"musicShelfRenderer":{"subheaders":[{"musicSideAlignedItemRenderer":{"startItems":[{"musicSortFilterButtonRenderer":{
            "title":{"runs":[{"text":"한국"}]},
            "menu":{"musicMultiSelectMenuRenderer":{"options":[
              {"musicMultiSelectMenuItemRenderer":{"title":{"runs":[{"text":"미국"}]},"formItemEntityKey":"k%3DUS"}},
              {"musicMultiSelectMenuItemRenderer":{"title":{"runs":[{"text":"한국"}]},"formItemEntityKey":"k%3DKR"}}
            ]}}}}]}}]}},
          {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"인기 앨범"}]}}},
            "contents":[{"musicResponsiveListItemRenderer":{
              "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Album A"}]}}},
                             {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist"}]}}}],
              "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_1"}},
              "customIndexColumn":{"musicCustomIndexColumnRenderer":{"text":{"runs":[{"text":"1"}]}}}}}]}}
        ]}}}}]}},
        "frameworkUpdates":{"entityBatchUpdate":{"mutations":[
          {"entityKey":"k=US","payload":{"musicFormBooleanChoice":{"opaqueToken":"US","selected":false}}},
          {"entityKey":"k=KR","payload":{"musicFormBooleanChoice":{"opaqueToken":"KR","selected":true}}}
        ]}}}
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `countries keep their codes and the menu's names`() {
        val countries = InnertubeParser.parseChartCountries(page)
        assertEquals(listOf("US" to "미국", "KR" to "한국"), countries.map { it.code to it.name })
        assertEquals("KR", countries.single { it.selected }.code)
    }

    @Test
    fun `a ranked album row is kept, with its place`() {
        val shelf = InnertubeParser.parseChartShelves(page).single()
        assertEquals("인기 앨범", shelf.title)
        val album = shelf.items.single()
        assertEquals("MPREb_1", album.browseId)
        assertEquals("#1 · Artist", album.subtitle)
    }
}
