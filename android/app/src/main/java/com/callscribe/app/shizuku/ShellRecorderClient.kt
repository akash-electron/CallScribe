package com.callscribe.app.shizuku

import java.io.File

/** Both transports use the same shell AudioRecord inputs and AAC encoder. */
interface ShellRecorderClient {
    val modeLabel: String
    suspend fun bind()
    suspend fun start(sources: List<Int>, output: File): ShellCaptureStatus
    suspend fun status(): ShellCaptureStatus
    suspend fun stop(): ShellCaptureStatus?
    suspend fun close()
}
