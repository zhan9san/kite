package io.github.zhan9san.kite

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The release APK of [version], as the Release workflow publishes it. */
fun apkUrl(version: String) = "https://github.com/zhan9san/kite/releases/download/v$version/kite.apk"

/** The app's update, as the session list shows it. See docs/updates.md. */
sealed interface UpdateState {
    data object None : UpdateState

    /** The Mac runs a newer Kite than this app. */
    data class Available(val version: String) : UpdateState

    /** This app is newer than the Mac, which needs `brew upgrade kite`. */
    data class MacBehind(val version: String) : UpdateState

    data class Downloading(val version: String, val percent: Int?) : UpdateState

    /** Android's installer asks the user to confirm, with [intent]. */
    data class Confirm(val version: String, val intent: Intent) : UpdateState

    data class Installing(val version: String) : UpdateState

    data class Failed(val version: String, val message: String) : UpdateState
}

/** Compares two x.y.z versions, or null when either is not one. */
fun compareVersions(a: String, b: String): Int? {
    fun parse(version: String): List<Int>? = version.split(".").takeIf { it.size == 3 }?.map { it.toIntOrNull() ?: return null }
    val x = parse(a) ?: return null
    val y = parse(b) ?: return null
    return x.zip(y).map { (p, q) -> p.compareTo(q) }.firstOrNull { it != 0 } ?: 0
}

/** What tapping Check for updates found. See docs/updates.md. */
sealed interface UpdateCheck {
    data object Idle : UpdateCheck

    data object Checking : UpdateCheck

    data object UpToDate : UpdateCheck

    /** The Mac runs [version], newer than this app: install it. */
    data class Install(val version: String) : UpdateCheck

    /** [version] is released but the Mac does not run it yet: upgrade the Mac first. */
    data class UpgradeMac(val version: String) : UpdateCheck

    data class Failed(val message: String) : UpdateCheck
}

/** The result of a manual check: the app follows the Mac, so a newer release waits for the Mac's upgrade. */
fun checkResult(app: String, mac: String?, latest: String): UpdateCheck = when {
    mac != null && (compareVersions(mac, app) ?: 0) > 0 -> UpdateCheck.Install(mac)
    (compareVersions(latest, app) ?: 0) > 0 -> UpdateCheck.UpgradeMac(latest)
    else -> UpdateCheck.UpToDate
}

/** The version in the address GitHub's latest-release page redirects to, …/releases/tag/v<version>. */
fun releaseVersion(location: String): String {
    val version = location.substringAfterLast("/tag/v", "")
    if (compareVersions(version, version) == null) throw IOException("GitHub sent no release version")
    return version
}

/** What to show when a Mac at version [mac] connects to an app at [app]. A [dismissed] version shows nothing. */
fun updateFor(app: String, mac: String, dismissed: String?): UpdateState {
    val order = compareVersions(mac, app) ?: return UpdateState.None
    return when {
        mac == dismissed -> UpdateState.None
        order > 0 -> UpdateState.Available(mac)
        order < 0 -> UpdateState.MacBehind(mac)
        else -> UpdateState.None
    }
}

/**
 * Updates the app to the version the Mac runs: downloads that release's
 * kite.apk into a PackageInstaller session and installs it. Android installs
 * it only if it is signed with the same key as this app.
 */
class Updater(private val app: Application) {
    private val prefs = app.getSharedPreferences("kite", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state

    /** Debug builds are a separate app, which kite.apk would install next to instead of updating. */
    val enabled = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0
    val version: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    private var target: String? = null

    /** A Mac reported its version. */
    fun check(mac: String) {
        if (!enabled || busy()) return
        _state.value = updateFor(version, mac, prefs.getString(DISMISSED, null))
    }

    /** Hides the banner until a Mac reports a version other than [version]. */
    fun dismiss(version: String) {
        prefs.edit { putString(DISMISSED, version) }
        if (!busy()) _state.value = UpdateState.None
    }

    /**
     * Downloads and installs [version]. Returns false when Kite may not
     * install apps yet: it opens the setting for that instead.
     */
    fun install(version: String): Boolean {
        if (busy()) return true
        if (!app.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${app.packageName}".toUri())
            app.startActivity(settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        target = version
        _state.value = UpdateState.Downloading(version, null)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { downloadAndCommit(version) }
                _state.value = UpdateState.Installing(version)
            } catch (error: Exception) {
                _state.value = UpdateState.Failed(version, error.message ?: error.javaClass.simpleName)
            }
        }
        return true
    }

    /**
     * The newest release on GitHub. Only Check for updates calls this. It
     * reads where the latest-release page redirects to, since GitHub's API
     * allows few requests per address and phones often share one.
     */
    suspend fun latestRelease(): String = withContext(Dispatchers.IO) {
        val connection = URL(LATEST_RELEASE).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        try {
            val location = connection.getHeaderField("Location")
            if (connection.responseCode !in 300..399 || location == null) throw IOException("GitHub answered HTTP ${connection.responseCode}")
            releaseVersion(location)
        } finally {
            connection.disconnect()
        }
    }

    /** The screen opened Android's confirmation. */
    fun confirming() {
        val confirm = _state.value as? UpdateState.Confirm ?: return
        _state.value = UpdateState.Installing(confirm.version)
    }

    /** What Android's installer reported, through [UpdateReceiver]. */
    fun onStatus(intent: Intent) {
        val version = target ?: return
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                _state.value = if (confirm != null) UpdateState.Confirm(version, confirm) else UpdateState.Failed(version, "no confirmation from Android")
            }
            // Updating itself usually ends this process before success arrives.
            PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateState.None
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = UpdateState.Available(version)
            else -> _state.value = UpdateState.Failed(version, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status")
        }
    }

    private fun busy() = _state.value.let { it is UpdateState.Downloading || it is UpdateState.Confirm || it is UpdateState.Installing }

    private fun downloadAndCommit(version: String) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        // From Android 12 an app may update itself without asking each time.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        installer.openSession(installer.createSession(params)).use { session ->
            try {
                val connection = URL(apkUrl(version)).openConnection() as HttpURLConnection
                connection.connectTimeout = 30_000
                connection.readTimeout = 60_000
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("download failed with HTTP ${connection.responseCode}")
                    val total = connection.contentLengthLong.takeIf { it > 0 }
                    connection.inputStream.use { input ->
                        session.openWrite("kite.apk", 0, total ?: -1).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                val percent = total?.let { (done * 100 / it).toInt() }
                                if (percent != (_state.value as? UpdateState.Downloading)?.percent) _state.value = UpdateState.Downloading(version, percent)
                            }
                            session.fsync(output)
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                session.commit(statusReceiver())
            } catch (error: Exception) {
                session.abandon()
                throw error
            }
        }
    }

    private fun statusReceiver(): IntentSender {
        // Android adds the status to the intent, so it must be mutable.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(app, UpdateReceiver::class.java)
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender
    }

    private companion object {
        const val DISMISSED = "update.dismissed"
        const val LATEST_RELEASE = "https://github.com/zhan9san/kite/releases/latest"
    }
}

/** Android's installer reports here how an update went. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as KiteApplication).updater.onStatus(intent)
    }
}
