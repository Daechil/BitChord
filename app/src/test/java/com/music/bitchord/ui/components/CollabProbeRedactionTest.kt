package com.music.bitchord.ui.components

import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** KO: the collaborative-playlist check copies shape and fixed names, never anyone's words or ids. */
class CollabProbeRedactionTest {
    private val sample = Json.parseToJsonElement(
        """
        {"avatarStackViewModel":{"avatars":[{"avatarViewModel":{"image":{"sources":[{"url":"https://yt3.example/abc"}]},
          "accessibilityText":"Jane Doe"}}],"text":{"content":"KPOP_MIX_2026"}},
         "iconType":"PEOPLE_GROUP","title":"ROAD_TRIP","browseId":"VLPLABCDEF","playlistId":"PLSECRETID",
         "enabled":true,"count":3}
        """,
    )

    @Test
    fun keepsFixedNamesOnly() {
        val out = CollabProbe.skeleton(sample)
        assertTrue(out, out.contains("iconType:PEOPLE_GROUP"))
        assertTrue(out, out.contains("enabled:true"))
        for (secret in listOf("Jane Doe", "yt3.example", "KPOP_MIX_2026", "ROAD_TRIP", "VLPLABCDEF", "PLSECRETID")) {
            assertFalse("$secret leaked: $out", out.contains(secret))
        }
    }
}
