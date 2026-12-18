package com.saltnote.bridge

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption

private const val MAX_PDF_BYTES = 100L * 1024 * 1024

/** Opens the content URI bound to this material. Call on an I/O thread. */
fun SaltNoteClient.openPdfReaderFromContentUri(
    resolver: ContentResolver,
    materialId: String,
    boundUri: String,
    expectedHash: String? = null,
): ReaderSessionDto = withPdfReaderContentStage(resolver, materialId, boundUri) { path ->
    openPdfReader(materialId, expectedHash, path)
}

/** Stages a fresh read of the bound URI for opening, citation, or excerpt commit. Call on an I/O thread. */
fun <T> SaltNoteClient.withPdfReaderContentStage(
    resolver: ContentResolver,
    materialId: String,
    boundUri: String,
    action: (String) -> T,
): T {
    val path = preparePdfReaderStage(materialId, boundUri)
    try {
        val stream = resolver.openInputStream(Uri.parse(boundUri))
            ?: throw ReaderException("file_missing", "The bound PDF is unavailable")
        stream.use { input ->
            Files.newOutputStream(
                File(path).toPath(), StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
            ).use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_PDF_BYTES) {
                        throw ReaderException("input_limit_exceeded", "The PDF file exceeds 100 MiB")
                    }
                    output.write(buffer, 0, count)
                }
            }
        }
        return action(path)
    } catch (_: SecurityException) {
        throw ReaderException("permission_denied", "Permission to read the bound PDF was denied")
    } catch (_: FileNotFoundException) {
        throw ReaderException("file_missing", "The bound PDF is unavailable")
    } catch (_: IOException) {
        throw ReaderException("internal", "Could not stage the bound PDF")
    } finally {
        discardPdfReaderStage(path)
    }
}
