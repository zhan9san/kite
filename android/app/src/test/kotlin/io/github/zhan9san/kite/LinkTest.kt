package io.github.zhan9san.kite

import io.tailcat.NodePrivateKey
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Link] against a pretend Mac, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkTest {
    private class FakeLine(private val scope: TestScope, private val latency: Long) : Line {
        private val incoming = Channel<String>(Channel.UNLIMITED)
        var answers = true
        var closed = false
        var networkChanges = 0
        val sentAt = mutableListOf<Long>()

        override suspend fun send(line: String) {
            sentAt += scope.currentTime
            val id = KiteJson.decodeFromString(Frame.serializer(), line).id
            if (!answers) return
            scope.backgroundScope.launch {
                delay(latency)
                incoming.trySend("""{"v":1,"type":"reply","id":"$id","body":{"ok":true}}""")
            }
        }

        override suspend fun readLines(onData: () -> Unit, onLine: suspend (String) -> Boolean) {
            for (line in incoming) {
                onData()
                if (!onLine(line)) return
            }
            throw IOException("closed")
        }

        override suspend fun path() = Path.Relay

        override suspend fun networkChanged() {
            networkChanges += 1
        }

        override fun close() {
            closed = true
            incoming.close()
        }
    }

    private val key = NodePrivateKey.generate()

    private fun TestScope.link(lines: MutableList<FakeLine>, latency: Long = 320, working: Boolean = false) =
        Link(backgroundScope, clock = { currentTime }, working = { working }) { _, _ -> FakeLine(this, latency).also { lines += it } }

    @Test
    fun reportsThePathAndLatency() = runTest {
        val lines = mutableListOf<FakeLine>()
        val link = link(lines)
        link.start("mac", key)
        delay(3_000)
        assertEquals(Link.State.Connected, link.state.value)
        assertEquals(Health(Path.Relay, 320, heardAt = 320), link.health.value)
        link.stop()
        assertEquals(Health(), link.health.value)
    }

    @Test
    fun aSilentMacIsShownLateThenReplaced() = runTest {
        val lines = mutableListOf<FakeLine>()
        val link = link(lines, working = true)
        link.start("mac", key)
        delay(1_500)
        lines.single().answers = false
        delay(11_000)
        assertNotNull(link.health.value.lateSeconds)
        assertEquals(Link.State.Connected, link.state.value)
        delay(4_000)
        assertEquals(Link.State.Failed("No reply from the computer", Link.Stage.Ping), link.state.value)
        assertNull(link.health.value.lateSeconds)
        assertEquals(Path.Relay, link.health.value.path)
        assertTrue(lines.single().closed)
        delay(2_000)
        assertEquals(Link.State.Connected, link.state.value)
        assertEquals(2, lines.size)
    }

    /** A vanished Mac as Tailcat sees it: reads and writes block their threads until interrupted. */
    private class StuckLine : Line {
        override suspend fun send(line: String) = block()
        override suspend fun readLines(onData: () -> Unit, onLine: suspend (String) -> Boolean) = block()
        override suspend fun path() = Path.Relay
        override suspend fun networkChanged() = Unit
        override fun close() = Unit

        private suspend fun block() = runInterruptible(Dispatchers.IO) { CountDownLatch(1).await() }
    }

    @Test
    fun interruptingAStuckConnectionStillReconnects() = runTest {
        val opened = mutableListOf<Line>()
        val link = Link(backgroundScope, clock = { currentTime }, working = { true }) { _, _ ->
            (if (opened.isEmpty()) StuckLine() else FakeLine(this, 50)).also { opened += it }
        }
        link.start("mac", key)
        val seen = mutableSetOf<Link.State>()
        // Virtual time does not wait for the interrupted threads, so each step gives them a moment.
        while (opened.size < 2 && currentTime < 60_000) {
            delay(100)
            Thread.sleep(2)
            seen += link.state.value
        }
        delay(500)
        assertTrue(Link.State.Failed("No reply from the computer", Link.Stage.Ping) in seen)
        assertEquals(Link.State.Connected, link.state.value)
        assertEquals(2, opened.size)
    }

    @Test
    fun stoppingFailsTheCallsStillWaiting() = runTest {
        val lines = mutableListOf<FakeLine>()
        val link = link(lines)
        link.start("mac", key)
        delay(1_500)
        lines.single().answers = false
        val call = backgroundScope.async { runCatching { link.call("sessions") } }
        delay(100)
        link.stop()
        delay(100)
        assertTrue(call.isCompleted)
        assertTrue(call.await().exceptionOrNull() is IOException)
    }

    @Test
    fun aSlowAnswerKeepsTheConnection() = runTest {
        val lines = mutableListOf<FakeLine>()
        val link = link(lines, latency = 7_000, working = true)
        link.start("mac", key)
        delay(120_000)
        assertEquals(Link.State.Connected, link.state.value)
        assertEquals(1, lines.size)
        assertEquals(7_000L, link.health.value.latencyMillis)
    }

    @Test
    fun anotherNetworkChecksAnOpenConnection() = runTest {
        val lines = mutableListOf<FakeLine>()
        val link = link(lines)
        link.start("mac", key)
        delay(3_500)
        val before = lines.single().sentAt.size
        link.networkChanged()
        delay(1_000)
        assertEquals(before + 1, lines.single().sentAt.size)
        assertEquals(1, lines.single().networkChanges)
        assertEquals(1, lines.size)
    }

    @Test
    fun anotherNetworkRestartsAStuckAttempt() = runTest {
        var attempts = 0
        val stuck = CompletableDeferred<Unit>()
        val link = Link(backgroundScope, clock = { currentTime }) { _, _ ->
            attempts += 1
            if (attempts == 1) {
                try {
                    awaitCancellation()
                } finally {
                    stuck.complete(Unit)
                }
            }
            FakeLine(this, 50)
        }
        link.start("mac", key)
        delay(2_000)
        assertEquals(Link.State.Connecting, link.state.value)
        link.networkChanged()
        delay(100)
        assertTrue(stuck.isCompleted)
        assertEquals(2, attempts)
        assertEquals(Link.State.Connected, link.state.value)
    }

    @Test
    fun anotherNetworkDoesNotStartAStoppedLink() = runTest {
        val lines = mutableListOf<FakeLine>()
        val link = link(lines)
        link.start("mac", key)
        delay(1_000)
        link.stop()
        link.networkChanged()
        delay(5_000)
        assertEquals(Link.State.Offline, link.state.value)
        assertEquals(1, lines.size)
    }
}
