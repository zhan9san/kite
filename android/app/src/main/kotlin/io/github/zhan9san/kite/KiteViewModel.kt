package io.github.zhan9san.kite

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

sealed interface Screen {
    data object Pair : Screen
    data object Sessions : Screen
    data class NewSession(val path: String) : Screen
    data class Chat(val id: String) : Screen
    data object Macs : Screen
    data object About : Screen
}

sealed interface PairingState {
    data object Idle : PairingState

    /** Waiting for the Mac, where `kite pair` asks whether this phone's [fingerprint] is the one it shows. */
    data class Working(val fingerprint: String) : PairingState
    data class Failed(val message: String) : PairingState
}

class KiteViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val link = Link(viewModelScope, clock = SystemClock::elapsedRealtime, working = ::working)
    val connection: StateFlow<Link.State> = link.state
    val health: StateFlow<Health> = link.health
    private val phoneNetwork = PhoneNetwork(app) { link.networkChanged() }
    val network: StateFlow<NetworkKind> = phoneNetwork.kind
    private val updater = (app as KiteApplication).updater
    val update: StateFlow<UpdateState> = updater.state

    /** This app's version, and the current host's once it has said hello. */
    val appVersion: String = updater.version
    val hostVersion = MutableStateFlow<String?>(null)
    val updateCheck = MutableStateFlow<UpdateCheck>(UpdateCheck.Idle)

    /** Debug builds never install updates. */
    val canUpdate: Boolean = updater.enabled

    /** Every paired host, and the current one: the app talks only to that one. */
    val hosts = MutableStateFlow(store.hosts)
    val host = MutableStateFlow(store.current)
    val screen = MutableStateFlow<Screen>(if (store.current == null) Screen.Pair else Screen.Sessions)
    private val backStack = ArrayDeque<Screen>()

    val sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessionsLoading = MutableStateFlow(false)
    val folders = MutableStateFlow<FolderList?>(null)
    val root = MutableStateFlow("~")
    val chat = MutableStateFlow<ChatState?>(null)
    private val pictures = Pictures { session, id, offset ->
        val params = buildJsonObject {
            put("session", session)
            put("picture", id)
            put("offset", offset)
        }
        link.call("picture", params)?.decode<PicturePiece>() ?: throw CallException("The Mac sent no picture")
    }
    val pairing = MutableStateFlow<PairingState>(PairingState.Idle)

    /** A pairing link from outside the app, waiting for the person to confirm it. */
    val pairOffer = MutableStateFlow<PairLink?>(null)
    val creating = MutableStateFlow(false)

    /** Why the last attempt to reach the current host failed, until it connects again. */
    val problem = MutableStateFlow<Link.State.Failed?>(null)

    /** A short message for a snackbar. */
    val message = MutableStateFlow<String?>(null)

    private var pairJob: Job? = null
    private var opening = false
    private val buffered = mutableListOf<Frame>()
    private var stopJob: Job? = null

    init {
        viewModelScope.launch { link.frames.collect { onFrame(it) } }
        viewModelScope.launch {
            link.state.collect {
                when (it) {
                    Link.State.Connected -> {
                        problem.value = null
                        onConnected()
                    }
                    is Link.State.Failed -> problem.value = it
                    else -> Unit
                }
            }
        }
    }

    override fun onCleared() = phoneNetwork.close()

    /** Whether Claude is working in the open chat, so its Mac should be sending something. */
    private fun working(): Boolean = chat.value?.status == "running"

    /** The app came to the screen or left it. The connection lingers briefly after leaving. */
    fun foreground(visible: Boolean) {
        if (host.value == null) return
        stopJob?.cancel()
        if (visible) {
            connect()
        } else {
            stopJob = viewModelScope.launch {
                delay(30_000)
                link.stop()
            }
        }
    }

    /** Connects to the current host, if there is one. */
    private fun connect() {
        if (store.current == null) return
        val key = try {
            store.key
        } catch (error: Exception) {
            message.value = getApplication<Application>().getString(R.string.key_unavailable, error.message)
            return
        }
        val current = store.current
        if (current == null) {
            // The old key could not be decrypted, so the store made a new one and forgot every host.
            reset()
            message.value = getApplication<Application>().getString(R.string.key_lost)
            return
        }
        // A failure from before the app left the screen is stale; a new one shows again.
        problem.value = null
        link.start(current.address, key)
    }

    /**
     * Drops the connection and everything shown for the previous host, then
     * goes to the current host's sessions, or to pairing when none is left.
     */
    private fun reset() {
        link.stop()
        viewModelScope.launch { pictures.clear() }
        problem.value = null
        hostVersion.value = null
        hosts.value = store.hosts
        host.value = store.current
        sessions.value = emptyList()
        folders.value = null
        chat.value = null
        root.value = "~"
        backStack.clear()
        screen.value = if (host.value == null) Screen.Pair else Screen.Sessions
    }

    fun retry() = link.retryNow()

    fun navigate(to: Screen, replace: Boolean = false) {
        leave(screen.value, to)
        if (!replace) backStack.addLast(screen.value)
        screen.value = to
        enter(to)
    }

    /** Returns false when there is nowhere to go back to. */
    fun back(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        leave(screen.value, previous)
        screen.value = previous
        enter(previous)
        return true
    }

    private fun enter(to: Screen) {
        when (to) {
            Screen.Sessions -> refreshSessions()
            is Screen.NewSession -> loadFolders(to.path)
            is Screen.Chat -> {
                chat.value = null
                viewModelScope.launch { reopen(to.id, null) }
            }
            Screen.Pair -> if (pairing.value is PairingState.Failed) pairing.value = PairingState.Idle
            Screen.About -> updateCheck.value = UpdateCheck.Idle
            Screen.Macs -> Unit
        }
    }

    private fun leave(from: Screen, to: Screen) {
        if (from is Screen.Chat && to != from) {
            chat.value = null
            viewModelScope.launch { runCatching { link.call("close", params("session" to from.id)) } }
        }
    }

    private suspend fun onConnected() {
        val address = host.value?.address ?: return
        val hello = runCatching { link.call("hello")?.decode<Hello>() }.getOrNull()
        // Switched to another host meanwhile: its own connection takes over.
        if (host.value?.address != address) return
        if (hello != null) {
            root.value = hello.root
            hostVersion.value = hello.version
            updater.check(hello.version)
            val reported: (Host) -> Host = { it.copy(name = hello.mac, id = hello.hostId ?: it.id) }
            val shown = host.value
            if (shown != null && reported(shown) != shown) {
                store.update(address, reported)
                hosts.value = store.hosts
                host.value = store.current
            }
        }
        when (val current = screen.value) {
            Screen.Sessions -> refreshSessions()
            is Screen.NewSession -> loadFolders(current.path)
            is Screen.Chat -> reopen(current.id, chat.value?.seq)
            Screen.Pair, Screen.Macs, Screen.About -> Unit
        }
    }

    fun refreshSessions() {
        val address = host.value?.address ?: return
        viewModelScope.launch {
            sessionsLoading.value = true
            try {
                val list = link.call("sessions")?.decode<List<SessionSummary>>().orEmpty()
                if (host.value?.address == address) sessions.value = list
            } catch (error: Exception) {
                if (link.state.value == Link.State.Connected) message.value = error.message
            } finally {
                sessionsLoading.value = false
            }
        }
    }

    fun loadFolders(path: String) {
        viewModelScope.launch {
            try {
                folders.value = link.call("folders", params("path" to path))?.decode<FolderList>()
            } catch (error: Exception) {
                if (link.state.value == Link.State.Connected) message.value = error.message
            }
        }
    }

    /** Opens a session: a snapshot, or only the events missed since [after]. */
    private suspend fun reopen(id: String, after: Long?) {
        if (opening) return
        opening = true
        buffered.clear()
        try {
            val params = buildJsonObject {
                put("session", id)
                if (after != null) put("after", after)
            }
            val result = link.call("open", params)?.decode<OpenResult>() ?: return
            var state: ChatState? = when {
                result.snapshot != null -> ChatState.from(result.snapshot)
                result.replay != null -> result.replay.fold(chat.value ?: return) { s, e -> s.apply(e.seq, e.body) }
                else -> null
            }
            for (frame in buffered.sortedBy { it.seq }) {
                val body = frame.body?.objectOrNull() ?: continue
                state = state?.apply(frame.seq ?: continue, body)
            }
            if ((screen.value as? Screen.Chat)?.id == id) chat.value = state
        } catch (error: Exception) {
            if (link.state.value == Link.State.Connected) message.value = error.message
        } finally {
            opening = false
            buffered.clear()
        }
        val current = chat.value
        if (current?.gap == true && current.session.id == id) {
            chat.value = current.copy(gap = false)
            reopen(id, null)
        }
    }

    private suspend fun onFrame(frame: Frame) {
        when (frame.type) {
            "event" -> {
                val open = (screen.value as? Screen.Chat)?.id ?: return
                if (frame.session != open) return
                if (opening) {
                    buffered.add(frame)
                    return
                }
                val state = chat.value ?: return
                val body = frame.body?.objectOrNull() ?: return
                val next = state.apply(frame.seq ?: return, body)
                if (next.gap) {
                    chat.value = next.copy(gap = false)
                    reopen(open, state.seq)
                } else {
                    chat.value = next
                }
            }
            "session" -> {
                val summary = frame.body?.decode<SessionSummary>() ?: return
                val list = sessions.value
                sessions.value = if (list.any { it.id == summary.id }) {
                    list.map { if (it.id == summary.id) it.copy(status = summary.status, title = summary.title) else it }
                } else {
                    listOf(summary) + list
                }
            }
        }
    }

    /** The bytes of a picture in [session]'s chat. */
    suspend fun picture(session: String, picture: Picture): ByteArray = pictures.load(session, picture)

    fun send(text: String) {
        val id = (screen.value as? Screen.Chat)?.id ?: return
        viewModelScope.launch {
            try {
                link.call("send", params("session" to id, "text" to text))
            } catch (error: Exception) {
                message.value = error.message
            }
        }
    }

    fun stop() {
        val id = (screen.value as? Screen.Chat)?.id ?: return
        viewModelScope.launch { runCatching { link.call("stop", params("session" to id)) }.onFailure { message.value = it.message } }
    }

    fun answer(ask: Ask, decision: String, answers: Map<String, String>? = null) {
        val id = (screen.value as? Screen.Chat)?.id ?: return
        viewModelScope.launch {
            try {
                link.call("answer", buildJsonObject {
                    put("session", id)
                    put("ask", ask.id)
                    putJsonObject("answer") {
                        put("decision", decision)
                        if (answers != null) putJsonObject("answers") { answers.forEach { (k, v) -> put(k, v) } }
                    }
                })
            } catch (error: Exception) {
                message.value = error.message
            }
        }
    }

    fun newSession(folder: String, text: String) {
        if (creating.value) return
        creating.value = true
        viewModelScope.launch {
            try {
                val result = link.call("new", params("folder" to folder, "text" to text))?.decode<NewResult>() ?: return@launch
                // Back from the chat goes to the session list, not the folder picker.
                while (backStack.lastOrNull() is Screen.NewSession) backStack.removeLast()
                navigate(Screen.Chat(result.session), replace = true)
            } catch (error: Exception) {
                message.value = error.message
            } finally {
                creating.value = false
            }
        }
    }

    /** Pairs with the link from the QR code scanned or pasted on the pairing screen. */
    fun pair(text: String) {
        val parsed = PairLink.parse(text)
        if (parsed == null) {
            pairing.value = PairingState.Failed(getApplication<Application>().getString(R.string.pair_bad_link))
            return
        }
        pair(parsed)
    }

    /**
     * A pairing link opened from outside the app. Pairing makes that Mac the
     * current one, which then sees everything sent from Kite, and any web page
     * or app can open such a link, so the person confirms it first.
     */
    fun offerPair(text: String) {
        val parsed = PairLink.parse(text)
        if (parsed == null) {
            message.value = getApplication<Application>().getString(R.string.pair_bad_link)
            return
        }
        pairOffer.value = parsed
    }

    fun acceptPairOffer() {
        val offer = pairOffer.value ?: return
        pairOffer.value = null
        // The pairing screen shows the phone's code and how pairing went.
        if (screen.value != Screen.Pair) addHost()
        pair(offer)
    }

    fun dismissPairOffer() {
        pairOffer.value = null
    }

    /** Stops waiting for the Mac, which may never answer if `kite pair` was stopped while it asked. */
    fun cancelPairing() {
        pairJob?.cancel()
        pairJob = null
        if (pairing.value is PairingState.Working) pairing.value = PairingState.Idle
    }

    private fun pair(link: PairLink) {
        if (pairing.value is PairingState.Working) return
        val key = try {
            store.key
        } catch (error: Exception) {
            pairing.value = PairingState.Failed(getApplication<Application>().getString(R.string.key_unavailable, error.message))
            return
        }
        pairing.value = PairingState.Working(key.fingerprint())
        pairJob = viewModelScope.launch {
            try {
                val result = pairWithMac(link, key, phoneName())
                store.add(Host(result.address, result.mac, result.device, result.hostId))
                pairing.value = PairingState.Idle
                reset()
                connect()
            } catch (error: TimeoutCancellationException) {
                pairing.value = PairingState.Failed(error.message ?: getApplication<Application>().getString(R.string.pair_failed))
            } catch (error: CancellationException) {
                // Cancelled on the pairing screen.
                throw error
            } catch (error: Exception) {
                pairing.value = PairingState.Failed(error.message ?: getApplication<Application>().getString(R.string.pair_failed))
            }
        }
    }

    fun installUpdate(version: String) {
        if (!updater.install(version)) message.value = getApplication<Application>().getString(R.string.update_allow)
    }

    fun dismissUpdate(version: String) = updater.dismiss(version)

    /** Asks GitHub for the newest release, only when the About screen's button is tapped. */
    fun checkForUpdates() {
        if (updateCheck.value == UpdateCheck.Checking) return
        updateCheck.value = UpdateCheck.Checking
        viewModelScope.launch {
            updateCheck.value = try {
                checkResult(appVersion, hostVersion.value, updater.latestRelease())
            } catch (error: Exception) {
                UpdateCheck.Failed(error.message ?: error.javaClass.simpleName)
            }
        }
    }

    /** The screen opened Android's install confirmation. */
    fun confirmingUpdate() = updater.confirming()

    /** Opens pairing to add another host. Back returns to the current one. */
    fun addHost() = navigate(Screen.Pair)

    fun switchHost(address: String) {
        if (host.value?.address == address) return
        store.select(address)
        reset()
        connect()
    }

    /** A blank [label] goes back to the name the host reports. */
    fun renameHost(address: String, label: String) {
        store.rename(address, label)
        hosts.value = store.hosts
        host.value = store.current
    }

    /** Forgets a host. The host still allows this phone until it is revoked there. */
    fun removeHost(address: String) {
        val wasCurrent = host.value?.address == address
        store.remove(address)
        if (wasCurrent) {
            reset()
            connect()
        } else {
            hosts.value = store.hosts
        }
    }

    private fun phoneName(): String {
        val app = getApplication<Application>()
        return Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }

    private fun params(vararg pairs: kotlin.Pair<String, String>): JsonObject =
        buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }
}

/** For tests and previews: the body of an event frame. */
fun eventBody(json: String): JsonObject = KiteJson.parseToJsonElement(json).jsonObject
