package io.github.zhan9san.kite

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import io.tailcat.NodePrivateKey

/** The paired Mac. */
data class Mac(val address: String, val name: String, val device: String)

/**
 * The phone's Tailcat key and its paired Mac, in app-private storage that is
 * left out of backups.
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("kite", Context.MODE_PRIVATE)

    /** This phone's identity, created once. The Mac allows only this key. */
    val key: NodePrivateKey
        @Synchronized get() {
            prefs.getString("key", null)?.let { return NodePrivateKey(Base64.decode(it, Base64.NO_WRAP)) }
            val created = NodePrivateKey.generate()
            prefs.edit(commit = true) { putString("key", Base64.encodeToString(created.rawValue, Base64.NO_WRAP)) }
            return created
        }

    var mac: Mac?
        get() {
            val address = prefs.getString("mac.address", null) ?: return null
            return Mac(address, prefs.getString("mac.name", null) ?: "Mac", prefs.getString("mac.device", null).orEmpty())
        }
        set(value) = prefs.edit(commit = true) {
            if (value == null) {
                remove("mac.address")
                remove("mac.name")
                remove("mac.device")
            } else {
                putString("mac.address", value.address)
                putString("mac.name", value.name)
                putString("mac.device", value.device)
            }
        }
}
