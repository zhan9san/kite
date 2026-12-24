package io.github.zhan9san.kite

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The daemon's frames and bodies. See docs/design.md, "Protocol". */
val KiteJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

const val PROTOCOL_VERSION = 1

@Serializable
data class Frame(
    val v: Int = PROTOCOL_VERSION,
    val type: String,
    val id: String? = null,
    val session: String? = null,
    val seq: Long? = null,
    val body: JsonElement? = null,
)

/** A picture in a chat; its bytes are fetched with `picture`. [size] is in bytes. */
@Serializable
data class Picture(val id: String, val type: String = "", val size: Long)

@Serializable
data class PicturePiece(val size: Long, val data: String)

/** One entry in a chat. `kind` is user, text, tool or notice. */
@Serializable
data class Item(
    val kind: String,
    val id: String,
    val text: String? = null,
    val name: String? = null,
    val title: String? = null,
    val detail: String? = null,
    val status: String? = null,
    val output: String? = null,
    val level: String? = null,
    /** Claude's own words for a tool call, such as "Show working tree status"; older daemons leave it out. */
    val description: String? = null,
    val pictures: List<Picture> = emptyList(),
) {
    /** A tool call without a result yet. */
    val running get() = kind == "tool" && status != "done" && status != "error"
}

@Serializable
data class QuestionOption(val label: String, val description: String = "")

@Serializable
data class Question(
    val question: String,
    val header: String = "",
    val multiSelect: Boolean = false,
    val options: List<QuestionOption> = emptyList(),
)

/** Something Claude Code is waiting on you for: an approval or questions. */
@Serializable
data class Ask(
    val id: String,
    val kind: String,
    val tool: String,
    val title: String,
    val detail: String = "",
    val reason: String? = null,
    val always: String? = null,
    val questions: List<Question>? = null,
)

@Serializable
data class SessionSummary(
    val id: String,
    val title: String,
    val cwd: String,
    val folder: String,
    val updated: Long,
    val branch: String? = null,
    val status: String = "idle",
    val recent: Boolean = false,
)

@Serializable
data class Snapshot(
    val session: SessionSummary,
    val items: List<Item>,
    val draft: String? = null,
    val asks: List<Ask> = emptyList(),
    val seq: Long,
    val model: String? = null,
    val mode: String? = null,
    val truncated: Boolean = false,
)

@Serializable
data class SeqEvent(val seq: Long, val body: JsonObject)

@Serializable
data class OpenResult(val snapshot: Snapshot? = null, val replay: List<SeqEvent>? = null)

@Serializable
data class Folder(val name: String, val path: String, val git: Boolean = false)

@Serializable
data class FolderList(val path: String, val dirs: List<Folder>, val recent: List<String> = emptyList())

/** [mac] is the computer's name. Older daemons send no [hostId]. */
@Serializable
data class Hello(
    val mac: String,
    val hostId: String? = null,
    val version: String,
    val protocol: Int = 1,
    val root: String,
    val device: String,
)

@Serializable
data class PairResult(val address: String, val mac: String, val hostId: String? = null, val device: String)

@Serializable
data class NewResult(val session: String)

/** A `kite://pair?addr=…&code=…&mac=…` link from `kite pair`. */
data class PairLink(val address: String, val code: String, val mac: String) {
    companion object {
        fun parse(text: String): PairLink? {
            val trimmed = text.trim()
            val prefix = "kite://pair?"
            if (!trimmed.startsWith(prefix)) return null
            val params = trimmed.removePrefix(prefix).split("&").mapNotNull { part ->
                val equals = part.indexOf('=')
                if (equals <= 0) null else part.substring(0, equals) to java.net.URLDecoder.decode(part.substring(equals + 1), "UTF-8")
            }.toMap()
            val address = params["addr"]?.takeIf { it.startsWith("tc") } ?: return null
            val code = params["code"]?.takeIf { it.isNotBlank() } ?: return null
            return PairLink(address, code, params["mac"].orEmpty().ifBlank { "Mac" })
        }
    }
}

inline fun <reified T> JsonElement.decode(): T = KiteJson.decodeFromJsonElement(this)

/** A string field; null when missing, JSON null, or not a primitive. */
fun JsonObject.string(key: String): String? =
    this[key]?.takeIf { it !is JsonNull }?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

fun JsonElement.objectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
