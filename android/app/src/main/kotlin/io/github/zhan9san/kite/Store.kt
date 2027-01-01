package io.github.zhan9san.kite

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import io.tailcat.NodePrivateKey
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * A paired computer running the Kite daemon: a Mac or a Linux machine. [id] is the
 * daemon's host ID, missing for daemons from before it had one. [label] is a
 * name given on the phone, which wins over the [name] the daemon reports.
 */
@Serializable
data class Host(
    val address: String,
    val name: String,
    val device: String,
    val id: String? = null,
    val label: String? = null,
) {
    val shownName: String get() = label ?: name

    /** The same computer: the same host ID, or the same address. */
    fun sameAs(other: Host): Boolean = (id != null && id == other.id) || address == other.address
}

/**
 * The phone's Tailcat key and its paired hosts, in app-private storage that
 * is left out of backups. The key is stored only as [sealer] encrypted it.
 * One host at a time is current: the app connects only to that one.
 */
class Store(private val prefs: SharedPreferences, private val sealer: Sealer) {
    constructor(context: Context) : this(context.getSharedPreferences("kite", Context.MODE_PRIVATE), KeystoreSealer())

    private var loaded: NodePrivateKey? = null

    /**
     * This phone's identity, created once, and the same for every host. Each
     * host allows only this key. If it can no longer be decrypted, a new key
     * replaces it and every host is forgotten, since they would refuse the
     * new key.
     */
    val key: NodePrivateKey
        @Synchronized get() = loaded ?: load().also { loaded = it }

    private fun load(): NodePrivateKey {
        val sealed = prefs.getString(SEALED_KEY, null)
        if (sealed != null) {
            val raw = try {
                sealer.open(Base64.getDecoder().decode(sealed))
            } catch (lost: KeyLost) {
                return save(NodePrivateKey.generate(), forgetHosts = true)
            }
            return NodePrivateKey(raw)
        }
        // Earlier versions kept the key unencrypted.
        val plain = prefs.getString(PLAIN_KEY, null)?.let { NodePrivateKey(Base64.getDecoder().decode(it)) }
        return save(plain ?: NodePrivateKey.generate(), forgetHosts = false)
    }

    private fun save(key: NodePrivateKey, forgetHosts: Boolean): NodePrivateKey {
        val sealed = Base64.getEncoder().encodeToString(sealer.seal(key.rawValue))
        prefs.edit(commit = true) {
            putString(SEALED_KEY, sealed)
            remove(PLAIN_KEY)
            if (forgetHosts) removeHosts()
        }
        return key
    }

    /** Paired hosts, in the order they were added. */
    val hosts: List<Host>
        @Synchronized get() {
            prefs.getString(HOSTS, null)?.let { saved ->
                return runCatching { KiteJson.decodeFromString(HOST_LIST, saved) }.getOrDefault(emptyList())
            }
            // Earlier versions kept a single Mac.
            val address = prefs.getString(OLD_ADDRESS, null) ?: return emptyList()
            val old = Host(address, prefs.getString(OLD_NAME, null) ?: "Mac", prefs.getString(OLD_DEVICE, null).orEmpty())
            write(listOf(old), address)
            return listOf(old)
        }

    /** The host the app connects to: the one chosen last, or else the first. */
    val current: Host?
        @Synchronized get() {
            val list = hosts
            val address = prefs.getString(CURRENT, null)
            return list.firstOrNull { it.address == address } ?: list.firstOrNull()
        }

    /**
     * Adds a newly paired host and makes it current. An entry for the same
     * computer is replaced, keeping its place and the name given on the phone.
     */
    @Synchronized
    fun add(host: Host): Host {
        val list = hosts
        val earlier = list.filter { it.sameAs(host) }
        val added = host.copy(label = host.label ?: earlier.firstNotNullOfOrNull { it.label })
        val at = list.indexOfFirst { it.sameAs(host) }
        val rest = list.filterNot { it.sameAs(host) }.toMutableList()
        rest.add(if (at < 0) rest.size else minOf(at, rest.size), added)
        write(rest, added.address)
        return added
    }

    @Synchronized
    fun select(address: String) {
        if (hosts.any { it.address == address }) prefs.edit(commit = true) { putString(CURRENT, address) }
    }

    /** Applies [change] to the host at [address], if it is still paired. */
    @Synchronized
    fun update(address: String, change: (Host) -> Host) {
        val list = hosts
        if (list.none { it.address == address }) return
        write(list.map { if (it.address == address) change(it) else it }, prefs.getString(CURRENT, null))
    }

    /** A blank [label], or the host's own name, goes back to the name the host reports. */
    fun rename(address: String, label: String?) = update(address) { host ->
        host.copy(label = label?.trim()?.take(60)?.takeIf { it.isNotEmpty() && it != host.name })
    }

    @Synchronized
    fun remove(address: String) {
        val list = hosts.filterNot { it.address == address }
        val current = prefs.getString(CURRENT, null)?.takeIf { it != address }
        write(list, current ?: list.firstOrNull()?.address)
    }

    private fun write(list: List<Host>, current: String?) = prefs.edit(commit = true) {
        removeHosts()
        if (list.isNotEmpty()) putString(HOSTS, KiteJson.encodeToString(HOST_LIST, list))
        if (current != null) putString(CURRENT, current)
    }

    private fun SharedPreferences.Editor.removeHosts() {
        remove(HOSTS)
        remove(CURRENT)
        remove(OLD_ADDRESS)
        remove(OLD_NAME)
        remove(OLD_DEVICE)
    }

    private companion object {
        const val SEALED_KEY = "key.sealed"
        const val PLAIN_KEY = "key"
        const val HOSTS = "hosts"
        const val CURRENT = "hosts.current"
        const val OLD_ADDRESS = "mac.address"
        const val OLD_NAME = "mac.name"
        const val OLD_DEVICE = "mac.device"
        val HOST_LIST = ListSerializer(Host.serializer())
    }
}

/** Encrypts and decrypts the phone's key. */
interface Sealer {
    /** Encrypts [plain] with a new key, which replaces the one before. */
    fun seal(plain: ByteArray): ByteArray

    /** Throws [KeyLost] when [sealed] can never be decrypted again. */
    fun open(sealed: ByteArray): ByteArray
}

/** What decrypts the phone's key is gone, for example after the Keystore was reset. */
class KeyLost(cause: Throwable? = null) : Exception("The key that decrypts this phone's key is gone", cause)

/**
 * AES-GCM with a key that the Android Keystore makes and never lets leave the
 * phone, in StrongBox when the phone has it. From Android 9 the key works only
 * while the phone is unlocked.
 */
class KeystoreSealer(private val alias: String = "kite.key") : Sealer {
    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, create())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size <= IV_BYTES) throw KeyLost()
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val secret = try {
            keyStore.getKey(alias, null) as SecretKey?
        } catch (error: UnrecoverableKeyException) {
            throw KeyLost(error)
        }
        if (secret == null) throw KeyLost()
        try {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (error: KeyPermanentlyInvalidatedException) {
            throw KeyLost(error)
        } catch (error: AEADBadTagException) {
            throw KeyLost(error)
        }
    }

    /** A new key under [alias], replacing any earlier one. */
    private fun create(): SecretKey {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generate(strongBox = true)
            } catch (unavailable: ProviderException) {
                // No StrongBox, or it refused the key: the TEE holds it instead.
            }
        }
        return generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            spec.setUnlockedDeviceRequired(true)
            spec.setIsStrongBoxBacked(strongBox)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(spec.build())
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val AES_GCM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
