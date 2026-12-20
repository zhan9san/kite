package io.github.zhan9san.kite

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/** What the chat screen shows for one session. Immutable; [apply] returns the next state. */
data class ChatState(
    val session: SessionSummary,
    val items: List<Item> = emptyList(),
    val draft: String? = null,
    val asks: List<Ask> = emptyList(),
    val status: String = session.status,
    val seq: Long = 0,
    val model: String? = null,
    val mode: String? = null,
    val truncated: Boolean = false,
    /** Set when an event was missed, so the screen reopens the session. */
    val gap: Boolean = false,
) {
    companion object {
        fun from(snapshot: Snapshot) = ChatState(
            session = snapshot.session,
            items = snapshot.items,
            draft = snapshot.draft,
            asks = snapshot.asks,
            status = snapshot.session.status,
            seq = snapshot.seq,
            model = snapshot.model,
            mode = snapshot.mode,
            truncated = snapshot.truncated,
        )
    }

    /** Applies one event. Old or repeated events are ignored; a skipped one sets [gap]. */
    fun apply(seq: Long, body: JsonObject): ChatState {
        if (seq <= this.seq) return this
        if (seq > this.seq + 1) return copy(gap = true)
        val next = copy(seq = seq)
        return when (body.string("kind")) {
            "item" -> {
                val item = body["item"]?.decode<Item>() ?: return next
                val at = items.indexOfFirst { it.id == item.id }
                next.copy(items = if (at < 0) items + item else items.toMutableList().also { it[at] = item })
            }
            "draft" -> next.copy(draft = body.string("text"))
            "delta" -> next.copy(draft = (draft ?: "") + body.string("text").orEmpty())
            "status" -> next.copy(status = body.string("status") ?: status)
            "ask" -> {
                val ask = body["ask"]?.decode<Ask>() ?: return next
                next.copy(asks = asks.filter { it.id != ask.id } + ask)
            }
            "ask-done" -> next.copy(asks = asks.filter { it.id != body.string("id") })
            "meta" -> next.copy(model = body.string("model") ?: model, mode = body.string("mode") ?: mode)
            "turn" -> {
                val ok = body["ok"]?.jsonPrimitive?.booleanOrNull ?: true
                if (ok) next else next.copy(draft = null)
            }
            else -> next
        }
    }

    val running: Boolean get() = status == "running" || status == "waiting"
}

/** Answers for a question card: question text → chosen labels joined by ", ", or the typed answer. */
fun questionAnswers(questions: List<Question>, chosen: Map<String, Set<String>>, typed: Map<String, String>): Map<String, String>? {
    val answers = mutableMapOf<String, String>()
    for (q in questions) {
        val other = typed[q.question]?.trim().orEmpty()
        val labels = q.options.map { it.label }.filter { it in chosen[q.question].orEmpty() }
        val answer = when {
            other.isNotEmpty() && labels.isEmpty() -> other
            other.isNotEmpty() -> (labels + other).joinToString(", ")
            labels.isNotEmpty() -> labels.joinToString(", ")
            else -> return null
        }
        answers[q.question] = answer
    }
    return answers
}
