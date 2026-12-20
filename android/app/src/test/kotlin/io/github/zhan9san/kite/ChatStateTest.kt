package io.github.zhan9san.kite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStateTest {
    private val session = SessionSummary(id = "s", title = "T", cwd = "/r/kite", folder = "kite", updated = 0)

    private fun start() = ChatState.from(
        KiteJson.decodeFromString(
            Snapshot.serializer(),
            """{"session":{"id":"s","title":"T","cwd":"/r/kite","folder":"kite","updated":0,"status":"idle","recent":false},
               "items":[{"kind":"user","id":"u1","text":"hi"}],"draft":null,"asks":[],"seq":4,"truncated":false,"extra":1}""",
        ),
    )

    @Test
    fun snapshotIgnoresUnknownFields() {
        val state = start()
        assertEquals(1, state.items.size)
        assertEquals(4L, state.seq)
        assertEquals(session, state.session)
    }

    @Test
    fun eventsBuildTheChat() {
        var state = start()
        state = state.apply(5, eventBody("""{"kind":"status","status":"running"}"""))
        state = state.apply(6, eventBody("""{"kind":"draft","text":""}"""))
        state = state.apply(7, eventBody("""{"kind":"delta","text":"Hel"}"""))
        state = state.apply(8, eventBody("""{"kind":"delta","text":"lo"}"""))
        assertEquals("Hello", state.draft)
        assertTrue(state.running)
        state = state.apply(9, eventBody("""{"kind":"draft","text":null}"""))
        assertNull(state.draft)
        state = state.apply(10, eventBody("""{"kind":"item","item":{"kind":"tool","id":"t","name":"Bash","title":"Bash: ls","detail":"ls","status":"running"}}"""))
        state = state.apply(11, eventBody("""{"kind":"item","item":{"kind":"tool","id":"t","name":"Bash","title":"Bash: ls","detail":"ls","status":"done","output":"a b"}}"""))
        assertEquals(listOf("u1", "t"), state.items.map { it.id })
        assertEquals("done", state.items[1].status)
        assertEquals("a b", state.items[1].output)
    }

    @Test
    fun asksComeAndGo() {
        var state = start()
        state = state.apply(5, eventBody("""{"kind":"ask","ask":{"id":"a","kind":"permission","tool":"Bash","title":"Bash: rm x","detail":"rm x","always":"Always allow Bash(rm:*)"}}"""))
        state = state.apply(6, eventBody("""{"kind":"status","status":"waiting"}"""))
        assertEquals(1, state.asks.size)
        assertEquals("Always allow Bash(rm:*)", state.asks[0].always)
        assertEquals("waiting", state.status)
        state = state.apply(7, eventBody("""{"kind":"ask-done","id":"a"}"""))
        assertTrue(state.asks.isEmpty())
    }

    @Test
    fun oldEventsAreIgnoredAndGapsNoticed() {
        val state = start()
        assertEquals(state, state.apply(4, eventBody("""{"kind":"status","status":"running"}""")))
        val skipped = state.apply(6, eventBody("""{"kind":"status","status":"running"}"""))
        assertTrue(skipped.gap)
        assertEquals(4L, skipped.seq)
        assertFalse(state.apply(5, eventBody("""{"kind":"mystery"}""")).gap)
    }

    @Test
    fun questionAnswersNeedEveryQuestion() {
        val questions = listOf(
            Question("Which?", options = listOf(QuestionOption("A"), QuestionOption("B"))),
            Question("Extras?", multiSelect = true, options = listOf(QuestionOption("X"), QuestionOption("Y"), QuestionOption("Z"))),
        )
        assertNull(questionAnswers(questions, mapOf("Which?" to setOf("A")), emptyMap()))
        assertEquals(
            mapOf("Which?" to "B", "Extras?" to "X, Z"),
            questionAnswers(questions, mapOf("Which?" to setOf("B"), "Extras?" to setOf("Z", "X")), emptyMap()),
        )
        assertEquals(
            mapOf("Which?" to "something else", "Extras?" to "Y, more"),
            questionAnswers(questions, mapOf("Extras?" to setOf("Y")), mapOf("Which?" to " something else ", "Extras?" to "more")),
        )
    }
}
