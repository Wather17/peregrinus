package org.peregrinus.app.data.export

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Bounded, strict UTF-8 stream helpers for local backup SAF I/O.
 *
 * Guarantees:
 * - Caps reads at [maxBytes] inside the stream loop BEFORE allocating beyond the limit.
 * - Rejects malformed or unmappable UTF-8 sequences strictly (no replacement characters).
 * - Maps I/O errors to [BackupErrorCode.STORAGE_ERROR] without leaking partial payloads.
 */
object BackupStreamIo {
    const val CHUNK_SIZE_BYTES: Int = 8 * 1024

    fun readUtf8Bounded(
        inputStream: InputStream,
        maxBytes: Int = BackupJsonCodec.MAX_BACKUP_BYTES,
    ): BackupResult<String> {
        if (maxBytes < 0) {
            return BackupResult.Failure(
                BackupErrorCode.INVALID_VALUE,
                "Limite máximo de backup inválido.",
            )
        }

        val chunkSize = if (maxBytes == 0) 1 else minOf(CHUNK_SIZE_BYTES, maxBytes)
        val chunk = ByteArray(chunkSize)
        val buffer = ByteArrayOutputStream(minOf(chunkSize, 4096))
        var totalRead = 0

        try {
            while (true) {
                val remaining = maxBytes - totalRead
                if (remaining == 0) {
                    // Probe at most 1 byte past maxBytes to detect oversized streams without buffering them.
                    val extra = inputStream.read(chunk, 0, 1)
                    if (extra > 0) {
                        return BackupResult.Failure(
                            BackupErrorCode.PAYLOAD_TOO_LARGE,
                            "O arquivo de backup excede o limite de $maxBytes bytes.",
                        )
                    }
                    break
                }
                val toRead = minOf(chunk.size, remaining)
                val read = inputStream.read(chunk, 0, toRead)
                if (read <= 0) break
                buffer.write(chunk, 0, read)
                totalRead += read
            }
        } catch (error: IOException) {
            return BackupResult.Failure(
                BackupErrorCode.STORAGE_ERROR,
                "Falha ao ler arquivo de backup: ${error.message ?: "erro de E/S"}.",
            )
        }

        val rawBytes = buffer.toByteArray()
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val decoded = decoder.decode(ByteBuffer.wrap(rawBytes)).toString()
            BackupResult.Success(decoded)
        } catch (_: CharacterCodingException) {
            BackupResult.Failure(
                BackupErrorCode.INVALID_SYNTAX,
                "O arquivo de backup não está em UTF-8 válido.",
            )
        }
    }

    fun writeUtf8(
        outputStream: OutputStream,
        content: String,
        maxBytes: Int = BackupJsonCodec.MAX_BACKUP_BYTES,
    ): BackupResult<Unit> {
        if (maxBytes < 0) {
            return BackupResult.Failure(
                BackupErrorCode.INVALID_VALUE,
                "Limite máximo de backup inválido.",
            )
        }

        val encoded = try {
            val encoder = Charsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            encoder.encode(CharBuffer.wrap(content))
        } catch (_: CharacterCodingException) {
            return BackupResult.Failure(
                BackupErrorCode.INVALID_SYNTAX,
                "Conteúdo do backup contém caracteres UTF-8 inválidos.",
            )
        }

        val length = encoded.remaining()
        if (length > maxBytes) {
            return BackupResult.Failure(
                BackupErrorCode.PAYLOAD_TOO_LARGE,
                "O backup excede o limite de $maxBytes bytes.",
            )
        }

        return try {
            outputStream.write(encoded.array(), encoded.arrayOffset() + encoded.position(), length)
            outputStream.flush()
            BackupResult.Success(Unit)
        } catch (error: IOException) {
            BackupResult.Failure(
                BackupErrorCode.STORAGE_ERROR,
                "Falha ao gravar arquivo de backup: ${error.message ?: "erro de E/S"}.",
            )
        }
    }
}
