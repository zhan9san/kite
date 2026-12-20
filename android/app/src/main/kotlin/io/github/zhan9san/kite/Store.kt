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

/** The paired Mac. */
data class Mac(val address: String, val name: String, val device: String)

/**
 * The phone's Tailcat key and its paired Mac, in app-private storage that is
 * left out of backups. The key is stored only as [sealer] encrypted it.
 */
class Store(private val prefs: SharedPreferences, private val sealer: Sealer) {
    constructor(context: Context) : this(context.getSharedPreferences("kite", Context.MODE_PRIVATE), KeystoreSealer())

    private var loaded: NodePrivateKey? = null

    /**
     * This phone's identity, created once. The Mac allows only this key. If it
     * can no longer be decrypted, a new key replaces it and the Mac is
     * forgotten, since the Mac would refuse the new key.
     */
    val key: NodePrivateKey
        @Synchronized get() = loaded ?: load().also { loaded = it }

    private fun load(): NodePrivateKey {
        val sealed = prefs.getString(SEALED_KEY, null)
        if (sealed != null) {
            val raw = try {
                sealer.open(Base64.getDecoder().decode(sealed))
            } catch (lost: KeyLost) {
                return save(NodePrivateKey.generate(), forgetMac = true)
            }
            return NodePrivateKey(raw)
        }
        // Earlier versions kept the key unencrypted.
        val plain = prefs.getString(PLAIN_KEY, null)?.let { NodePrivateKey(Base64.getDecoder().decode(it)) }
        return save(plain ?: NodePrivateKey.generate(), forgetMac = false)
    }

    private fun save(key: NodePrivateKey, forgetMac: Boolean): NodePrivateKey {
        val sealed = Base64.getEncoder().encodeToString(sealer.seal(key.rawValue))
        prefs.edit(commit = true) {
            putString(SEALED_KEY, sealed)
            remove(PLAIN_KEY)
            if (forgetMac) removeMac()
        }
        return key
    }

    var mac: Mac?
        get() {
            val address = prefs.getString("mac.address", null) ?: return null
            return Mac(address, prefs.getString("mac.name", null) ?: "Mac", prefs.getString("mac.device", null).orEmpty())
        }
        set(value) = prefs.edit(commit = true) {
            if (value == null) {
                removeMac()
            } else {
                putString("mac.address", value.address)
                putString("mac.name", value.name)
                putString("mac.device", value.device)
            }
        }

    private fun SharedPreferences.Editor.removeMac() {
        remove("mac.address")
        remove("mac.name")
        remove("mac.device")
    }

    private companion object {
        const val SEALED_KEY = "key.sealed"
        const val PLAIN_KEY = "key"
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
