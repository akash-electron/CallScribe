package com.callscribe.app.selfadb

import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AdbWireTest {
    @Test fun packetRoundTripAndTruncatedCorruptOrOversizedPacketsAreRejected() {
        val packet = AdbPacket(0x4e584e43, 1, 2, "test".toByteArray())
        val bytes = AdbWire.encode(packet)
        assertArrayEquals(packet.payload, AdbWire.decode(DataInputStream(bytes.inputStream())).payload)
        assertThrows(Exception::class.java) { AdbWire.decode(DataInputStream(bytes.copyOf(25).inputStream())) }
        val corrupt = bytes.clone().also { it[20] = 0 }
        assertThrows(IllegalArgumentException::class.java) { AdbWire.decode(DataInputStream(corrupt.inputStream())) }
        val oversized = bytes.clone().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(12, Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { AdbWire.decode(DataInputStream(oversized.inputStream())) }
    }
    @Test fun pairingHeaderRejectsWrongTypesAndUnboundedPayloads() {
        val invalid = ByteBuffer.allocate(6).put(1).put(1).putInt(Int.MAX_VALUE).array()
        assertThrows(IllegalArgumentException::class.java) { AdbPairing.read(DataInputStream(invalid.inputStream()), 1) }
        assertThrows(IllegalArgumentException::class.java) { AdbPairing.read(DataInputStream(invalid.inputStream()), 0) }
    }
    @Test fun generatedIdentityCertificateVerifiesWithItsOwnPublicKey() {
        val pair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = AdbIdentity.selfSigned(pair)
        cert.verify(pair.public); cert.checkValidity()
        assertEquals(2048, (cert.publicKey as java.security.interfaces.RSAPublicKey).modulus.bitLength())
    }
}
