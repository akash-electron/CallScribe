package com.callscribe.app.selfadb

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Binder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.Keep
import com.callscribe.app.shizuku.ShellAudioContext
import com.callscribe.app.shizuku.ShellRecorderService
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/** app_process entry point. Auth secret arrives on stdin, never in argv, files, diagnostics or logcat. */
@Keep
object ShellMain {
    @JvmStatic fun main(args: Array<String>) {
        try { serve(args) } catch (_: Throwable) { /* App detects EOF and falls back. Never print secrets/errors. */ }
        kotlin.system.exitProcess(0)
    }
    private fun serve(args: Array<String>) {
        require(Process.myUid() == 2000 && args.size == 2 && args[0].matches(Regex("callscribe-[a-f0-9]{32}")))
        val appUid = args[1].toInt(); require(appUid >= 10000)
        val token = ByteArray(32).also { DataInputStream(System.`in`).readFully(it) }
        if (Looper.myLooper() == null) Looper.prepareMainLooper()
        ShellAudioContext.create()
        LocalSocket().use { socket ->
            socket.connect(LocalSocketAddress(args[0], LocalSocketAddress.Namespace.ABSTRACT))
            require(socket.peerCredentials.uid == appUid)
            val input = DataInputStream(socket.inputStream)
            val output = DataOutputStream(socket.outputStream)
            try { output.write(token); output.flush() } finally { token.fill(0) }
            require(input.readInt() == 1)
            val recorder = ShellRecorderService()
            val owner = Binder()
            try {
                while (true) {
                    val command = input.readUnsignedByte()
                    val descriptors = socket.ancillaryFileDescriptors.orEmpty()
                    val result = when (command) {
                        ShellProtocol.START -> {
                            require(descriptors.size == 1)
                            val fd = try { ParcelFileDescriptor.dup(descriptors[0]) }
                            finally { descriptors.forEach { android.system.Os.close(it) } }
                            try {
                                val count = input.readInt(); require(count in 1..4)
                                val sources = IntArray(count) { input.readInt() }
                                recorder.start(sources, fd, 48_000, owner)
                            } catch (failure: Exception) { fd.close(); throw failure }
                        }
                        ShellProtocol.STATUS -> { require(descriptors.isEmpty()); recorder.status }
                        ShellProtocol.STOP -> { require(descriptors.isEmpty()); recorder.stop() }
                        else -> error("Invalid local command")
                    }
                    result.putInt("uid", Process.myUid())
                    ShellProtocol.send(output, result)
                }
            } finally { recorder.stop() }
        }
    }
}
