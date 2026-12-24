package io.github.zhan9san.kite

import io.tailcat.ClientConfiguration
import io.tailcat.ConnectionPath
import io.tailcat.NodePrivateKey
import io.tailcat.TailcatClient
import io.tailcat.TailcatConnection
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The daemon answered a call with an error. */
class CallException(message: String) : Exception(message)

/** One stream of newline-delimited JSON to the Mac. */
interface Line {
    suspend fun send(line: String)

    /** Reads lines until [onLine] returns false, calling [onData] whenever bytes arrive. Throws when the stream ends or fails. */
    suspend fun readLines(onData: () -> Unit = {}, onLine: suspend (String) -> Boolean)

    /** How the bytes travel now, if known. */
    suspend fun path(): Path?

    /** The phone moved to another network. */
    suspend fun networkChanged()

    fun close()
}

/** A [Line] over Tailcat. */
class TailcatLine private constructor(private val client: TailcatClient, private val stream: TailcatConnection) : Line {
    companion object {
        /** Any port reaches `kite pipe`; Tailcat's exec service takes them all. */
        private const val PORT = 1

        suspend fun open(address: String, key: NodePrivateKey, timeoutMillis: Long = 30_000): TailcatLine =
            runInterruptible(Dispatchers.IO) {
                val configuration = ClientConfiguration(privateKey = key, connectTimeoutMillis = timeoutMillis, relayFirst = true)
                val client = TailcatClient.connect(address, configuration)
                try {
                    TailcatLine(client, client.dialTCP(PORT, timeoutMillis))
                } catch (error: Throwable) {
                    client.close()
                    throw error
                }
            }
    }

    private val writeLock = Mutex()
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

    override suspend fun send(line: String) = writeLock.withLock {
        runInterruptible(Dispatchers.IO) { stream.write((line + "\n").encodeToByteArray()) }
    }

    override suspend fun readLines(onData: () -> Unit, onLine: suspend (String) -> Boolean) {
        val pending = ByteArrayOutputStream()
        while (true) {
            val chunk = runInterruptible(Dispatchers.IO) { stream.read(65536) }
            if (chunk.isEmpty()) throw IOException("The Mac closed the connection")
            onData()
            var start = 0
            for (i in chunk.indices) {
                if (chunk[i] != '\n'.code.toByte()) continue
                pending.write(chunk, start, i - start)
                val line = String(pending.toByteArray(), Charsets.UTF_8)
                pending.reset()
                start = i + 1
                if (line.isNotBlank() && !onLine(line)) return
            }
            pending.write(chunk, start, chunk.size - start)
        }
    }

    override suspend fun path(): Path? = runInterruptible(Dispatchers.IO) {
        when (client.path) {
            is ConnectionPath.Direct -> Path.Direct
            is ConnectionPath.Relay -> Path.Relay
        }
    }

    override suspend fun networkChanged() = runInterruptible(Dispatchers.IO) { client.notifyNetworkChanged() }

    /**
     * Says goodbye so the Mac sees the phone leave, then closes. Runs on its
     * own thread, since the goodbye waits up to a second for the Mac.
     */
    override fun close() {
        if (closed.getAndSet(true)) return
        Thread {
            runCatching { stream.shutdownOutput(1000) }
            runCatching { stream.close() }
            runCatching { client.close() }
        }.start()
    }
}

fun callFrame(id: String, method: String, params: JsonObject): String =
    KiteJson.encodeToString(
        Frame.serializer(),
        Frame(type = "call", id = id, body = buildJsonObject {
            put("method", method)
            put("params", params)
        }),
    )

/** The result of a reply frame, or a [CallException] with the daemon's error. */
fun replyResult(frame: Frame): Result<JsonElement?> {
    val body = frame.body?.objectOrNull()
    val ok = body?.get("ok")?.jsonPrimitive?.booleanOrNull == true
    return if (ok) Result.success(body?.get("result")) else Result.failure(CallException(body?.string("error") ?: "The Mac refused the request"))
}

/**
 * The code `kite pair` shows for this phone: the first 8 bytes of its public
 * key in hex, in groups of four. The person pairing checks that the two match.
 */
fun NodePrivateKey.fingerprint(): String =
    publicKey.rawValue.take(8).joinToString("") { "%02x".format(it) }.chunked(4).joinToString(" ")

/** How long the Mac may take to answer: the pairing code lasts five minutes, and someone confirms there first. */
private const val PAIR_REPLY_MILLIS = 5 * 60_000L + 30_000L

/** Pairs with `kite pair`'s one-off server, returning the main server's address. */
suspend fun pairWithMac(link: PairLink, key: NodePrivateKey, phoneName: String): PairResult {
    val line = TailcatLine.open(link.address, key)
    try {
        line.send(callFrame("pair", "pair", buildJsonObject {
            put("code", link.code)
            put("name", phoneName)
        }))
        var result: Result<JsonElement?>? = null
        withTimeout(PAIR_REPLY_MILLIS) {
            line.readLines { text ->
                val frame = runCatching { KiteJson.decodeFromString(Frame.serializer(), text) }.getOrNull()
                if (frame?.type == "reply") {
                    result = replyResult(frame)
                    false
                } else {
                    true
                }
            }
        }
        val value = result!!.getOrThrow() ?: throw CallException("The Mac sent no address")
        return value.decode()
    } finally {
        line.close()
    }
}

/** The connection to the paired Mac: reconnects with backoff and checks it is alive. */
class Link(
    private val scope: CoroutineScope,
    /** Milliseconds that keep counting while the phone sleeps, where the platform has such a clock. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Whether Claude is working, so the Mac should be sending something. */
    private val working: () -> Boolean = { false },
    private val open: suspend (String, NodePrivateKey) -> Line = { address, key -> TailcatLine.open(address, key) },
) {
    /** What the app was doing when the connection failed. */
    enum class Stage { Connecting, Ping, Open }

    sealed interface State {
        data object Offline : State
        data object Connecting : State
        data object Connected : State
        data class Failed(val message: String, val stage: Stage) : State
    }

    private val _state = MutableStateFlow<State>(State.Offline)
    val state: StateFlow<State> = _state
    private val _health = MutableStateFlow(Health())
    val health: StateFlow<Health> = _health
    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 4096)

    /** Event and session frames from the daemon. */
    val frames: SharedFlow<Frame> = _frames

    private var job: Job? = null
    private var target: Pair<String, NodePrivateKey>? = null

    @Volatile
    private var line: Line? = null

    @Volatile
    private var pulse: Pulse? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement?>>()
    private val ids = AtomicLong()

    /** Connects, or checks the connection there already is, which may have died while the app was away. */
    fun start(address: String, key: NodePrivateKey) {
        if (job?.isActive == true && target?.first == address) {
            if (_state.value is State.Failed) retryNow() else pulse?.check()
            return
        }
        stop()
        target = address to key
        job = scope.launch { run(address, key) }
    }

    fun stop() {
        job?.cancel()
        job = null
        line?.close()
        line = null
        pulse = null
        _state.value = State.Offline
        _health.value = Health()
    }

    /** Skips the wait after a failure. */
    fun retryNow() {
        if (_state.value is State.Failed || _state.value == State.Offline) restart()
    }

    /** The phone moved to another network: an open connection may be dead, and a new one may now work. */
    fun networkChanged() {
        if (job?.isActive != true) return
        val current = line
        if (current == null) {
            restart()
            return
        }
        pulse?.check()
        scope.launch { runCatching { current.networkChanged() } }
    }

    private fun restart() {
        val (address, key) = target ?: return
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            run(address, key)
        }
    }

    suspend fun call(method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMillis: Long = 30_000): JsonElement? {
        val current = line ?: throw IOException("Not connected to your Mac")
        val id = "p${ids.incrementAndGet()}"
        val reply = CompletableDeferred<JsonElement?>()
        pending[id] = reply
        try {
            current.send(callFrame(id, method, params))
            return withTimeout(timeoutMillis) { reply.await() }
        } finally {
            pending.remove(id)
        }
    }

    private suspend fun run(address: String, key: NodePrivateKey) {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            _state.value = State.Connecting
            var opened: Line? = null
            var silent = false
            try {
                opened = open(address, key)
                val beat = Pulse(clock())
                line = opened
                pulse = beat
                failures = 0
                _health.value = Health(heardAt = beat.heardAt)
                _state.value = State.Connected
                coroutineScope {
                    val watchdog = launch {
                        watch(opened, beat)
                        // Set before closing, which can end the read with an error of its own first.
                        silent = true
                        // Closing also ends a read or write that is stuck on the dead connection.
                        opened.close()
                        throw IOException("silent")
                    }
                    try {
                        opened.readLines(onData = { beat.heard(clock()) }) { text ->
                            dispatch(text)
                            true
                        }
                    } finally {
                        watchdog.cancel()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.value = when {
                    silent -> State.Failed("No reply from the Mac", Stage.Ping)
                    else -> State.Failed(error.message ?: error.javaClass.simpleName, if (opened == null) Stage.Connecting else Stage.Open)
                }
            } finally {
                opened?.close()
                // A newer connection may have taken over already.
                if (line === opened) {
                    line = null
                    pulse = null
                    _health.update { it.copy(lateSeconds = null) }
                    for (waiting in pending.values) waiting.completeExceptionally(IOException("Disconnected from your Mac"))
                    pending.clear()
                }
            }
            failures += 1
            delay(minOf(30_000L, 1000L shl minOf(failures - 1, 5)))
        }
    }

    /** Pings [opened] when [beat] says so, keeps [health] current, and returns once the Mac is silent for too long. */
    private suspend fun watch(opened: Line, beat: Pulse): Unit = coroutineScope {
        // Apart from the steps, so a slow answer about the path cannot hold them up.
        launch {
            while (true) {
                val path = runCatching { opened.path() }.getOrNull()
                ensureActive()
                _health.update { it.copy(path = path) }
                delay(PATH_MILLIS)
            }
        }
        val pings = mutableSetOf<Job>()
        while (true) {
            pings.removeAll { it.isCompleted }
            val busy = working() || pending.size > pings.size
            when (beat.step(clock(), busy)) {
                Pulse.Step.Dead -> {
                    coroutineContext.cancelChildren()
                    return@coroutineScope
                }
                Pulse.Step.Ping -> pings += launch { ping() }
                Pulse.Step.Wait -> Unit
            }
            _health.update { it.copy(heardAt = beat.heardAt, lateSeconds = beat.lateSeconds(clock())) }
            delay(STEP_MILLIS)
        }
    }

    private suspend fun ping() {
        val sent = clock()
        try {
            call("ping", timeoutMillis = DEAD_MILLIS)
            _health.update { it.copy(latencyMillis = clock() - sent) }
        } catch (error: Exception) {
            // The steps decide when the silence has lasted too long.
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun dispatch(text: String) {
        val frame = runCatching { KiteJson.decodeFromString(Frame.serializer(), text) }.getOrNull() ?: return
        if (frame.type == "reply") {
            val waiting = frame.id?.let { pending.remove(it) } ?: return
            replyResult(frame).fold({ waiting.complete(it) }, { waiting.completeExceptionally(it) })
        } else {
            _frames.emit(frame)
        }
    }

    private companion object {
        /** How often to ask whether the connection is direct: it starts on a relay and may move. */
        const val PATH_MILLIS = 2_000L
    }
}
