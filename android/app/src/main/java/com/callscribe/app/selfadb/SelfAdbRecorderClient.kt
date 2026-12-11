package com.callscribe.app.selfadb

import android.net.LocalSocket
import android.os.ParcelFileDescriptor
import com.callscribe.app.shizuku.ShellCaptureStatus
import com.callscribe.app.shizuku.ShellRecorderClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

internal class HelperConnection(private val socket: LocalSocket) : AutoCloseable {
    private val mutex = Mutex()
    private val input = DataInputStream(socket.inputStream)
    private val output = DataOutputStream(socket.outputStream)
    @Volatile private var closed = false
    suspend fun command(kind: Int, sources: List<Int> = emptyList(), file: File? = null): android.os.Bundle = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!closed)
            try {
                if (file != null) {
                    file.parentFile?.mkdirs()
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE).use { fd ->
                        socket.setFileDescriptorsForSend(arrayOf(fd.fileDescriptor))
                        try { output.writeByte(kind); output.flush() } finally { socket.setFileDescriptorsForSend(null) }
                        output.writeInt(sources.size); sources.forEach(output::writeInt); output.flush()
                    }
                } else { output.writeByte(kind); output.flush() }
                ShellProtocol.receive(input).also { require(it.getInt("uid") == 2000) }
            } catch (failure: Exception) { close(); throw failure }
        }
    }
    override fun close() { closed = true; runCatching { socket.close() } }
}

class SelfAdbRecorderClient : ShellRecorderClient {
    override val modeLabel = "Built-in call audio"
    private var helper: HelperConnection? = null
    override suspend fun bind() { helper = SelfAdbController.acquire(this) }
    override suspend fun start(sources: List<Int>, output: File): ShellCaptureStatus =
        ShellCaptureStatus.from(checkNotNull(helper).command(ShellProtocol.START, sources, output))
    override suspend fun status(): ShellCaptureStatus = ShellCaptureStatus.from(checkNotNull(helper).command(ShellProtocol.STATUS))
    override suspend fun stop(): ShellCaptureStatus? = runCatching { helper?.command(ShellProtocol.STOP)?.let(ShellCaptureStatus::from) }.getOrNull()
    override suspend fun close() { stop(); helper = null; SelfAdbController.release(this) }
}
