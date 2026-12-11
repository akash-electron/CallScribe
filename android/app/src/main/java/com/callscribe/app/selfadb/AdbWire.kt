// SPDX-License-Identifier: Apache-2.0
// ADB packet constants/protocol: Android Open Source Project, packages/modules/adb.
package com.callscribe.app.selfadb

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class AdbPacket(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

/** Minimal TLS-only ADB transport: a single bounded shell stream used to bootstrap our helper. */
internal class AdbWire(private val port: Int, private val identity: AdbIdentity, private val pin: ByteArray) : AutoCloseable {
    private var socket: Socket = AdbTls.tcp(port)
    private var input = DataInputStream(socket.getInputStream())
    private var output = DataOutputStream(socket.getOutputStream())
    init {
        try {
            send(AdbPacket(CNXN, 0x01000001, MAX_PAYLOAD, "host::\u0000".toByteArray()))
            val request = receive()
            check(request.command == STLS) { "Local ADB requires TLS pairing" }
            send(AdbPacket(STLS, 0x01000000, 0, byteArrayOf()))
            socket = AdbTls.wrap(socket, port, identity, pin)
            input = DataInputStream(socket.getInputStream()); output = DataOutputStream(socket.getOutputStream())
            check(receive().command == CNXN) { "Local ADB authorization required" }
        } catch (failure: Exception) { socket.close(); throw failure }
    }
    fun shell(command: String, stdin: ByteArray = byteArrayOf()) {
        require(command.length <= 4096 && '\u0000' !in command)
        send(AdbPacket(OPEN, 1, 0, "shell:$command\u0000".toByteArray()))
        var remote = 0
        var receivedBytes = 0
        var sentInput = false
        while (true) {
            val packet = receive()
            require(packet.arg1 == 1)
            when (packet.command) {
                OKAY -> {
                    remote = packet.arg0
                    if (!sentInput && stdin.isNotEmpty()) { send(AdbPacket(WRTE, 1, remote, stdin)); sentInput = true }
                }
                WRTE -> {
                    require(remote == packet.arg0)
                    receivedBytes += packet.payload.size; require(receivedBytes <= 8192)
                    send(AdbPacket(OKAY, 1, remote, byteArrayOf()))
                }
                CLSE -> { send(AdbPacket(CLSE, 1, packet.arg0, byteArrayOf())); return }
                else -> error("Unexpected ADB stream packet")
            }
        }
    }
    private fun send(packet: AdbPacket) { output.write(encode(packet)); output.flush() }
    private fun receive(): AdbPacket = decode(input)
    override fun close() { socket.close() }

    companion object {
        const val MAX_PAYLOAD = 1_048_576
        private const val CNXN = 0x4e584e43
        private const val STLS = 0x534c5453
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43
        internal fun encode(packet: AdbPacket): ByteArray {
            require(packet.payload.size <= MAX_PAYLOAD)
            val checksum = packet.payload.sumOf { it.toInt() and 255 }
            return ByteBuffer.allocate(24 + packet.payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(packet.command).putInt(packet.arg0).putInt(packet.arg1).putInt(packet.payload.size)
                .putInt(checksum).putInt(packet.command xor -1).put(packet.payload).array()
        }
        internal fun decode(input: DataInputStream): AdbPacket {
            val header = ByteBuffer.wrap(ByteArray(24).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val command = header.int; val arg0 = header.int; val arg1 = header.int; val length = header.int
            val checksum = header.int; val magic = header.int
            require(magic == command xor -1 && length in 0..MAX_PAYLOAD)
            val payload = ByteArray(length).also(input::readFully)
            require(checksum == 0 || checksum == payload.sumOf { it.toInt() and 255 })
            return AdbPacket(command, arg0, arg1, payload)
        }
    }
}
