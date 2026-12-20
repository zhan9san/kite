package io.github.zhan9san.kite

import io.tailcat.NodePrivateKey
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The app's connection code against a real daemon over Tailcat, on the JVM.
 * Skipped unless -Pkite.pairLink is set; the daemon's root needs a "demo"
 * folder whose settings ask before `printf`, so the approval reaches the test.
 */
class LiveDaemonTest {
    @Test
    fun pairsStartsASessionAndAnswersAnApproval() = runBlocking {
        val text = System.getProperty("kite.pairLink").orEmpty()
        assumeTrue("set -Pkite.pairLink to run", text.isNotBlank())
        val key = NodePrivateKey.generate()
        val paired = pairWithMac(PairLink.parse(text)!!, key, "JVM test")
        println("paired as ${paired.device} with ${paired.mac}")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = Link(scope)
        val frames = Collections.synchronizedList(mutableListOf<Frame>())
        scope.launch { link.frames.collect { frames.add(it) } }
        try {
            link.start(paired.address, key)
            withTimeout(90_000) { link.state.first { it == Link.State.Connected } }
            val hello = link.call("hello")!!.decode<Hello>()
            println("hello from ${hello.mac}, root ${hello.root}")
            assertTrue(link.call("folders", buildJsonObject { put("path", "") })!!.decode<FolderList>().dirs.any { it.name == "demo" })

            val prompt = "Run exactly this shell command with the Bash tool: printf kite-jvm-ok\nThen reply with only its output."
            val session = link.call("new", buildJsonObject {
                put("folder", "demo")
                put("text", prompt)
            })!!.decode<NewResult>().session
            var state = ChatState.from(link.call("open", buildJsonObject { put("session", session) })!!.decode<OpenResult>().snapshot!!)

            fun catchUp() {
                val mine = synchronized(frames) { frames.filter { it.type == "event" && it.session == session } }
                for (frame in mine.sortedBy { it.seq }) state = state.apply(frame.seq!!, frame.body!!.objectOrNull()!!)
            }

            withTimeout(180_000) {
                while (state.asks.isEmpty()) {
                    delay(200)
                    catchUp()
                }
            }
            val ask = state.asks.single()
            println("ask: ${ask.title}")
            assertEquals("Bash", ask.tool)
            link.call("answer", buildJsonObject {
                put("session", session)
                put("ask", ask.id)
                put("answer", buildJsonObject { put("decision", "allow") })
            })
            withTimeout(180_000) {
                while (state.status != "idle" || state.items.none { it.kind == "text" }) {
                    delay(200)
                    catchUp()
                }
            }
            assertTrue(!state.gap)
            val tool = state.items.first { it.kind == "tool" }
            assertEquals("done", tool.status)
            assertEquals("kite-jvm-ok", tool.output)
            println("items: " + state.items.joinToString(" | ") { "${it.kind}:${it.title ?: it.text}" })

            // Reconnect: only what was missed comes back.
            link.stop()
            link.start(paired.address, key)
            withTimeout(90_000) { link.state.first { it == Link.State.Connected } }
            val again = link.call("open", buildJsonObject {
                put("session", session)
                put("after", state.seq)
            })!!.decode<OpenResult>()
            assertEquals(emptyList<SeqEvent>(), again.replay)
        } finally {
            link.stop()
            scope.cancel()
        }
    }
}
