// SPDX-License-Identifier: Apache-2.0
// Protocol/constants: Copyright 2016 The BoringSSL Authors (Apache-2.0).
// Kotlin implementation for CallScribe; see android/THIRD_PARTY.md.
package com.callscribe.app.selfadb

import net.i2p.crypto.eddsa.math.GroupElement
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

/** BoringSSL-compatible SPAKE2, using CC0 EdDSA-Java constant-time scalar multiplication. */
internal class Spake2(password: ByteArray, private val alice: Boolean = true, random: SecureRandom = SecureRandom()) : AutoCloseable {
    private val params = EdDSANamedCurveTable.getByName("Ed25519")
    private val privateScalar = params.scalarOps.reduce(ByteArray(64).also(random::nextBytes))
    private val passwordHash = MessageDigest.getInstance("SHA-512").digest(password)
    private val passwordScalar = params.scalarOps.reduce(passwordHash).also(::fixPasswordScalar)
    private val maskScalar = divideByEight(passwordScalar)
    private var finished = false
    val message: ByteArray

    init {
        val ephemeral = cofactor(params.b.scalarMultiply(privateScalar))
        val mask = point(if (alice) M else N).scalarMultiply(maskScalar)
        message = ephemeral.add(mask.toCached()).toP3().toByteArray()
    }

    fun finish(peer: ByteArray): ByteArray {
        check(!finished); finished = true
        require(peer.size == 32)
        val received = GroupElement(params.curve, peer)
        require(MessageDigest.isEqual(received.toByteArray(), peer)) { "Noncanonical SPAKE2 point" }
        val mask = point(if (alice) N else M).scalarMultiply(maskScalar)
        val unmasked = cofactor(received.sub(mask.toCached()).toP3())
        val shared = GroupElement(params.curve, unmasked.toByteArray(), true).scalarMultiply(privateScalar).toByteArray()
        require(!MessageDigest.isEqual(shared, ByteArray(32).also { it[0] = 1 })) { "Invalid SPAKE2 point" }
        val hash = MessageDigest.getInstance("SHA-512")
        fun append(value: ByteArray) { hash.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value.size.toLong()).array()); hash.update(value) }
        append(CLIENT); append(SERVER)
        append(if (alice) message else peer); append(if (alice) peer else message)
        append(shared); append(passwordHash)
        shared.fill(0)
        return hash.digest()
    }

    private fun point(encoded: String): GroupElement = GroupElement(params.curve,
        cofactor(GroupElement(params.curve, hex(encoded))).toByteArray(), true)
    private fun cofactor(p: GroupElement): GroupElement = p.dbl().toP3().dbl().toP3().dbl().toP3()

    override fun close() { privateScalar.fill(0); passwordHash.fill(0); passwordScalar.fill(0); maskScalar.fill(0) }

    companion object {
        private const val M = "5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"
        private const val N = "10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"
        private val CLIENT = "adb pair client\u0000".toByteArray()
        private val SERVER = "adb pair server\u0000".toByteArray()
        private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        private fun divideByEight(value: ByteArray) = ByteArray(32) { i ->
            (((value[i].toInt() and 255) ushr 3) or (if (i < 31) (value[i + 1].toInt() and 7) shl 5 else 0)).toByte()
        }
        /** Add l, 2l, 4l under masks to clear the bottom three bits, as in BoringSSL. */
        private fun fixPasswordScalar(value: ByteArray) {
            val order = hex("edd3f55c1a631258d69cf7a2def9de1400000000000000000000000000000010")
            repeat(3) { bit ->
                val mask = -((value[0].toInt() ushr bit) and 1)
                var carry = 0
                repeat(32) { i ->
                    val sum = (value[i].toInt() and 255) + ((order[i].toInt() and 255) and mask) + carry
                    value[i] = sum.toByte(); carry = sum ushr 8
                }
                carry = 0
                repeat(32) { i -> val n = (order[i].toInt() and 255) * 2 + carry; order[i] = n.toByte(); carry = n ushr 8 }
            }
            order.fill(0)
        }
    }
}
