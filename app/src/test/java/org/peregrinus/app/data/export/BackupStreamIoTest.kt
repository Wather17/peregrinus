package org.peregrinus.app.data.export

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupStreamIoTest {
    @Test
    fun readAndWriteValidUtf8WithinLimitRoundTrip() {
        val text = "{\"msg\":\"Plano de leitura — café ☕\"}"
        val out = ByteArrayOutputStream()
        val writeResult = BackupStreamIo.writeUtf8(out, text, maxBytes = 128)
        assertTrue(writeResult is BackupResult.Success)

        val readResult = BackupStreamIo.readUtf8Bounded(ByteArrayInputStream(out.toByteArray()), maxBytes = 128)
        assertEquals(text, (readResult as BackupResult.Success).value)
    }

    @Test
    fun readAcceptsExactMaxBytesAndRejectsOversizedBeforeBufferingWholeStream() {
        val exact = ByteArray(BackupJsonCodec.MAX_BACKUP_BYTES) { 'a'.code.toByte() }
        val exactResult = BackupStreamIo.readUtf8Bounded(ByteArrayInputStream(exact))
        assertEquals(BackupJsonCodec.MAX_BACKUP_BYTES, (exactResult as BackupResult.Success).value.length)

        var bytesPulled = 0
        val infiniteStream = object : InputStream() {
            override fun read(): Int {
                bytesPulled++
                return 'a'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                bytesPulled += len
                for (i in off until off + len) b[i] = 'a'.code.toByte()
                return len
            }
        }
        val oversized = BackupStreamIo.readUtf8Bounded(infiniteStream, maxBytes = 64) as BackupResult.Failure
        assertEquals(BackupErrorCode.PAYLOAD_TOO_LARGE, oversized.code)
        // Must never pull beyond maxBytes + 1 probe byte.
        assertEquals(65, bytesPulled)
    }

    @Test
    fun readRejectsMalformedUtf8Strictly() {
        val invalidUtf8 = byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28.toByte(), '}'.code.toByte())
        val result = BackupStreamIo.readUtf8Bounded(ByteArrayInputStream(invalidUtf8), maxBytes = 32) as BackupResult.Failure
        assertEquals(BackupErrorCode.INVALID_SYNTAX, result.code)
    }

    @Test
    fun readRejectsTruncatedMultibyteUtf8AtEndOfStream() {
        val truncated = byteArrayOf(0xE2.toByte(), 0x98.toByte())
        val result = BackupStreamIo.readUtf8Bounded(ByteArrayInputStream(truncated), maxBytes = 32) as BackupResult.Failure
        assertEquals(BackupErrorCode.INVALID_SYNTAX, result.code)
    }

    @Test
    fun writeRejectsOversizedWithoutWritingAndMapsIoErrorsToStorageError() {
        var wrote = false
        val trackingOut = object : OutputStream() {
            override fun write(b: Int) {
                wrote = true
            }
        }
        val tooBig = BackupStreamIo.writeUtf8(trackingOut, "0123456789", maxBytes = 5) as BackupResult.Failure
        assertEquals(BackupErrorCode.PAYLOAD_TOO_LARGE, tooBig.code)
        assertTrue(!wrote)

        val failingIn = object : InputStream() {
            override fun read(): Int = throw IOException("boom read")
        }
        val readErr = BackupStreamIo.readUtf8Bounded(failingIn, maxBytes = 64) as BackupResult.Failure
        assertEquals(BackupErrorCode.STORAGE_ERROR, readErr.code)

        val failingOut = object : OutputStream() {
            override fun write(b: Int) = throw IOException("boom write")
        }
        val writeErr = BackupStreamIo.writeUtf8(failingOut, "{}", maxBytes = 64) as BackupResult.Failure
        assertEquals(BackupErrorCode.STORAGE_ERROR, writeErr.code)
    }
}
