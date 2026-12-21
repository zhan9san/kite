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
    private val mac = Host("tc1mac", "Jack's Mac", "d1", "id1")
    private val other = Host("tc1other", "Linux box", "d2", "id2")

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
        Store(prefs, FakeSealer()).add(mac)
        val sealer = FakeSealer()
        val store = Store(prefs, sealer)
        assertArrayEquals(old.rawValue, store.key.rawValue)
        assertNull(prefs.getString("key", null))
        assertNotNull(prefs.getString("key.sealed", null))
        assertEquals(listOf(mac), store.hosts)
        assertArrayEquals(old.rawValue, Store(prefs, sealer).key.rawValue)
    }

    @Test
    fun lostKeyIsReplacedAndEveryHostForgotten() {
        val prefs = MapPrefs()
        val sealer = FakeSealer()
        val first = Store(prefs, sealer)
        val old = first.key
        first.add(mac)
        first.add(other)
        sealer.lost = true
        val store = Store(prefs, sealer)
        val replaced = store.key
        assertFalse(old.rawValue.contentEquals(replaced.rawValue))
        assertEquals(emptyList<Host>(), store.hosts)
        assertNull(store.current)
        sealer.lost = false
        assertArrayEquals(replaced.rawValue, Store(prefs, sealer).key.rawValue)
    }

    @Test
    fun otherFailuresKeepTheKeyAndTheHosts() {
        val prefs = MapPrefs()
        val sealer = FakeSealer()
        val first = Store(prefs, sealer)
        val old = first.key
        first.add(mac)
        val before = prefs.values.toMap()
        sealer.failure = IllegalStateException("Keystore busy")
        assertThrows(IllegalStateException::class.java) { Store(prefs, sealer).key }
        assertEquals(before, prefs.values)
        sealer.failure = null
        val store = Store(prefs, sealer)
        assertArrayEquals(old.rawValue, store.key.rawValue)
        assertEquals(listOf(mac), store.hosts)
    }

    @Test
    fun theSingleMacOfEarlierVersionsBecomesTheFirstHost() {
        val prefs = MapPrefs()
        prefs.values += mapOf("mac.address" to "tc1old", "mac.name" to "Old Mac", "mac.device" to "d0")
        val store = Store(prefs, FakeSealer())
        val old = Host("tc1old", "Old Mac", "d0")
        assertEquals(listOf(old), store.hosts)
        assertEquals(old, store.current)
        assertNull(prefs.getString("mac.address", null))
        assertEquals(listOf(old), Store(prefs, FakeSealer()).hosts)
    }

    @Test
    fun addingMakesTheHostCurrentAndSelectingSwitches() {
        val prefs = MapPrefs()
        val store = Store(prefs, FakeSealer())
        assertNull(store.current)
        store.add(mac)
        store.add(other)
        assertEquals(listOf(mac, other), store.hosts)
        assertEquals(other, store.current)
        store.select(mac.address)
        assertEquals(mac, Store(prefs, FakeSealer()).current)
        store.select("tc1unknown")
        assertEquals(mac, store.current)
    }

    @Test
    fun pairingTheSameComputerAgainReplacesItsEntry() {
        val store = Store(MapPrefs(), FakeSealer())
        store.add(mac)
        store.add(other)
        store.rename(mac.address, "Desk")
        // A new address, after the Mac's Tailcat key was lost: matched by its host ID.
        val moved = mac.copy(address = "tc1moved", device = "d3")
        assertEquals("Desk", store.add(moved).label)
        assertEquals(listOf(moved.copy(label = "Desk"), other), store.hosts)
        assertEquals("tc1moved", store.current?.address)
        // A new host ID with the same address, after Kite's settings were lost: matched by address.
        val reset = other.copy(id = "id9")
        store.add(reset)
        assertEquals(listOf(moved.copy(label = "Desk"), reset), store.hosts)
        // An older daemon sends no host ID.
        val older = Host("tc1older", "Older Mac", "d4")
        store.add(older)
        store.add(older.copy(name = "Older Mac 2"))
        assertEquals(3, store.hosts.size)
        assertEquals("Older Mac 2", store.hosts.last().name)
    }

    @Test
    fun renamingAndUpdating() {
        val store = Store(MapPrefs(), FakeSealer())
        store.add(mac)
        store.rename(mac.address, "  Desk  ")
        assertEquals("Desk", store.current?.shownName)
        store.update(mac.address) { it.copy(name = "Jack's MacBook") }
        assertEquals("Desk", store.current?.shownName)
        assertEquals("Jack's MacBook", store.current?.name)
        store.rename(mac.address, " ")
        assertEquals("Jack's MacBook", store.current?.shownName)
        store.rename(mac.address, "Jack's MacBook")
        assertNull(store.current?.label)
        store.update("tc1unknown") { it.copy(name = "nobody") }
        assertEquals(1, store.hosts.size)
    }

    @Test
    fun removingTheCurrentHostSelectsAnother() {
        val prefs = MapPrefs()
        val store = Store(prefs, FakeSealer())
        store.add(mac)
        store.add(other)
        store.remove(mac.address)
        assertEquals(other, store.current)
        store.add(mac)
        store.select(other.address)
        store.remove(other.address)
        assertEquals(mac, store.current)
        store.remove(mac.address)
        assertEquals(emptyList<Host>(), store.hosts)
        assertNull(store.current)
        assertEquals(emptyList<Host>(), Store(prefs, FakeSealer()).hosts)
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
