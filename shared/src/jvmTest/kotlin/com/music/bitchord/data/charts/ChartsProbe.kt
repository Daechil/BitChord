package com.music.bitchord.data.charts

import com.music.bitchord.data.innertube.Innertube
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test

/**
 * KO: what YouTube Music's charts and podcast pages look like, for the "Lyrics
 * match check" workflow (`charts`). Anonymous requests for public pages only:
 * the report lists renderers, shelf titles and the first rows' public titles.
 * Entries: "@ko-KR" asks as a Korean phone; a two-letter code (KR, US, ZZ) asks
 * for that country's charts; "browse:<id>" any other public browse page.
 */
class ChartsProbe {
    private val out = StringBuilder("# Charts and podcasts probe\n\n")

    @Test
    fun probe() {
        val all = System.getenv("LIVE_CHARTS")?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (all.isEmpty()) return
        all.firstOrNull { it.startsWith("@") }?.removePrefix("@")?.let { tag -> Innertube.appLanguage = { tag } }
        out.append("locale: ${Innertube.currentLocaleTag}\n\n")
        runBlocking(Dispatchers.IO) {
            // Samples as the app reads them: two pages, the second by its continuation.
            if ("samples-locales" in all) {
                // Which of language and region Samples turns away: the same ask under each.
                for (tag in listOf("en-US", "ko-KR", "en-KR", "ko-US", "ja-JP", "en-GB")) {
                    Innertube.appLanguage = { tag }
                    val r = runCatching { Innertube.browseMobile("FEmusic_immersive", sendVisitor = false) }
                    out.append("$tag (hl=${Innertube.currentLanguage} gl=${Innertube.currentRegion}): ").append(
                        r.fold(
                            { "${com.music.bitchord.data.innertube.InnertubeParser.parseSamples(it).samples.size} samples" },
                            { "error ${Regex("invalid: (\\d{3}[^.]*)").find(it.message.orEmpty())?.groupValues?.get(1)}" },
                        ),
                    ).append('\n')
                }
                out.append('\n')
            }
            if ("samples-visitor" in all) {
                // As a phone with a visitor id: with it sent, without it, and the app's own path.
                out.append("visitor minted: ${Innertube.ensureVisitorData() != null}\n")
                for (visitor in listOf(true, false)) {
                    val r = runCatching { Innertube.browseMobile("FEmusic_immersive", sendVisitor = visitor) }
                    out.append("raw visitor=$visitor: ").append(
                        r.fold(
                            { "${com.music.bitchord.data.innertube.InnertubeParser.parseSamples(it).samples.size} samples" },
                            { "error ${it.javaClass.simpleName} ${Regex("invalid: (\\d{3}[^.]*)").find(it.message.orEmpty())?.groupValues?.get(1)}" },
                        ),
                    ).append('\n')
                }
                val app = com.music.bitchord.data.YtMusicRepository.samples()
                out.append("app path: ${app.fold({ "${it.samples.size} samples" }, { "error ${it.javaClass.simpleName}" })}\n\n")
            }
            if ("samples" in all) {
                var token: String? = null
                repeat(3) { page ->
                    if (page > 0 && token == null) return@repeat
                    val raw = runCatching {
                        token?.let { Innertube.browseMobileContinuation(it) } ?: Innertube.browseMobile("FEmusic_immersive")
                    }
                    raw.onFailure { out.append("samples page $page: error ${it.javaClass.simpleName} ${it.message?.take(200)}\n\n") }
                    val body = raw.getOrNull() ?: return@repeat
                    val parsed = com.music.bitchord.data.innertube.InnertubeParser.parseSamples(body)
                    out.append("## samples page $page: top keys ${body.keys}, ${parsed.samples.size} samples, next=${parsed.continuation != null}\n")
                    parsed.samples.forEach { out.append("- ${it.title} / ${it.artist} ${it.startMs}-${it.endMs} album=${it.albumBrowseId != null} thumb=${it.thumbnailUrl?.take(60)}\n") }
                    out.append('\n')
                    token = parsed.continuation
                }
            }
            for (entry in all.filterNot { it.startsWith("@") || it.startsWith("samples") }) {
                val result = runCatching {
                    when {
                        entry.startsWith("browse:") -> Innertube.browse(entry.removePrefix("browse:"))
                        // The phone app's own pages (Samples lives only there).
                        entry.startsWith("mobile:") -> Innertube.browseMobile(entry.removePrefix("mobile:"))
                        // One item in full, and how the page continues.
                        entry.startsWith("full:") -> Innertube.browseMobile(entry.removePrefix("full:")).also { r ->
                            val first = r.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull().obj()
                                .o("tabRenderer").o("content").o("sectionListRenderer")
                            out.append("## first item of ${entry}\n\n```\n${shortJson(first.a("contents")?.firstOrNull() ?: JsonObject(emptyMap()), 12000)}\n```\n\n")
                            out.append("continuations: ${shortJson(first.a("continuations") ?: JsonArray(emptyList()), 600)}\n\n")
                        }
                        else -> Innertube.browseWithForm("FEmusic_charts", listOf(entry))
                    }
                }
                out.append("## $entry\n\n")
                result.fold({ describe(it) }, { out.append("error: ${it.javaClass.simpleName} ${it.message?.take(200)}\n\n") })
            }
        }
        val text = out.toString()
        System.getenv("LIVE_LYRICS_REPORT")?.let { File(it).writeText(text) }
        println(text)
    }

    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonObject?.o(key: String) = this?.get(key) as? JsonObject
    private fun JsonObject?.a(key: String) = this?.get(key) as? JsonArray
    private fun JsonObject?.runs(): String =
        this.a("runs")?.joinToString("") { (it.obj()?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty() }
            ?: (this?.get("simpleText") as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun describe(response: JsonObject) {
        out.append("top keys: ${response.keys}\n\n")
        val tabs = response.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs")
        out.append("tabs: ${tabs?.size}\n\n")
        val header = response.o("header")
        if (header != null) out.append("header: ${header.keys} ${shortJson(header, 300)}\n\n")
        val sections = tabs?.firstOrNull().obj().o("tabRenderer").o("content").o("sectionListRenderer")
        sections?.keys?.let { out.append("sectionList keys: $it\n\n") }
        sections.a("header")?.let { out.append("sectionList header: ${shortJson(it, 400)}\n\n") }
        sections.o("header")?.let { out.append("sectionList header: ${shortJson(it, 1500)}\n\n") }
        sections.a("contents")?.forEachIndexed { i, el ->
            val section = el.obj() ?: return@forEachIndexed
            val kind = section.keys.firstOrNull()
            val body = section.o(kind ?: "")
            val title = body.o("header").o("musicCarouselShelfBasicHeaderRenderer").o("title").runs()
                .ifBlank { body.o("title").runs() }
            val items = body.a("contents").orEmpty()
            out.append("### $i. $kind — \"$title\" (${items.size} rows)\n\n")
            if (kind != null && kind !in setOf("musicCarouselShelfRenderer", "musicShelfRenderer")) {
                out.append("```\n${shortJson(body ?: section, 2500)}\n```\n\n")
            }
            body.o("header")?.let { out.append("header keys: ${it.keys}\n\n") }
            items.take(3).forEach { item -> out.append("- ${row(item.obj())}\n") }
            if (items.isNotEmpty()) out.append("\n")
        }
        // What the app would show: the Home parser's shelves.
        val parsed = runCatching { com.music.bitchord.data.innertube.InnertubeParser.parseHome(response) }
        out.append("parseHome: ${parsed.exceptionOrNull()?.message ?: ""}\n\n")
        parsed.getOrNull()?.forEach { shelf ->
            out.append("- \"${shelf.title}\" (${shelf.subtitle}) ${shelf.items.size} rows, ${shelf.layout}, " +
                "first: ${shelf.items.take(2).joinToString { "${it.title.take(40)} [${it.videoId ?: it.browseId}]" }}\n")
        }
        out.append("\n")
        val P = com.music.bitchord.data.innertube.InnertubeParser
        P.parseChartShelves(response).forEach { shelf ->
            out.append("- chart \"${shelf.title}\" ${shelf.items.size}: ${shelf.items.take(3).joinToString { "${it.title.take(30)} (${it.subtitle.take(30)})" }}\n")
        }
        P.parseChartCountries(response).let { c -> out.append("countries ${c.size}: ${c.take(6)}\n") }
        P.parsePodcastShelves(response).forEach { shelf ->
            out.append("- podcast \"${shelf.title}\" ${shelf.items.size}: ${shelf.items.take(2).joinToString { "${it.item.title.take(30)} p=${it.progress}" }}\n")
        }
        out.append("\n")
        // The country choices: framework mutations carry each one's token and whether it is picked.
        val mutations = response.o("frameworkUpdates").o("entityBatchUpdate").a("mutations").orEmpty()
        out.append("mutations: ${mutations.size}\n\n")
        mutations.take(80).forEach { m ->
            val choice = m.obj().o("payload").o("musicFormBooleanChoice")
            if (choice != null) out.append("- token=${choice["opaqueToken"]} selected=${choice["selected"]} key=${m.obj()?.get("entityKey")?.toString()?.take(30)}\n")
            else out.append("- other: ${m.obj().o("payload")?.keys}\n")
        }
        out.append("\n")
        // Anything shaped like a selector: chips or the country menu.
        findKeys(response, Regex("(?i)(multiSelect|dropdown|chipCloud|selectedValues|formData|sortFilter)"), "$", 0)
    }

    private fun row(item: JsonObject?): String {
        if (item == null) return "?"
        val kind = item.keys.firstOrNull().orEmpty()
        val r = item.o(kind)
        val title = r.o("title").runs().ifBlank {
            r.a("flexColumns")?.firstOrNull().obj().o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        }
        val subtitle = r.o("subtitle").runs().ifBlank {
            r.a("flexColumns")?.drop(1)?.joinToString(" / ") {
                it.obj().o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
            }.orEmpty()
        }
        val nav = r.o("navigationEndpoint")
        val target = nav.o("browseEndpoint")?.get("browseId")?.toString()
            ?: nav.o("watchEndpoint")?.let { "watch ${it["videoId"]} ${it["playlistId"] ?: ""}" }
            ?: r.o("playlistItemData")?.let { "item ${it["videoId"]}" }
            ?: r.o("overlay")?.let { "overlay" }
        val rank = r.o("customIndexColumn").o("musicCustomIndexColumnRenderer").o("text").runs()
        val keys = r?.keys?.joinToString(",")
        return "$kind rank=$rank title=\"${title.take(60)}\" sub=\"${subtitle.take(80)}\" target=$target keys=[$keys]"
    }

    private var found = 0

    private fun findKeys(el: JsonElement, pattern: Regex, path: String, depth: Int) {
        if (depth > 40 || found > 12) return
        when (el) {
            is JsonObject -> el.forEach { (k, v) ->
                if (pattern.containsMatchIn(k)) {
                    found++
                    out.append("found $path.$k:\n```\n${shortJson(v, 1500)}\n```\n\n")
                    menuTitles(v)
                } else findKeys(v, pattern, "$path.$k", depth + 1)
            }
            is JsonArray -> el.forEachIndexed { i, v -> findKeys(v, pattern, "$path[$i]", depth + 1) }
            else -> Unit
        }
    }

    /** Every option title in a menu, with its entity key, in full. */
    private fun menuTitles(el: JsonElement) {
        when (el) {
            is JsonObject -> {
                el.o("musicMultiSelectMenuItemRenderer")?.let { item ->
                    out.append("  option \"${item.o("title").runs()}\" key=${item["formItemEntityKey"]?.toString()?.take(30)}\n")
                }
                el.values.forEach(::menuTitles)
            }
            is JsonArray -> el.forEach(::menuTitles)
            else -> Unit
        }
    }

    // Tracking params and thumbnails are noise.
    private fun strip(el: JsonElement): JsonElement = when (el) {
        is JsonObject -> JsonObject(el.filterKeys { it != "trackingParams" && it != "thumbnail" && it != "thumbnails" && it != "accessibilityData" && it != "loggingContext" }
            .mapValues { strip(it.value) })
        is JsonArray -> JsonArray(el.map(::strip))
        else -> el
    }

    private fun shortJson(el: JsonElement, max: Int) = strip(el).toString().take(max)
}
