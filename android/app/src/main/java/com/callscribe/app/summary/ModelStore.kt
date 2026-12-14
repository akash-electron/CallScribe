package com.callscribe.app.summary

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

// https://huggingface.co/ggerganov/whisper.cpp/raw/main/ggml-{base,small}-q5_1.bin
enum class SpeechModel(val bytes: Long, val sha256: String) {
    BASE(59_707_625, "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"),
    SMALL(190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb");

    val filename get() = "ggml-${name.lowercase()}-q5_1.bin"
    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$filename"
}

internal class ModelStore(private val directory: File, val model: SpeechModel) {
    constructor(context: Context, model: SpeechModel) : this(File(context.noBackupFilesDir, "speech"), model)

    val file = File(directory, model.filename)
    private val partial = File(directory, "${model.filename}.part")
    val installed get() = file.isFile && file.length() == model.bytes
    val offset get() = partial.length().takeIf { it <= model.bytes } ?: 0L

    fun delete() {
        for (target in listOf(file, partial)) check(!target.exists() || target.delete())
    }

    class NoSpace : IOException("Insufficient storage for speech model")

    fun checkSpace(start: Long, available: Long = directory.usableSpace) {
        if (available < model.bytes - start) throw NoSpace()
    }

    suspend fun download(open: suspend (Long, suspend (InputStream, Long) -> Unit) -> Unit,
                         progress: suspend (Long) -> Unit) {
        check(directory.isDirectory || directory.mkdirs())
        val start = offset
        checkSpace(start)
        progress(start)
        if (start < model.bytes) open(start) { input, position ->
            require(position == start || position == 0L)
            java.io.FileOutputStream(partial, position > 0).use { output ->
                if (position != start) checkSpace(position)
                val buffer = ByteArray(64 * 1024)
                var total = position
                while (total < model.bytes) {
                    val count = input.read(buffer)
                    if (count < 0) throw IOException("Incomplete model download")
                    total += count
                    require(total <= model.bytes)
                    output.write(buffer, 0, count)
                    progress(total)
                }
                output.fd.sync()
            }
        }
        if (!verified(partial, model)) {
            partial.delete()
            error("Speech model checksum mismatch")
        }
        progress(model.bytes)
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        fun verified(file: File, model: SpeechModel): Boolean {
            if (!file.isFile || file.length() != model.bytes) return false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { stream ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) } == model.sha256
        }
    }
}
