package com.callscribe.app.enhance

import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.roundToInt

/** Small JVM-only RIFF reader; accepts integer PCM 16/24/32 and IEEE float32 WAVs. */
internal class WavReader(file: File) : AutoCloseable {
    private val input = RandomAccessFile(file, "r")
    private val pcm: DataInputStream
    val sampleRate: Int
    val channels: Int
    val frames: Long
    private val bits: Int
    private val format: Int
    private var remaining: Long

    init {
        try {
            require(input.readTag() == "RIFF") { "Expected a RIFF WAV" }
            val riffEnd = input.readU32() + 8
            require(riffEnd <= input.length() && input.readTag() == "WAVE") { "Incomplete WAV" }
            var rate = 0; var count = 0; var depth = 0; var encoding = 0
            var dataStart = -1L; var dataSize = 0L
            while (input.filePointer + 8 <= riffEnd) {
                val tag = input.readTag()
                val size = input.readU32()
                val start = input.filePointer
                require(size <= riffEnd - start) { "Incomplete WAV chunk" }
                if (tag == "fmt ") {
                    require(size >= 16)
                    encoding = input.readU16(); count = input.readU16(); rate = input.readU32().toInt()
                    input.skipBytes(6); depth = input.readU16()
                    if (encoding == 0xfffe && size >= 40) {
                        input.seek(start + 24); encoding = input.readU16()
                    }
                } else if (tag == "data" && dataStart < 0) {
                    dataStart = start; dataSize = size
                }
                input.seek(start + size + (size and 1))
            }
            require(rate in 8_000..192_000 && count in 1..2 && dataStart >= 0) { "Unsupported WAV layout" }
            require((encoding == 1 && depth in setOf(16, 24, 32)) || (encoding == 3 && depth == 32)) { "Unsupported WAV PCM format" }
            require(dataSize % (count * depth / 8) == 0L) { "Incomplete PCM frame" }
            sampleRate = rate; channels = count; bits = depth; format = encoding
            remaining = dataSize; frames = dataSize / (channels * bits / 8)
            pcm = DataInputStream(file.inputStream().apply { channel.position(dataStart) }.buffered(64 * 1024))
            input.close()
        } catch (failure: Exception) { input.close(); throw failure }
    }

    fun read(buffer: FloatArray): Int {
        val count = minOf(buffer.size.toLong(), remaining / (bits / 8)).toInt()
        require(count % channels == 0)
        for (i in 0 until count) {
            buffer[i] = when {
                format == 3 -> Float.fromBits(pcm.readU32().toInt()).also { require(it.isFinite()) { "Non-finite PCM" } }
                bits == 16 -> pcm.readU16().toShort() / 32768f
                bits == 24 -> {
                    val value = pcm.readUnsignedByte() or (pcm.readUnsignedByte() shl 8) or (pcm.readUnsignedByte() shl 16)
                    (value shl 8 shr 8) / 8388608f
                }
                else -> pcm.readU32().toInt() / 2147483648f
            }
        }
        remaining -= count * (bits / 8)
        return count
    }

    override fun close() = pcm.close()
}

/** PCM16 output avoids lossy encoder overshoot after the final 0.9 peak limiter. */
internal class WavWriter(private val file: File, private val rate: Int, private val channels: Int) : AutoCloseable {
    private val output = BufferedOutputStream(file.outputStream(), 64 * 1024)
    private var samples = 0L

    init { require(rate in 8_000..192_000 && channels in 1..2); output.write(ByteArray(44)) }

    fun write(buffer: FloatArray, count: Int = buffer.size, ceiling: Double = 1.0) {
        val bound = minOf(32767, (ceiling * 32768).toInt())
        for (i in 0 until count) {
            val value = (buffer[i] * 32768.0).roundToInt().coerceIn(-bound, bound)
            output.write(value and 255); output.write((value shr 8) and 255)
        }
        samples += count
        require(samples * 2 <= 0xffff_ffffL - 36) { "WAV exceeds RIFF size limit" }
    }

    override fun close() {
        output.close()
        RandomAccessFile(file, "rw").use { header ->
            fun u16(value: Int) { header.write(value and 255); header.write(value shr 8 and 255) }
            fun u32(value: Long) { repeat(4) { header.write((value shr (it * 8)).toInt() and 255) } }
            header.writeBytes("RIFF"); u32(36 + samples * 2); header.writeBytes("WAVEfmt "); u32(16)
            u16(1); u16(channels); u32(rate.toLong()); u32(rate.toLong() * channels * 2)
            u16(channels * 2); u16(16); header.writeBytes("data"); u32(samples * 2)
        }
    }
}

private fun RandomAccessFile.readTag() = ByteArray(4).also { readFully(it) }.toString(Charsets.US_ASCII)
private fun RandomAccessFile.readU16() = readUnsignedByte() or (readUnsignedByte() shl 8)
private fun RandomAccessFile.readU32(): Long = readU16().toLong() or (readU16().toLong() shl 16)
private fun DataInputStream.readU16() = readUnsignedByte() or (readUnsignedByte() shl 8)
private fun DataInputStream.readU32(): Long = readU16().toLong() or (readU16().toLong() shl 16)
