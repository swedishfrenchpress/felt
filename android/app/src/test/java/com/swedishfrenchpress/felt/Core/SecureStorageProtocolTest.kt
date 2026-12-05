package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Protocols.SecureStorage
import com.swedishfrenchpress.felt.Core.Protocols.deleteMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.deleteNostrPrivateKey
import com.swedishfrenchpress.felt.Core.Protocols.hasMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.hasNostrPrivateKey
import com.swedishfrenchpress.felt.Core.Protocols.loadMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.loadNostrPrivateKey
import com.swedishfrenchpress.felt.Core.Protocols.saveMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.saveNostrPrivateKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureStorageProtocolTest {
    @Test
    fun mnemonicConvenienceMethodsUseSwiftCompatibleKey() {
        val storage = MemorySecureStorage()

        assertFalse(storage.hasMnemonic())
        assertNull(storage.loadMnemonic())

        storage.saveMnemonic("abandon abandon")

        assertTrue(storage.hasMnemonic())
        assertEquals("abandon abandon", storage.loadMnemonic())

        storage.deleteMnemonic()

        assertFalse(storage.hasMnemonic())
        assertNull(storage.loadMnemonic())
    }

    @Test
    fun nostrPrivateKeyConvenienceMethodsUseSwiftCompatibleKey() {
        val storage = MemorySecureStorage()

        storage.saveNostrPrivateKey("abcdef")

        assertTrue(storage.hasNostrPrivateKey())
        assertEquals("abcdef", storage.loadNostrPrivateKey())

        storage.deleteNostrPrivateKey()

        assertFalse(storage.hasNostrPrivateKey())
        assertNull(storage.loadNostrPrivateKey())
    }

    private class MemorySecureStorage : SecureStorage {
        private val values = mutableMapOf<String, String>()

        override fun loadString(key: String): String? = values[key]
        override fun saveString(key: String, value: String) {
            values[key] = value
        }

        override fun delete(key: String) {
            values.remove(key)
        }

        override fun contains(key: String): Boolean = key in values
    }
}
