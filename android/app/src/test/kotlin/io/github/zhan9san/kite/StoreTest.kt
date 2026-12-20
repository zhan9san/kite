package io.github.zhan9san.kite

import android.content.SharedPreferences
import io.tailcat.NodePrivateKey
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class StoreTest {
    private val mac = Mac("tc1mac", "Jack's Mac", "d1")

    @Test
    fun newKeyIsStoredOnlyEncrypted() {
        val prefs = MapPrefs()
        val sealer = FakeSealer()
        val key = Store(prefs, sealer).key
        assertNull(prefs.getString("key", null))
        val sealed = Base64.getDecoder().decode(prefs.getString("key.sealed", null))
        assertFalse(sealed.asList().windowed(key.rawValue.size).contains(key.rawValue.asList()))
        assertArrayEquals(key.rawValue, Store(prefs, sealer).key.rawValue)
    }

    @Test
    fun plainKeyIsEncryptedInPlace() {
        val prefs = MapPrefs()
        val old = NodePrivateKey.generate()
        prefs.values["key"] = Base64.getEncoder().encodeToString(old.rawValue)
        Store(prefs, FakeSealer()).mac = mac
        val sealer = FakeSealer()
        val store = Store(prefs, sealer)
        assertArrayEquals(old.rawValue, store.key.rawValue)
        assertNull(prefs.getString("key", null))
        assertNotNull(prefs.getString("key.sealed", null))
        assertEquals(mac, store.mac)
        assertArrayEquals(old.rawValue, Store(prefs, sealer).key.rawValue)
    }

    @Test
    fun lostKeyIsReplacedAndTheMacForgotten() {
        val prefs = MapPrefs()
        val sealer = FakeSealer()
        val first = Store(prefs, sealer)
        val old = first.key
        first.mac = mac
        sealer.lost = true
        val store = Store(prefs, sealer)
        val replaced = store.key
        assertFalse(old.rawValue.contentEquals(replaced.rawValue))
        assertNull(store.mac)
        sealer.lost = false
        assertArrayEquals(replaced.rawValue, Store(prefs, sealer).key.rawValue)
    }

    @Test
    fun otherFailuresKeepTheKeyAndTheMac() {
        val prefs = MapPrefs()
        val sealer = FakeSealer()
        val first = Store(prefs, sealer)
        val old = first.key
        first.mac = mac
        val before = prefs.values.toMap()
        sealer.failure = IllegalStateException("Keystore busy")
        assertThrows(IllegalStateException::class.java) { Store(prefs, sealer).key }
        assertEquals(before, prefs.values)
        sealer.failure = null
        val store = Store(prefs, sealer)
        assertArrayEquals(old.rawValue, store.key.rawValue)
        assertEquals(mac, store.mac)
    }

    @Test
    fun keyIsDecryptedOnce() {
        val sealer = FakeSealer()
        val store = Store(MapPrefs(), sealer)
        val key = store.key
        sealer.failure = IllegalStateException("not called again")
        assertSame(key, store.key)
        assertEquals(1, sealer.seals)
    }
}

/** Like the Keystore: each seal replaces the key, so only the latest sealed bytes open. */
private class FakeSealer : Sealer {
    var seals = 0
    var lost = false
    var failure: Exception? = null

    override fun seal(plain: ByteArray): ByteArray {
        failure?.let { throw it }
        seals++
        return byteArrayOf(seals.toByte()) + plain.map { (it.toInt() xor 0x5a).toByte() }
    }

    override fun open(sealed: ByteArray): ByteArray {
        failure?.let { throw it }
        if (lost || sealed[0].toInt() != seals) throw KeyLost()
        return sealed.drop(1).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
    }
}

/** SharedPreferences in a map, with only what Store uses. */
private class MapPrefs : SharedPreferences {
    val values = mutableMapOf<String, Any?>()

    override fun getAll(): Map<String, *> = values.toMap()
    override fun getString(key: String?, defValue: String?): String? = values[key] as String? ?: defValue
    override fun getStringSet(key: String?, defValues: Set<String>?): Set<String>? = throw UnsupportedOperationException()
    override fun getInt(key: String?, defValue: Int): Int = throw UnsupportedOperationException()
    override fun getLong(key: String?, defValue: Long): Long = throw UnsupportedOperationException()
    override fun getFloat(key: String?, defValue: Float): Float = throw UnsupportedOperationException()
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = throw UnsupportedOperationException()
    override fun contains(key: String?): Boolean = key in values
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val puts = mutableMapOf<String, Any?>()
        private val removes = mutableSetOf<String>()

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            puts[key!!] = value
            return this
        }

        override fun putStringSet(key: String?, values: Set<String>?) = throw UnsupportedOperationException()
        override fun putInt(key: String?, value: Int) = throw UnsupportedOperationException()
        override fun putLong(key: String?, value: Long) = throw UnsupportedOperationException()
        override fun putFloat(key: String?, value: Float) = throw UnsupportedOperationException()
        override fun putBoolean(key: String?, value: Boolean) = throw UnsupportedOperationException()
        override fun remove(key: String?): SharedPreferences.Editor {
            removes += key!!
            return this
        }

        override fun clear() = throw UnsupportedOperationException()

        override fun commit(): Boolean {
            removes.forEach { values.remove(it) }
            values.putAll(puts)
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
