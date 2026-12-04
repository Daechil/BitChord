package com.music.bitchord.ui.components

// KO: a one-off check of how YouTube Music describes collaborative playlists, for building
// them into Griffin. It reads the listener's own playlist pages and copies only their
// shape: which renderer and key names appear, menu icons and labels. Never a playlist's
// name, id, a song or a person.

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

object CollabProbe {
    /** Key names that may be about sharing a playlist with others. */
    private val HINT = Regex("(?i)collab|invite|contributor|facepile|avatarstack|owner|editable|privacy|share|addedby|byline")

    /** Of those, the ones most likely to be the collaborative part itself. */
    private val STRONG = Regex("(?i)collab|invite|contributor|facepile|avatarstack|addedby")

    /** Keys whose string values are fixed names (enums, icons), never someone's words. */
    private val ENUM_KEYS = setOf("iconType", "iconName", "pageType", "privacyStatus", "sharePanelType", "musicVideoType")

    private const val LIMIT = 40

    /** The report, built from the account's own playlists; [progress] is told how far it is. */
    suspend fun run(progress: (Int, Int) -> Unit): String = withContext(Dispatchers.IO) {
        if (Innertube.cookie == null) return@withContext "not signed in"
        val playlists = YtMusicRepository.allLibraryPlaylists().getOrThrow()
            .mapNotNull { item -> item.browseId?.let { it to item.title } }
            .filter { (id, _) -> id.startsWith("VL") && id != "VLLM" && id != "VLSE" }
            .take(LIMIT)
        val out = StringBuilder("Griffin collab check · ${playlists.size} playlists\n")
        val keyCounts = HashMap<String, Int>()
        val pages = ArrayList<String>()
        var detailPage: JsonObject? = null
        var detailId: String? = null
        playlists.forEachIndexed { n, (id, title) ->
            progress(n + 1, playlists.size)
            val page = runCatching { Innertube.browse(id) }.getOrNull()
            if (page == null) {
                pages += "#${n + 1}: failed"
                return@forEachIndexed
            }
            val hints = sortedSetOf<String>()
            val enums = sortedSetOf<String>()
            val labels = sortedSetOf<String>()
            val rowKeys = sortedSetOf<String>()
            walk(page, "", title, hints, enums, labels, rowKeys)
            if (detailPage == null && "contributorsAvatars" in rowKeys) {
                detailPage = page
                detailId = id
            }
            hints.forEach { keyCounts[it.substringAfterLast('.')] = (keyCounts[it.substringAfterLast('.')] ?: 0) + 1 }
            val header = page.o("header")?.keys?.firstOrNull()
                ?: page.o("contents").o("twoColumnBrowseResultsRenderer")?.let { "twoColumn" }
                ?: "-"
            pages += buildString {
                append("#${n + 1}: header=$header")
                // The likeliest first, so the cut keeps them: sharing is on every row.
                val ranked = hints.sortedBy { if (STRONG.containsMatchIn(it.substringAfterLast('.'))) 0 else 1 }
                if (hints.isNotEmpty()) append("\n  hints: ${ranked.filter { STRONG.containsMatchIn(it.substringAfterLast('.')) }.joinToString(" | ").ifEmpty { "-" }}")
                if (enums.isNotEmpty()) append("\n  enums: ${enums.joinToString(", ")}")
                if (labels.isNotEmpty()) append("\n  menu: ${labels.joinToString(", ")}")
                if (rowKeys.isNotEmpty()) append("\n  row keys: ${rowKeys.joinToString(",")}")
            }
        }
        // The parts that matter, in detail, from one collaborative playlist (rows with
        // contributors) — shape only: every string not a fixed name becomes <text n>.
        detailPage?.let { page ->
            out.append("## detail\n")
            fun dump(label: String, el: JsonElement?) {
                if (el != null) out.append("$label: ").append(skeleton(el, 0)).append('\n')
            }
            val edit = findFirst(page, "musicPlaylistEditHeaderRenderer")
            dump("collaborationSettingsCommand", (edit as? JsonObject)?.get("collaborationSettingsCommand"))
            dump("collaborationSettingsDisabled", (edit as? JsonObject)?.get("collaborationSettingsDisabled"))
            dump("facepile", findFirst(page, "facepile"))
            val row = findFirst(page, "contributorsAvatars")?.let { findParentRow(page) }
            dump("row.contributorsAvatars", (row as? JsonObject)?.get("contributorsAvatars"))
            dump("row.engagementBar", (row as? JsonObject)?.get("engagementBar"))
            dump("row.playlistItemData", (row as? JsonObject)?.get("playlistItemData"))
            val mutations = (page["frameworkUpdates"] as? JsonObject)?.get("entityBatchUpdate")
                .let { (it as? JsonObject)?.get("mutations") as? JsonArray }.orEmpty()
            mutations.filter { m -> ((m as? JsonObject)?.get("payload") as? JsonObject)?.keys?.any { STRONG.containsMatchIn(it) || it.contains("laylist") } == true }
                .take(4)
                .forEach { dump("mutation", (it as JsonObject)["payload"]) }
        }
        detailPage?.let { page ->
            // What Griffin itself reads off this page: counts only.
            val rows = com.music.bitchord.data.collab.CollabParser.rows(page)
            val votes = rows.mapNotNull { it.vote }
            out.append("## parse check\n")
            out.append("rows ${rows.size}, with contributor ${rows.count { it.contributor != null }}, named ${rows.count { it.contributor?.name != null }}, with picture ${rows.count { it.contributor?.avatarUrl != null }}, with channel ${rows.count { it.contributor?.channelId != null }}\n")
            out.append("votes ${votes.size}, all four tokens ${votes.count { v -> listOf(v.tokens.up, v.tokens.upUndo, v.tokens.down, v.tokens.downUndo).all { it != null } }}, mine ${votes.groupingBy { it.mine }.eachCount()}, scores ${votes.map { it.score }.sorted()}\n")
            out.append("people ${rows.mapNotNull { it.contributor?.channelId }.distinct().size}\n")
            // Step 2: the collaboration settings window, read the way its button would
            // open it — shape only. Asked of the playlist that is collaborative already.
            val command = (findFirst(page, "musicPlaylistEditHeaderRenderer") as? JsonObject)?.get("collaborationSettingsCommand")
            val params = (findFirst(command, "showEngagementPanelEndpoint") as? JsonObject)?.get("params")
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
            out.append("## panel (params ${if (params != null) "found" else "missing"})\n")
            if (params != null && detailId != null) {
                val asks = listOf<Pair<String, suspend () -> JsonObject>>(
                    "get_panel" to { Innertube.koCheckPost("get_panel") { put("params", params) } },
                    "browse+params" to { Innertube.koCheckPost("browse") { put("browseId", detailId!!); put("params", params) } },
                )
                for ((name, ask) in asks) {
                    val r = runCatching { ask() }
                    out.append("$name: ").append(
                        r.fold(
                            { skeleton(it).take(4000) },
                            { e -> "error ${Regex("\\b(\\d{3})\\b").find(e.message.orEmpty())?.value ?: e.javaClass.simpleName}" },
                        ),
                    ).append('\n')
                }
            }
        }
        out.append("hint keys: ").append(keyCounts.entries.sortedByDescending { it.value }.joinToString { "${it.key}×${it.value}" }).append('\n')
        pages.forEach { out.append(it).append('\n') }
        out.toString()
    }

    private fun JsonObject?.o(key: String) = this?.get(key) as? JsonObject

    /** Fixed names (ICON_NAME, MUSIC_PAGE_TYPE_…): kept. Everything else a person could have written: not. */
    private val ENUM_VALUE = Regex("[A-Z][A-Z0-9_]{2,60}")

    /**
     * Keys whose values are fixed names. Only these keep their value: an all-caps
     * playlist title or name would otherwise pass for one.
     */
    private val ENUM_KEY = Regex("(?i)(type|icon|iconname|style|status|state|size|action|position|mode|privacy|shape|variant|alignment)$")

    /** Keys whose values are a playlist's, a video's or a person's id, or a link: always hidden. */
    private val ID_KEY = Regex("(?i)id$|ids$|url|token|params|key$|entity|tracking|signature|serialized")

    /** [el] with its structure and fixed names, and no text, id or link of anyone's. */
    internal fun skeleton(el: JsonElement, depth: Int = 0, key: String = ""): String = when {
        depth > 14 -> "…"
        el is JsonObject -> el.entries.joinToString(",", "{", "}") { (k, v) ->
            if (k == "clickTrackingParams" || k == "loggingDirectives" || k == "trackingParams") "$k:-"
            else "$k:${skeleton(v, depth + 1, k)}"
        }
        el is JsonArray -> if (el.isEmpty()) "[]" else
            "[${el.size}x " + el.take(2).joinToString(" | ") { skeleton(it, depth + 1, key) } + "]"
        el is JsonPrimitive && el.isString -> {
            val v = el.content
            if (ENUM_KEY.containsMatchIn(key) && !ID_KEY.containsMatchIn(key) && ENUM_VALUE.matches(v)) v else "<text ${v.length}>"
        }
        else -> el.toString()
    }

    private fun findFirst(el: JsonElement?, key: String): JsonElement? = when (el) {
        is JsonObject -> el[key] ?: el.values.firstNotNullOfOrNull { findFirst(it, key) }
        is JsonArray -> el.firstNotNullOfOrNull { findFirst(it, key) }
        else -> null
    }

    /** The first song row that carries contributors. */
    private fun findParentRow(el: JsonElement?): JsonObject? = when (el) {
        is JsonObject -> (el["musicResponsiveListItemRenderer"] as? JsonObject)?.takeIf { "contributorsAvatars" in it }
            ?: el.values.firstNotNullOfOrNull { findParentRow(it) }
        is JsonArray -> el.firstNotNullOfOrNull { findParentRow(it) }
        else -> null
    }

    private fun walk(
        el: JsonElement,
        path: String,
        title: String,
        hints: MutableSet<String>,
        enums: MutableSet<String>,
        labels: MutableSet<String>,
        rowKeys: MutableSet<String>,
    ) {
        when (el) {
            is JsonObject -> {
                // A song row's own fields, to see whether it says who added it.
                (el["musicResponsiveListItemRenderer"] as? JsonObject)?.let { rowKeys += it.keys }
                // Menu entries' labels are the app's own words; drop any that quotes the title.
                for (menu in listOf("menuNavigationItemRenderer", "menuServiceItemRenderer", "toggleMenuServiceItemRenderer")) {
                    (el[menu] as? JsonObject)?.let { item ->
                        val text = runs(item["text"] as? JsonObject) ?: runs(item["defaultText"] as? JsonObject)
                        if (text != null && text.length <= 40 && (title.isBlank() || !text.contains(title, ignoreCase = true))) labels += text
                    }
                }
                el.forEach { (key, value) ->
                    val here = if (path.isEmpty()) key else "$path.$key"
                    if (HINT.containsMatchIn(key)) hints += here.replace(Regex("\\[\\d+]"), "[]").takeLast(120)
                    if (key in ENUM_KEYS) (value as? JsonPrimitive)?.contentOrNull?.let { enums += "$key=$it" }
                    walk(value, here, title, hints, enums, labels, rowKeys)
                }
            }
            is JsonArray -> el.forEachIndexed { i, v -> walk(v, "$path[$i]", title, hints, enums, labels, rowKeys) }
            else -> Unit
        }
    }

    private fun runs(text: JsonObject?): String? =
        (text?.get("runs") as? JsonArray)?.joinToString("") { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty() }
            ?: (text?.get("simpleText") as? JsonPrimitive)?.contentOrNull
}

/** The settings row that runs the check and copies its report. */
@Composable
fun CollabProbeRow(title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    val checking = stringResource(R.string.ko_collab_probe_running)
    val copied = stringResource(R.string.ko_collab_probe_copied)
    val failed = stringResource(R.string.ko_collab_probe_failed)
    val signedOut = stringResource(R.string.ko_collab_probe_signed_out)
    com.music.bitchord.ui.screens.SettingsRow(
        icon = com.music.bitchord.ui.icons.SfIcons.Groups,
        title = title,
        subtitle = status ?: stringResource(R.string.ko_collab_probe_subtitle),
        enabled = !running,
        onClick = {
            running = true
            scope.launch {
                val report = runCatching {
                    CollabProbe.run { n, total -> status = checking.format(n, total) }
                }
                status = report.fold(
                    onSuccess = { text ->
                        if (text == "not signed in") {
                            signedOut
                        } else {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Griffin collab check", text))
                            copied
                        }
                    },
                    onFailure = { failed },
                )
                running = false
            }
        },
    )
}
