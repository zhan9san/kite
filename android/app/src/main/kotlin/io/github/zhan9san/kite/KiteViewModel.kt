package io.github.zhan9san.kite

import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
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
}

sealed interface PairingState {
    data object Idle : PairingState
    data object Working : PairingState
    data class Failed(val message: String) : PairingState
}

class KiteViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val link = Link(viewModelScope)
    val connection: StateFlow<Link.State> = link.state

    val mac = MutableStateFlow(store.mac)
    val screen = MutableStateFlow<Screen>(if (store.mac == null) Screen.Pair else Screen.Sessions)
    private val backStack = ArrayDeque<Screen>()

    val sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessionsLoading = MutableStateFlow(false)
    val folders = MutableStateFlow<FolderList?>(null)
    val root = MutableStateFlow("~")
    val chat = MutableStateFlow<ChatState?>(null)
    val pairing = MutableStateFlow<PairingState>(PairingState.Idle)
    val creating = MutableStateFlow(false)

    /** A short message for a snackbar. */
    val message = MutableStateFlow<String?>(null)

    private var opening = false
    private val buffered = mutableListOf<Frame>()
    private var stopJob: Job? = null

    init {
        viewModelScope.launch { link.frames.collect { onFrame(it) } }
        viewModelScope.launch {
            link.state.collect { if (it == Link.State.Connected) onConnected() }
        }
    }

    /** The app came to the screen or left it. The connection lingers briefly after leaving. */
    fun foreground(visible: Boolean) {
        val paired = store.mac ?: return
        stopJob?.cancel()
        if (visible) {
            val key = try {
                store.key
            } catch (error: Exception) {
                message.value = getApplication<Application>().getString(R.string.key_unavailable, error.message)
                return
            }
            if (store.mac == null) {
                // The old key could not be decrypted, so the store made a new one and forgot the Mac.
                unpair()
                message.value = getApplication<Application>().getString(R.string.key_lost)
                return
            }
            link.start(paired.address, key)
        } else {
            stopJob = viewModelScope.launch {
                delay(30_000)
                link.stop()
            }
        }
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
            Screen.Pair -> Unit
        }
    }

    private fun leave(from: Screen, to: Screen) {
        if (from is Screen.Chat && to != from) {
            chat.value = null
            viewModelScope.launch { runCatching { link.call("close", params("session" to from.id)) } }
        }
    }

    private suspend fun onConnected() {
        runCatching { link.call("hello")?.decode<Hello>() }.getOrNull()?.let { hello ->
            root.value = hello.root
            val current = store.mac
            if (current != null && current.name != hello.mac) {
                store.mac = current.copy(name = hello.mac)
                mac.value = store.mac
            }
        }
        when (val current = screen.value) {
            Screen.Sessions -> refreshSessions()
            is Screen.NewSession -> loadFolders(current.path)
            is Screen.Chat -> reopen(current.id, chat.value?.seq)
            Screen.Pair -> Unit
        }
    }

    fun refreshSessions() {
        viewModelScope.launch {
            sessionsLoading.value = true
            try {
                sessions.value = link.call("sessions")?.decode<List<SessionSummary>>().orEmpty()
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

    fun pair(text: String) {
        val parsed = PairLink.parse(text)
        if (parsed == null) {
            pairing.value = PairingState.Failed(getApplication<Application>().getString(R.string.pair_bad_link))
            return
        }
        if (pairing.value == PairingState.Working) return
        pairing.value = PairingState.Working
        viewModelScope.launch {
            try {
                val result = pairWithMac(parsed, store.key, phoneName())
                link.stop()
                store.mac = Mac(result.address, result.mac, result.device)
                mac.value = store.mac
                pairing.value = PairingState.Idle
                backStack.clear()
                screen.value = Screen.Sessions
                link.start(result.address, store.key)
            } catch (error: Exception) {
                pairing.value = PairingState.Failed(error.message ?: getApplication<Application>().getString(R.string.pair_failed))
            }
        }
    }

    fun unpair() {
        link.stop()
        store.mac = null
        mac.value = null
        sessions.value = emptyList()
        chat.value = null
        backStack.clear()
        screen.value = Screen.Pair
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
