package dev.pocketpc.core.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.runtime.PcApplicationTarget
import dev.pocketpc.core.storage.PocketDownloadImporter
import dev.pocketpc.core.storage.PocketDriveDirectory
import dev.pocketpc.core.storage.PocketDriveMount
import dev.pocketpc.core.storage.PocketFileClass
import dev.pocketpc.core.storage.PocketOpener
import dev.pocketpc.core.storage.pocketDefaultOpener
import dev.pocketpc.core.storage.pocketFileKind
import dev.pocketpc.core.storage.classifyPocketFile
import dev.pocketpc.core.storage.StorageEntry
import dev.pocketpc.core.storage.StorageListing
import dev.pocketpc.core.storage.StorageRepository
import dev.pocketpc.core.storage.sanitizePocketImportedFileName
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesApp(
    repository: StorageRepository,
    rootUri: String?,
    pickerError: String?,
    onChooseStorage: () -> Unit,
    onDisconnectStorage: () -> Unit,
    onOpenRuntime: (PcApplicationTarget) -> Unit,
    onOpenDocument: (DesktopDocument, PocketOpener?) -> Unit = { _, _ -> },
    onOpenWith: (DesktopDocument) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext

    var pathStack by remember(rootUri) {
        mutableStateOf(
            rootUri?.let { listOf(it) } ?: emptyList()
        )
    }
    val currentUri = pathStack.lastOrNull()

    var listing by remember(currentUri) {
        mutableStateOf<StorageListing?>(null)
    }
    var loading by remember(currentUri) {
        mutableStateOf(false)
    }
    var error by remember(currentUri) {
        mutableStateOf<String?>(null)
    }
    var driveMount by remember(rootUri) {
        mutableStateOf<PocketDriveMount?>(null)
    }
    var refreshToken by remember { mutableIntStateOf(0) }
    var query by remember(currentUri) { mutableStateOf("") }
    var selectedUri by remember(currentUri) {
        mutableStateOf<String?>(null)
    }
    var createFolderOpen by remember { mutableStateOf(false) }
    var createFolderName by remember { mutableStateOf("") }
    var renameOpen by remember { mutableStateOf(false) }
    var renameName by remember { mutableStateOf("") }
    var deleteOpen by remember { mutableStateOf(false) }
    var createTextOpen by remember { mutableStateOf(false) }
    var createTextName by remember { mutableStateOf("") }
    var contextMenuUri by remember(currentUri) {
        mutableStateOf<String?>(null)
    }

    val selected =
        listing?.entries
            ?.firstOrNull { it.uri == selectedUri }

    LaunchedEffect(rootUri) {
        driveMount = null
        if (rootUri != null) {
            repository.ensurePocketDrive(rootUri)
                .onSuccess { mount ->
                    driveMount = mount
                }
                .onFailure { failure ->
                    error =
                        failure.message
                            ?: "Falha ao preparar o PocketDrive."
                }
        }
    }

    LaunchedEffect(rootUri) {
        if (rootUri == null) {
            return@LaunchedEffect
        }

        while (true) {
            val imported =
                PocketDownloadImporter.importReady(
                    context = context,
                    storage = repository,
                )
            if (imported > 0) {
                refreshToken++
            }
            delay(2_000)
        }
    }

    LaunchedEffect(currentUri, refreshToken) {
        if (currentUri == null) {
            listing = null
            error = null
            loading = false
            return@LaunchedEffect
        }

        loading = true
        repository.list(currentUri)
            .onSuccess {
                listing = it
                error = null
                if (
                    selectedUri != null &&
                    it.entries.none { entry ->
                        entry.uri == selectedUri
                    }
                ) {
                    selectedUri = null
                }
            }
            .onFailure {
                listing = null
                error =
                    it.message
                        ?: "Falha ao listar esta pasta."
            }
        loading = false
    }

    fun refresh() {
        refreshToken++
    }

    fun documentFor(entry: StorageEntry): DesktopDocument =
        DesktopDocument(
            uri = entry.uri,
            name = entry.name,
            mimeType = entry.mimeType,
            sizeBytes = entry.size,
            parentUri = currentUri,
        )

    fun openEntry(entry: StorageEntry) {
        if (entry.directory) {
            pathStack = pathStack + entry.uri
            selectedUri = null
            return
        }

        error = null
        when (classifyPocketFile(entry.name)) {
            PocketFileClass.PC_INSTALLER ->
                onOpenRuntime(
                    PcApplicationTarget(
                        uri = entry.uri,
                        fileName = entry.name,
                        sizeBytes = entry.size,
                    )
                )

            else ->
                onOpenDocument(documentFor(entry), null)
        }
    }

    fun openEntryWith(entry: StorageEntry) {
        if (!entry.directory) {
            onOpenWith(documentFor(entry))
        }
    }

    if (rootUri == null) {
        EmptyExplorer(
            pickerError = pickerError,
            onChooseStorage = onChooseStorage,
        )
        return
    }

    val visibleEntries =
        remember(listing, query) {
            val normalized = query.trim()
            val entries = listing?.entries.orEmpty()
            if (normalized.isBlank()) {
                entries
            } else {
                entries.filter {
                    it.name.contains(
                        normalized,
                        ignoreCase = true,
                    )
                }
            }
        }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val compactExplorer = maxWidth < 680.dp
        val showDetails = maxWidth >= 980.dp

        Row(Modifier.fillMaxSize()) {
            if (!compactExplorer) {
                ExplorerSidebar(
                rootName =
                    if (pathStack.size == 1) {
                        listing?.directoryName
                    } else {
                        "PocketDrive"
                    } ?: "PocketDrive",
                entryCount = listing?.entries?.size ?: 0,
                mount = driveMount,
                onRoot = {
                    pathStack = listOf(rootUri)
                    selectedUri = null
                },
                onDirectory = { directory ->
                    driveMount
                        ?.uriFor(directory)
                        ?.let { uri ->
                            pathStack =
                                listOf(rootUri, uri)
                            selectedUri = null
                        }
                },
                onChangeRoot = onChooseStorage,
                onDisconnect = onDisconnectStorage,
                )

                VerticalDivider()
            }

            Column(
                modifier = Modifier.weight(1f),
            ) {
                ExplorerToolbar(
                    compact = compactExplorer,
                    canGoBack = pathStack.size > 1,
                    query = query,
                    pathLabel =
                        buildString {
                            append("Este PC")
                            append("  >  ")
                            append(
                                listing?.directoryName
                                    ?: "Pasta autorizada"
                            )
                        },
                    onQueryChange = { query = it },
                    onBack = {
                        if (pathStack.size > 1) {
                            pathStack =
                                pathStack.dropLast(1)
                            selectedUri = null
                        }
                    },
                    onRoot = {
                        pathStack = listOf(rootUri)
                        selectedUri = null
                    },
                    onRefresh = ::refresh,
                    onNewFolder = {
                        createFolderName = ""
                        createFolderOpen = true
                    },
                    onNewTextFile = {
                        createTextName = "Novo documento de texto.txt"
                        createTextOpen = true
                    },
                )

                if (compactExplorer) {
                    CompactExplorerLocations(
                        mount = driveMount,
                        onRoot = {
                            pathStack = listOf(rootUri)
                            selectedUri = null
                        },
                        onDirectory = { directory ->
                            driveMount
                                ?.uriFor(directory)
                                ?.let { uri ->
                                    pathStack =
                                        listOf(rootUri, uri)
                                    selectedUri = null
                                }
                        },
                    )
                }

                if (loading) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth()
                    )
                }

                pickerError?.let {
                    ExplorerMessage(
                        text = it,
                        error = true,
                    )
                }
                error?.let {
                    ExplorerMessage(
                        text = it,
                        error = true,
                    )
                }

                FileTableHeader(
                    compact = compactExplorer,
                )

                if (
                    !loading &&
                    error == null &&
                    visibleEntries.isEmpty()
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (query.isBlank()) {
                                "Esta pasta está vazia."
                            } else {
                                "Nenhum item corresponde à pesquisa."
                            },
                            style =
                                MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        items(
                            items = visibleEntries,
                            key = { it.uri },
                        ) { entry ->
                            Box {
                                FileTableRow(
                                    compact = compactExplorer,
                                    entry = entry,
                                    selected =
                                        entry.uri == selectedUri,
                                    onSelect = {
                                        selectedUri = entry.uri
                                    },
                                    onOpen = {
                                        openEntry(entry)
                                    },
                                    onContextMenu = {
                                        selectedUri = entry.uri
                                        contextMenuUri = entry.uri
                                    },
                                )
                                ExplorerItemMenu(
                                    entry = entry,
                                    expanded =
                                        contextMenuUri == entry.uri,
                                    onDismiss = {
                                        contextMenuUri = null
                                    },
                                    onOpen = {
                                        contextMenuUri = null
                                        openEntry(entry)
                                    },
                                    onOpenWith = {
                                        contextMenuUri = null
                                        openEntryWith(entry)
                                    },
                                    onRename = {
                                        contextMenuUri = null
                                        renameName = entry.name
                                        renameOpen = true
                                    },
                                    onDelete = {
                                        contextMenuUri = null
                                        deleteOpen = true
                                    },
                                )
                            }
                        }
                    }
                }

                Surface(
                    tonalElevation = 1.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = 10.dp,
                                vertical = 5.dp,
                            ),
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${visibleEntries.size} item(ns)",
                            fontSize = 10.sp,
                        )
                        selected?.let {
                            Text(
                                if (it.directory) {
                                    "Pasta selecionada"
                                } else {
                                    formatBytes(it.size)
                                },
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }

            if (showDetails) {
                VerticalDivider()
                ExplorerDetailsPane(
                    entry = selected,
                    onOpen = {
                        selected?.let(::openEntry)
                    },
                    onOpenWith = {
                        selected?.let(::openEntryWith)
                    },
                    onRename = {
                        selected?.let {
                            renameName = it.name
                            renameOpen = true
                        }
                    },
                    onFixName = {
                        selected?.let {
                            renameName =
                                sanitizePocketImportedFileName(
                                    it.name
                                )
                            renameOpen = true
                        }
                    },
                    onDelete = {
                        if (selected != null) {
                            deleteOpen = true
                        }
                    },
                )
            }
        }
    }

    if (createFolderOpen) {
        NameDialog(
            title = "Nova pasta",
            value = createFolderName,
            confirmLabel = "Criar",
            onValueChange = { createFolderName = it },
            onDismiss = { createFolderOpen = false },
            onConfirm = {
                val parent = currentUri
                if (parent != null) {
                    scope.launch {
                        repository.createDirectory(
                            parent,
                            createFolderName,
                        )
                            .onSuccess {
                                createFolderOpen = false
                                refresh()
                            }
                            .onFailure {
                                error =
                                    it.message
                                        ?: "Falha ao criar pasta."
                            }
                    }
                }
            },
        )
    }

    if (createTextOpen) {
        NameDialog(
            title = "Novo arquivo de texto",
            value = createTextName,
            confirmLabel = "Criar",
            onValueChange = { createTextName = it },
            onDismiss = { createTextOpen = false },
            onConfirm = {
                val parent = currentUri
                if (parent != null) {
                    scope.launch {
                        repository.createFile(
                            parent,
                            createTextName,
                            "text/plain",
                        )
                            .onSuccess { created ->
                                createTextOpen = false
                                refresh()
                                onOpenDocument(
                                    documentFor(created),
                                    PocketOpener.NOTEPAD,
                                )
                            }
                            .onFailure {
                                error =
                                    it.message
                                        ?: "Falha ao criar o arquivo."
                            }
                    }
                }
            },
        )
    }

    if (renameOpen && selected != null) {
        NameDialog(
            title = "Renomear",
            value = renameName,
            confirmLabel = "Salvar",
            onValueChange = { renameName = it },
            onDismiss = { renameOpen = false },
            onConfirm = {
                val entry = selected
                scope.launch {
                    repository.rename(entry, renameName)
                        .onSuccess {
                            renameOpen = false
                            selectedUri = null
                            refresh()
                        }
                        .onFailure {
                            error =
                                it.message
                                    ?: "Falha ao renomear."
                        }
                }
            },
        )
    }

    if (deleteOpen && selected != null) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text("Excluir item?") },
            text = {
                Text(
                    if (selected.directory) {
                        "A pasta “${selected.name}” e o conteúdo " +
                            "que o provedor permitir serão removidos."
                    } else {
                        "O arquivo “${selected.name}” será removido."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val entry = selected
                        scope.launch {
                            repository.delete(entry)
                                .onSuccess {
                                    deleteOpen = false
                                    selectedUri = null
                                    refresh()
                                }
                                .onFailure {
                                    error =
                                        it.message
                                            ?: "Falha ao excluir."
                                }
                        }
                    },
                ) {
                    Text("Excluir")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteOpen = false }
                ) {
                    Text("Cancelar")
                }
            },
        )
    }
}

@Composable
private fun EmptyExplorer(
    pickerError: String?,
    onChooseStorage: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp),
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 3.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement =
                    Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Explorador do PocketPC",
                    style =
                        MaterialTheme.typography.headlineSmall,
                )
                Text(
                    "Escolha uma pasta do Android para ela aparecer " +
                        "como armazenamento do PocketPC."
                )
                Text(
                    "O acesso usa o seletor seguro do Android. " +
                        "O PocketPC não pede acesso irrestrito ao aparelho.",
                    style =
                        MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = onChooseStorage,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Conectar armazenamento")
                }
                pickerError?.let {
                    Text(
                        it,
                        color =
                            MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactExplorerLocations(
    mount: PocketDriveMount?,
    onRoot: () -> Unit,
    onDirectory: (PocketDriveDirectory) -> Unit,
) {
    Surface(
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(
                    rememberScrollState()
                )
                .padding(
                    horizontal = 8.dp,
                    vertical = 5.dp,
                ),
            horizontalArrangement =
                Arrangement.spacedBy(6.dp),
            verticalAlignment =
                Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = onRoot,
                label = {
                    Text(
                        "P:",
                        fontSize = 10.sp,
                    )
                },
            )

            PocketDriveDirectory.entries
                .forEach { directory ->
                    AssistChip(
                        onClick = {
                            onDirectory(directory)
                        },
                        enabled =
                            mount?.uriFor(directory) != null,
                        label = {
                            Text(
                                directory.displayName,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        },
                    )
                }
        }
    }
}

@Composable
private fun ExplorerSidebar(
    rootName: String,
    entryCount: Int,
    mount: PocketDriveMount?,
    onRoot: () -> Unit,
    onDirectory: (PocketDriveDirectory) -> Unit,
    onChangeRoot: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val quickDirectories =
        listOf(
            PocketDriveDirectory.DESKTOP,
            PocketDriveDirectory.DOCUMENTS,
            PocketDriveDirectory.DOWNLOADS,
            PocketDriveDirectory.APPLICATIONS,
            PocketDriveDirectory.GAMES,
            PocketDriveDirectory.PROJECTS,
        )

    Surface(
        modifier = Modifier
            .width(174.dp)
            .fillMaxHeight(),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(9.dp),
            verticalArrangement =
                Arrangement.spacedBy(3.dp),
        ) {
            Text(
                "Explorador",
                style =
                    MaterialTheme.typography.titleMedium,
            )
            Text(
                "P:  " + (mount?.label ?: "PocketDrive"),
                fontSize = 10.sp,
                color =
                    MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (mount != null) {
                Text(
                    "Volume " +
                        mount.volumeId.take(8) +
                        " • esquema " +
                        mount.schemaVersion,
                    fontSize = 7.sp,
                    color =
                        MaterialTheme.colorScheme
                            .onSurfaceVariant,
                    maxLines = 1,
                )
            }
            HorizontalDivider()

            TextButton(
                onClick = onRoot,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                contentPadding =
                    PaddingValues(horizontal = 5.dp),
            ) {
                Text(
                    "▣  Este PC",
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = 10.sp,
                )
            }

            quickDirectories.forEach { directory ->
                TextButton(
                    onClick = {
                        onDirectory(directory)
                    },
                    enabled =
                        mount?.uriFor(directory) != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp),
                    contentPadding =
                        PaddingValues(horizontal = 5.dp),
                ) {
                    Text(
                        "  ${directory.displayName}",
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 9.sp,
                        maxLines = 1,
                    )
                }
            }

            HorizontalDivider()

            Text(
                rootName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 9.sp,
            )
            Text(
                "$entryCount item(ns)",
                fontSize = 8.sp,
                color =
                    MaterialTheme.colorScheme
                        .onSurfaceVariant,
            )

            Spacer(Modifier.weight(1f))

            OutlinedButton(
                onClick = onChangeRoot,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                contentPadding =
                    PaddingValues(horizontal = 4.dp),
            ) {
                Text(
                    "Trocar PocketDrive",
                    fontSize = 8.sp,
                )
            }
            TextButton(
                onClick = onDisconnect,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp),
                contentPadding =
                    PaddingValues(horizontal = 4.dp),
            ) {
                Text(
                    "Desconectar P:",
                    fontSize = 8.sp,
                )
            }
        }
    }
}

@Composable
private fun ExplorerToolbar(
    compact: Boolean,
    canGoBack: Boolean,
    query: String,
    pathLabel: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onRoot: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolder: () -> Unit,
    onNewTextFile: () -> Unit,
) {
    Surface(
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = 8.dp,
                vertical = 6.dp,
            ),
            verticalArrangement =
                Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment =
                    Alignment.CenterVertically,
                horizontalArrangement =
                    Arrangement.spacedBy(5.dp),
            ) {
                SmallExplorerButton(
                    "←",
                    enabled = canGoBack,
                    onClick = onBack,
                )
                SmallExplorerButton(
                    "⌂",
                    onClick = onRoot,
                )
                SmallExplorerButton(
                    "↻",
                    onClick = onRefresh,
                )
                SmallExplorerButton(
                    "+ Pasta",
                    wide = true,
                    onClick = onNewFolder,
                )
                if (!compact) {
                    SmallExplorerButton(
                        "+ Texto",
                        wide = true,
                        onClick = onNewTextFile,
                    )
                }

                Text(
                    pathLabel,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 11.sp,
                )

                if (!compact) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier
                            .widthIn(
                                min = 150.dp,
                                max = 250.dp,
                            )
                            .heightIn(max = 46.dp),
                        placeholder = {
                            Text("Pesquisar")
                        },
                        singleLine = true,
                        textStyle =
                            LocalTextStyle.current.copy(
                                fontSize = 11.sp
                            ),
                    )
                }
            }

            if (compact) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 46.dp),
                    placeholder = {
                        Text("Pesquisar nesta pasta")
                    },
                    singleLine = true,
                    textStyle =
                        LocalTextStyle.current.copy(
                            fontSize = 11.sp
                        ),
                )
            }
        }
    }
}

@Composable
private fun SmallExplorerButton(
    label: String,
    enabled: Boolean = true,
    wide: Boolean = false,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .height(38.dp)
            .widthIn(min = if (wide) 66.dp else 38.dp),
        contentPadding = PaddingValues(
            horizontal = if (wide) 7.dp else 3.dp,
        ),
    ) {
        Text(label, fontSize = 10.sp)
    }
}

@Composable
private fun FileTableHeader(
    compact: Boolean,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 10.dp,
                    vertical = 6.dp,
                ),
        ) {
            Text(
                "Nome",
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
            )
            if (!compact) {
                Text(
                    "Tipo",
                    modifier = Modifier.width(110.dp),
                    fontSize = 10.sp,
                )
            }
            Text(
                "Tamanho",
                modifier = Modifier.width(
                    if (compact) 92.dp else 82.dp
                ),
                fontSize = 10.sp,
            )
            if (!compact) {
                Text(
                    "Modificado",
                    modifier = Modifier.width(120.dp),
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTableRow(
    compact: Boolean,
    entry: StorageEntry,
    selected: Boolean,
    onSelect: () -> Unit,
    onOpen: () -> Unit,
    onContextMenu: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) {
                    MaterialTheme.colorScheme
                        .secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                }
            )
            .desktopSecondaryClick(onContextMenu)
            .combinedClickable(
                onClick = onSelect,
                onDoubleClick = onOpen,
                onLongClick = onContextMenu,
            )
            .padding(
                horizontal = 10.dp,
                vertical = 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                fileGlyph(entry),
                modifier = Modifier.width(36.dp),
                fontSize = 9.sp,
                maxLines = 1,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                entry.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 11.sp,
            )
        }
        if (!compact) {
            Text(
                fileTypeLabel(entry),
                modifier = Modifier.width(110.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 10.sp,
            )
        }
        Text(
            if (entry.directory) "—"
            else formatBytes(entry.size),
            modifier = Modifier.width(
                if (compact) 92.dp else 82.dp
            ),
            fontSize = 10.sp,
        )
        if (!compact) {
            Text(
                formatModified(entry.lastModified),
                modifier = Modifier.width(120.dp),
                fontSize = 10.sp,
            )
        }
    }
}

@Composable
private fun ExplorerDetailsPane(
    entry: StorageEntry?,
    onOpen: () -> Unit,
    onOpenWith: () -> Unit,
    onRename: () -> Unit,
    onFixName: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .width(220.dp)
            .fillMaxHeight(),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement =
                Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Detalhes",
                style =
                    MaterialTheme.typography.titleMedium,
            )
            HorizontalDivider()

            if (entry == null) {
                Text(
                    "Selecione um item para ver informações.",
                    style =
                        MaterialTheme.typography.bodySmall,
                )
                return@Column
            }

            Text(
                fileGlyph(entry),
                fontSize = 34.sp,
            )
            Text(
                entry.name,
                style =
                    MaterialTheme.typography.titleSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            ValueRow(
                "Tipo",
                fileTypeLabel(entry),
            )
            if (!entry.directory) {
                ValueRow(
                    "Tamanho",
                    formatBytes(entry.size),
                )

                if (
                    classifyPocketFile(entry.name) ==
                    PocketFileClass.PC_INSTALLER
                ) {
                    ValueRow(
                        "Ambiente",
                        "Windows / PC",
                    )
                    Text(
                        "O PocketPC preserva este pacote como software de PC. " +
                            "Ele não será tratado como APK Android. " +
                            "A execução ficará disponível somente quando " +
                            "o runtime Windows compatível estiver pronto.",
                        style =
                            MaterialTheme.typography.bodySmall,
                        color =
                            MaterialTheme.colorScheme
                                .onSurfaceVariant,
                    )
                }
            }
            ValueRow(
                "Modificado",
                formatModified(entry.lastModified),
            )

            Spacer(Modifier.weight(1f))

            Button(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when {
                        entry.directory ->
                            "Abrir pasta"
                        classifyPocketFile(entry.name) ==
                            PocketFileClass.PC_INSTALLER ->
                            "Ver compatibilidade"
                        else ->
                            "Abrir com " +
                                pocketDefaultOpener(
                                    entry.name,
                                    entry.mimeType,
                                ).label.removeSuffix("…")
                    }
                )
            }
            if (!entry.directory) {
                OutlinedButton(
                    onClick = onOpenWith,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Abrir com…")
                }
            }
            val cleanedName =
                sanitizePocketImportedFileName(
                    entry.name
                )
            if (cleanedName != entry.name) {
                OutlinedButton(
                    onClick = onFixName,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Corrigir nome")
                }
            }

            OutlinedButton(
                onClick = onRename,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Renomear")
            }
            TextButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Excluir")
            }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    value: String,
    confirmLabel: String,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                label = { Text("Nome") },
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = value.trim().isNotEmpty(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        },
    )
}

@Composable
private fun ExplorerMessage(
    text: String,
    error: Boolean,
) {
    Text(
        text,
        modifier = Modifier.padding(
            horizontal = 10.dp,
            vertical = 4.dp,
        ),
        color =
            if (error) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        fontSize = 10.sp,
    )
}

private fun fileGlyph(
    entry: StorageEntry,
): String {
    if (entry.directory) return "▣"

    return pocketKindGlyph(
        pocketFileKind(entry.name, entry.mimeType)
    )
}

private fun fileTypeLabel(
    entry: StorageEntry,
): String {
    if (entry.directory) return "Pasta"

    return when (
        classifyPocketFile(entry.name)
    ) {
        PocketFileClass.PC_INSTALLER ->
            "Instalador de PC"
        PocketFileClass.ANDROID_PACKAGE ->
            "Pacote Android"
        PocketFileClass.ARCHIVE ->
            "Arquivo compactado"
        PocketFileClass.DISK_IMAGE ->
            "Imagem de disco"
        PocketFileClass.GENERIC ->
            pocketFileKind(entry.name, entry.mimeType)
                .label
    }
}

internal fun formatBytes(bytes: Long): String =
    when {
        bytes >= 1_073_741_824L ->
            String.format(
                Locale.ROOT,
                "%.1f GB",
                bytes / 1_073_741_824.0,
            )
        bytes >= 1_048_576L ->
            String.format(
                Locale.ROOT,
                "%.1f MB",
                bytes / 1_048_576.0,
            )
        bytes >= 1_024L ->
            String.format(
                Locale.ROOT,
                "%.1f KB",
                bytes / 1_024.0,
            )
        else -> "$bytes B"
    }

private fun formatModified(epochMillis: Long): String {
    if (epochMillis <= 0L) return "—"
    return runCatching {
        DateTimeFormatter
            .ofPattern("dd/MM/yy HH:mm")
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMillis))
    }.getOrDefault("—")
}

@Composable
private fun ExplorerItemMenu(
    entry: StorageEntry,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onOpenWith: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuItem(
            text = {
                Text(
                    if (entry.directory) "Abrir pasta" else "Abrir",
                )
            },
            onClick = onOpen,
        )
        if (!entry.directory) {
            DropdownMenuItem(
                text = { Text("Abrir com…") },
                onClick = onOpenWith,
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Renomear") },
            onClick = onRename,
        )
        DropdownMenuItem(
            text = { Text("Excluir") },
            onClick = onDelete,
        )
    }
}
