package dev.pocketpc.core.storage

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class PocketArchiveEntry(
    val path: String,
    val name: String,
    val directory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long,
    val lastModified: Long,
)

data class PocketArchiveListing(
    val entries: List<PocketArchiveEntry>,
    val truncated: Boolean,
    val charsetName: String,
)

data class PocketArchiveExtraction(
    val folderName: String,
    val folderUri: String,
    val files: Int,
    val skipped: Int,
)

/**
 * Streaming ZIP support for the "Compactados" program.
 *
 * Archives are read through the Storage Access Framework, so they are always
 * processed as a stream (no random access, no temporary full copy). Entry
 * paths are validated against "zip slip" before anything is written.
 */
class PocketArchiveRepository(private val context: Context) {

    suspend fun list(
        uriString: String,
        maxEntries: Int = MAX_LISTED_ENTRIES,
    ): Result<PocketArchiveListing> =
        withContext(Dispatchers.IO) {
            runCatching {
                withZipCharsetFallback { charset ->
                    val entries = mutableListOf<PocketArchiveEntry>()
                    var truncated = false
                    openZip(uriString, charset).use { zip ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val entry = zip.nextEntry ?: break
                            if (entries.size >= maxEntries) {
                                truncated = true
                                break
                            }
                            val segments =
                                safeArchiveEntrySegments(entry.name)
                                    ?: continue
                            entries += PocketArchiveEntry(
                                path = segments.joinToString("/"),
                                name = segments.last(),
                                directory = entry.isDirectory,
                                sizeBytes = entry.size,
                                compressedBytes = entry.compressedSize,
                                lastModified = entry.time,
                            )
                        }
                    }
                    PocketArchiveListing(
                        entries = entries,
                        truncated = truncated,
                        charsetName = charset.name(),
                    )
                }
            }
        }

    /**
     * Extracts every entry into a new folder next to the archive.
     * [onProgress] receives the number of files written and the current path.
     */
    suspend fun extractAll(
        archiveUri: String,
        archiveName: String,
        targetParentUri: String,
        onProgress: (Int, String) -> Unit = { _, _ -> },
    ): Result<PocketArchiveExtraction> =
        withContext(Dispatchers.IO) {
            runCatching {
                val parent =
                    DocumentFile.fromTreeUri(context, Uri.parse(targetParentUri))
                        ?.takeIf { it.isDirectory && it.canWrite() }
                        ?: error("A pasta de destino não permite escrita.")

                val baseName =
                    sanitizePocketImportedFileName(
                        archiveName.substringBeforeLast('.', archiveName)
                    ).ifBlank { "Extraido" }
                val folderName = uniqueName(parent, baseName)
                val root =
                    checkNotNull(parent.createDirectory(folderName)) {
                        "Não foi possível criar a pasta $folderName."
                    }

                val directories = mutableMapOf("" to root)
                var files = 0
                var skipped = 0
                var totalBytes = 0L

                fun directoryFor(segments: List<String>): DocumentFile {
                    var current = root
                    var key = ""
                    segments.forEach { segment ->
                        key = if (key.isEmpty()) segment else "$key/$segment"
                        current =
                            directories.getOrPut(key) {
                                current.findFile(segment)
                                    ?.takeIf { it.isDirectory }
                                    ?: checkNotNull(current.createDirectory(segment)) {
                                        "Não foi possível criar a pasta $key."
                                    }
                            }
                    }
                    return current
                }

                withZipCharsetFallback { charset ->
                    openZip(archiveUri, charset).use { zip ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val entry = zip.nextEntry ?: break
                            val segments =
                                safeArchiveEntrySegments(entry.name)
                                    ?.map(::sanitizePocketImportedFileName)
                                    ?.takeIf { list -> list.all { it.isNotBlank() } }
                            if (segments == null) {
                                skipped++
                                continue
                            }
                            if (entry.isDirectory) {
                                directoryFor(segments)
                                continue
                            }
                            check(files < MAX_EXTRACTED_FILES) {
                                "O arquivo tem itens demais para extrair com segurança."
                            }

                            val folder = directoryFor(segments.dropLast(1))
                            val fileName = uniqueName(folder, segments.last())
                            val target =
                                checkNotNull(
                                    folder.createFile(
                                        "application/octet-stream",
                                        fileName,
                                    )
                                ) {
                                    "Não foi possível criar ${segments.joinToString("/")}."
                                }
                            val output =
                                context.contentResolver.openOutputStream(target.uri, "w")
                                    ?: error("O provedor recusou gravar $fileName.")
                            output.use { stream ->
                                totalBytes +=
                                    copyLimited(
                                        input = zip,
                                        output = stream,
                                        alreadyWritten = totalBytes,
                                    )
                            }
                            files++
                            onProgress(files, segments.joinToString("/"))
                        }
                    }
                }

                PocketArchiveExtraction(
                    folderName = folderName,
                    folderUri = root.uri.toString(),
                    files = files,
                    skipped = skipped,
                )
            }
        }

    /**
     * Extracts a single entry into PocketPC's private cache (C:) so it can be
     * opened by a viewer. The cache is per-archive and replaced on reuse.
     */
    suspend fun extractEntryToCache(
        archiveUri: String,
        entryPath: String,
    ): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val wanted =
                    safeArchiveEntrySegments(entryPath)
                        ?: error("Caminho inválido dentro do arquivo.")
                val digest =
                    MessageDigest.getInstance("SHA-256")
                        .digest(archiveUri.toByteArray())
                        .joinToString("") { "%02x".format(it) }
                        .take(16)
                val folder =
                    File(File(context.cacheDir, CACHE_FOLDER), digest)
                        .apply { mkdirs() }
                val target =
                    File(folder, sanitizePocketImportedFileName(wanted.last()))

                val found =
                    withZipCharsetFallback { charset ->
                        openZip(archiveUri, charset).use { zip ->
                            var match = false
                            while (true) {
                                coroutineContext.ensureActive()
                                val entry = zip.nextEntry ?: break
                                if (
                                    !entry.isDirectory &&
                                    safeArchiveEntrySegments(entry.name) == wanted
                                ) {
                                    target.outputStream().use { output ->
                                        copyLimited(zip, output, 0L)
                                    }
                                    match = true
                                    break
                                }
                            }
                            match
                        }
                    }
                check(found) { "O item não foi encontrado no arquivo." }
                target
            }
        }

    private fun openZip(uriString: String, charset: Charset): ZipInputStream {
        val input: InputStream =
            context.contentResolver.openInputStream(Uri.parse(uriString))
                ?: error("O provedor não abriu o arquivo compactado.")
        return ZipInputStream(input.buffered(), charset)
    }

    /**
     * Modern archives use UTF-8 names; older Windows archives use CP437.
     * A malformed name with UTF-8 triggers one retry with CP437.
     */
    private inline fun <T> withZipCharsetFallback(block: (Charset) -> T): T =
        try {
            block(Charsets.UTF_8)
        } catch (error: IllegalArgumentException) {
            val legacy =
                runCatching { Charset.forName("IBM437") }.getOrNull()
                    ?: throw error
            block(legacy)
        }

    private fun copyLimited(
        input: ZipInputStream,
        output: java.io.OutputStream,
        alreadyWritten: Long,
    ): Long {
        val buffer = ByteArray(128 * 1024)
        var written = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            written += read
            check(alreadyWritten + written <= MAX_EXTRACTED_BYTES) {
                "A extração foi interrompida: o conteúdo descompactado " +
                    "passou do limite de segurança."
            }
            output.write(buffer, 0, read)
        }
        return written
    }

    private fun uniqueName(parent: DocumentFile, requested: String): String {
        if (parent.findFile(requested) == null) return requested
        val dot = requested.lastIndexOf('.')
        val hasExtension = dot > 0 && dot < requested.lastIndex
        val base = if (hasExtension) requested.substring(0, dot) else requested
        val extension = if (hasExtension) requested.substring(dot) else ""
        for (index in 2 until 10_000) {
            val candidate = "$base ($index)$extension"
            if (parent.findFile(candidate) == null) return candidate
        }
        error("Não foi possível gerar um nome único para $requested.")
    }

    companion object {
        const val CACHE_FOLDER = "pocketpc-archive-open"
        private const val MAX_LISTED_ENTRIES = 20_000
        private const val MAX_EXTRACTED_FILES = 50_000
        private const val MAX_EXTRACTED_BYTES = 16L * 1024 * 1024 * 1024
    }
}
