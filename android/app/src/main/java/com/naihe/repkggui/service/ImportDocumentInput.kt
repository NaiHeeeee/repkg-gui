package com.naihe.repkggui.service

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlinx.coroutines.CancellationException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

internal fun openImportDocument(
    resolver: ContentResolver,
    uri: Uri,
    signal: CancellationSignal,
    isCancelled: () -> Boolean
): InputStream {
    val asset = resolver.openAssetFileDescriptor(uri, "r", signal) ?: throw IOException(uri.toString())
    val stream = try {
        asset.createInputStream()
    } catch (error: Exception) {
        asset.close()
        throw error
    }
    return object : FilterInputStream(stream) {
        private val poll = arrayOf(StructPollfd().apply {
            fd = asset.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        })

        private fun waitForInput() = waitForImportInput(isCancelled) {
            try {
                Os.poll(poll, 200) > 0
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.EINTR) throw IOException(error)
                false
            }
        }

        override fun read(): Int {
            waitForInput()
            return super.read()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            waitForInput()
            return super.read(buffer, offset, length)
        }
    }
}

internal fun waitForImportInput(isCancelled: () -> Boolean, pollReady: () -> Boolean) {
    while (!isCancelled()) {
        if (pollReady() && !isCancelled()) return
    }
    throw CancellationException("Import cancelled")
}
