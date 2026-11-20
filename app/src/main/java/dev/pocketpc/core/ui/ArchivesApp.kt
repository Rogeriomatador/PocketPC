package dev.pocketpc.core.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpc.core.desktop.DesktopApp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.storage.PocketArchiveEntry
import dev.pocketpc.core.storage.PocketArchiveListing
import dev.pocketpc.core.storage.PocketArchiveRepository
import dev.pocketpc.core.storage.StorageRepository
import dev.pocketpc.core.storage.pocketFileKind
import kotlinx.coroutines.launch

private data class ArchiveRow(
    val name: String,
    val path: String,
    val directory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long,
)

/**
 * PocketPC "Compactados": browse a ZIP like a folder, open any item in the
 * matching PocketPC program, or extract everything into PocketDrive.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArchivesApp(
    document: DesktopDocument?,
    storage: StorageRepository,
    onDocumentChanged: (DesktopDocument) -> Unit,
    onOpenExtracted: (DesktopDocument) -> Unit,
    onOpenWithAndroid: (DesktopDocument) -> Unit,
) {
    val picker = rememberDocumentPicker(storage, onDocumentChanged)

    if (document == null) {
        DocumentEmptyState(
            app = DesktopApp.ARCHIVES,
            message = "Abra um arquivo .zip para ver e extrair o conteúdo.",
            onOpen = { picker(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
        )
        return
    }

    val context = LocalContext.current.applicationContext
    val archives = remember { PocketArchiveRepository(context) }
    val scope = rememberCoroutineScope()

    var listing by remember(document.uri) { mutableStateOf<PocketArchiveListing?>(null) }
    var error by remember(document.uri) { mutableStateOf<String?>(null) }
    var prefix by remember(document.uri) { mutableStateOf("") }
    var selectedPath by remember(document.uri) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember(document.uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(document.uri) {
        archives.list(document.uri)
            .onSuccess { listing = it }
            .onFailure {
                error =
                    it.message
                        ?: "Não foi possível ler o arquivo compactado."
            }
    }

    fun extractTo(parentUri: String) {
        scope.launch {
            busy = "Extraindo…"
            archives.extractAll(
                archiveUri = document.uri,
                archiveName = document.name,
                targetParentUri = parentUri,
                onProgress = { count, path -> busy = "Extraindo $count: $path" },
            )
                .onSuccess { result ->
                    message =
                        "${result.files} arquivo(s) extraído(s) para a pasta " +
                            "“${result.folderName}”." +
                            if (result.skipped > 0) {
                                " ${result.skipped} item(ns) com caminho inseguro foram ignorados."
                            } else {
                                ""
                            }
                }
                .onFailure { message = it.message ?: "Falha na extração." }
            busy = null
        }
    }

    val folderPicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri: Uri? ->
            if (uri != null) {
                // A tree picked here is used once; resolve its document URI.
                val documentUri =
                    android.provider.DocumentsContract.buildDocumentUriUsingTree(
                        uri,
                        android.provider.DocumentsContract.getTreeDocumentId(uri),
                    )
                extractTo(documentUri.toString())
            }
        }

    fun openEntry(row: ArchiveRow) {
        if (row.directory) {
            prefix = row.path + "/"
            selectedPath = null
            return
        }
        scope.launch {
            busy = "Abrindo ${row.name}…"
            archives.extractEntryToCache(document.uri, row.path)
                .onSuccess { file ->
                    onOpenExtracted(
                        DesktopDocument(
                            uri = Uri.fromFile(file).toString(),
                            name = row.name,
                            sizeBytes = file.length(),
                        )
                    )
                }
                .onFailure { message = it.message ?: "Falha ao abrir o item." }
            busy = null
        }
    }

    val rows =
        remember(listing, prefix) {
            listing?.let { buildArchiveRows(it.entries, prefix) }.orEmpty()
        }

    Column(Modifier.fillMaxSize()) {
        DocumentToolbar {
            ToolbarButton("←", enabled = prefix.isNotEmpty()) {
                prefix =
                    prefix.trimEnd('/')
                        .substringBeforeLast('/', "")
                        .let { if (it.isEmpty()) "" else "$it/" }
                selectedPath = null
            }
            ToolbarButton(
                "Abrir item",
                enabled = selectedPath != null && busy == null,
            ) {
                rows.firstOrNull { it.path == selectedPath }?.let(::openEntry)
            }
            ToolbarButton(
                "Extrair tudo",
                enabled = listing != null && busy == null,
            ) {
                val parent = document.parentUri
                if (parent != null) extractTo(parent) else folderPicker.launch(null)
            }
            ToolbarButton("Extrair em…", enabled = listing != null && busy == null) {
                folderPicker.launch(null)
            }
            ToolbarButton("Abrir") {
                picker(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
            }
            ToolbarButton("Outro app") { onOpenWithAndroid(document) }
        }

        Text(
            "${document.name}  >  ${prefix.ifEmpty { "/" }}",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        busy?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                it,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        message?.let {
            Text(
                it,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                fontSize = 11.sp,
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                error != null ->
                    DocumentError(
                        message = error.orEmpty(),
                        onOpenWithAndroid = { onOpenWithAndroid(document) },
                    )

                listing == null ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                rows.isEmpty() ->
                    Text(
                        "Esta pasta do arquivo está vazia.",
                        modifier = Modifier.align(Alignment.Center),
                        style = MaterialTheme.typography.bodySmall,
                    )

                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(rows, key = { (if (it.directory) "d:" else "f:") + it.path }) { row ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (row.path == selectedPath) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        }
                                    )
                                    .combinedClickable(
                                        onClick = { selectedPath = row.path },
                                        onDoubleClick = { openEntry(row) },
                                        onLongClick = { openEntry(row) },
                                    )
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (row.directory) "▣" else pocketKindGlyph(pocketFileKind(row.name)),
                                    modifier = Modifier.width(36.dp),
                                    fontSize = 10.sp,
                                )
                                Text(
                                    row.name,
                                    modifier = Modifier.weight(1f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (row.directory || row.sizeBytes < 0) "—" else formatBytes(row.sizeBytes),
                                    modifier = Modifier.width(80.dp),
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }
            }
        }

        val totals = listing
        DocumentStatusBar(
            left =
                if (totals == null) {
                    "Lendo…"
                } else {
                    "${totals.entries.count { !it.directory }} arquivo(s)" +
                        if (totals.truncated) " (lista parcial)" else ""
                },
            right =
                totals
                    ?.entries
                    ?.filter { it.sizeBytes > 0 }
                    ?.sumOf { it.sizeBytes }
                    ?.let { "Descompactado: ${formatBytes(it)}" }
                    .orEmpty(),
        )
    }
}

/** Children of [prefix], with folders implied by nested file paths. */
private fun buildArchiveRows(
    entries: List<PocketArchiveEntry>,
    prefix: String,
): List<ArchiveRow> {
    val folders = linkedMapOf<String, ArchiveRow>()
    val files = mutableListOf<ArchiveRow>()
    entries.forEach { entry ->
        if (!entry.path.startsWith(prefix) || entry.path == prefix.trimEnd('/')) return@forEach
        val rest = entry.path.removePrefix(prefix)
        val first = rest.substringBefore('/')
        if (first.isEmpty()) return@forEach
        val nested = rest.contains('/')
        if (nested || entry.directory) {
            val path = prefix + first
            folders.getOrPut(path) {
                ArchiveRow(first, path, directory = true, sizeBytes = -1L, compressedBytes = -1L)
            }
        } else {
            files += ArchiveRow(
                name = first,
                path = entry.path,
                directory = false,
                sizeBytes = entry.sizeBytes,
                compressedBytes = entry.compressedBytes,
            )
        }
    }
    return folders.values.sortedBy { it.name.lowercase() } +
        files.distinctBy { it.path }.sortedBy { it.name.lowercase() }
}
