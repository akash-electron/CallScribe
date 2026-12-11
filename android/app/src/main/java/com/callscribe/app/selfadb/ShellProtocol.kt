package com.callscribe.app.selfadb

import android.os.Bundle
import android.os.Parcel
import java.io.DataInputStream
import java.io.DataOutputStream

internal object ShellProtocol {
    const val STATUS = 0
    const val START = 1
    const val STOP = 2
    const val MAX_RESPONSE = 65536
    fun send(output: DataOutputStream, bundle: Bundle) {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            val bytes = parcel.marshall(); require(bytes.size <= MAX_RESPONSE)
            output.writeInt(bytes.size); output.write(bytes); output.flush()
        } finally { parcel.recycle() }
    }
    fun receive(input: DataInputStream): Bundle {
        val size = input.readInt(); require(size in 1..MAX_RESPONSE)
        val bytes = ByteArray(size).also(input::readFully)
        val parcel = Parcel.obtain()
        return try { parcel.unmarshall(bytes, 0, bytes.size); parcel.setDataPosition(0); requireNotNull(parcel.readBundle(ShellProtocol::class.java.classLoader)) }
        finally { parcel.recycle() }
    }
}
