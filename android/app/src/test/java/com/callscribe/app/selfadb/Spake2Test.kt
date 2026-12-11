package com.callscribe.app.selfadb

import org.junit.Assert.*
import org.junit.Test

class Spake2Test {
    @Test fun bothRolesDeriveTheSameKeyWithCofactorCorrection() {
        repeat(4) {
            val password = "test-only pairing input $it".toByteArray()
            Spake2(password).use { alice -> Spake2(password, alice = false).use { bob ->
                assertArrayEquals(alice.finish(bob.message), bob.finish(alice.message))
            } }
        }
    }
    @Test fun wrongPasswordDoesNotAuthenticate() {
        Spake2("first".toByteArray()).use { alice -> Spake2("different".toByteArray(), alice = false).use { bob ->
            assertFalse(java.security.MessageDigest.isEqual(alice.finish(bob.message), bob.finish(alice.message)))
        } }
    }
    @Test fun rejectsInvalidOrReusedExchanges() {
        Spake2("test".toByteArray()).use { alice ->
            assertThrows(IllegalArgumentException::class.java) { alice.finish(ByteArray(31)) }
            assertThrows(IllegalStateException::class.java) { alice.finish(ByteArray(32)) }
        }
    }
}
