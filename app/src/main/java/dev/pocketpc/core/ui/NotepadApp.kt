package dev.pocketpc.core.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpc.core.desktop.DesktopApp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.storage.PocketDecodedText
import dev.pocketpc.core.storage.PocketLineEnding
import dev.pocketpc.core.storage.StorageRepository
import dev.pocketpc.core.storage.decodePocketText
import dev.pocketpc.core.storage.encodePocketText
import dev.pocketpc.core.storage.looksLikeBinary
import dev.pocketpc.core.storage.pocketLineColumn
import kotlinx.coroutines.launch

/** Files above this size open read-only to keep the editor responsive. */
private const val NOTEPAD_EDIT_LIMIT_BYTES = 1_500_000
/** Files above this size only show their beginning. */
private const val NOTEPAD_READ_LIMIT_BYTES = 8_000_000

/**
 * PocketPC Notepad: opens any file as text, edits and saves it back with
 * the original encoding and line endings, like a desktop editor.
 */
@Composable
fun NotepadApp(
    document: DesktopDocument?,
    storage: StorageRepository,
    onDocumentChanged: (DesktopDocument) -> Unit,
    onTitleChanged: (String) -> Unit,
    onOpenWithAndroid: (DesktopDocument) -> Unit,
) {
    val scope = rememberCoroutineScope()

    var loading by remember(document?.uri) { mutableStateOf(document != null) }
    var error by remember(document?.uri) { mutableStateOf<String?>(null) }
    var meta by remember(document?.uri) {
        mutableStateOf(
            PocketDecodedText(
                text = "",
                charsetName = "UTF-8",
                bom = false,
                lineEnding = PocketLineEnding.LF,
            )
        )
    }
    var value by remember(document?.uri) { mutableStateOf(TextFieldValue("")) }
    var savedText by remember(document?.uri) { mutableStateOf("") }
    var readOnlyReason by remember(document?.uri) { mutableStateOf<String?>(null) }
    var binaryPending by remember(document?.uri) { mutableStateOf<ByteArray?>(null) }
    var wordWrap by remember { mutableStateOf(true) }
    var fontSize by remember { mutableIntStateOf(13) }
    var findOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var statusMessage by remember(document?.uri) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val dirty = value.text != savedText
    val canSaveInPlace =
        document != null &&
            readOnlyReason == null &&
            !document.uri.startsWith("file:")

    fun applyDecoded(bytes: ByteArray, truncated: Boolean) {
        val decoded = decodePocketText(bytes)
        meta = decoded
        value = TextFieldValue(decoded.text)
        savedText = decoded.text
        readOnlyReason =
            when {
                truncated ->
                    "Arquivo grande: mostrando somente o início (somente leitura)."
                bytes.size > NOTEPAD_EDIT_LIMIT_BYTES ->
                    "Arquivo grande aberto em modo somente leitura."
                else -> null
            }
    }

    LaunchedEffect(document?.uri) {
        if (document == null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        storage.readBytes(document.uri, NOTEPAD_READ_LIMIT_BYTES)
            .onSuccess { result ->
                if (looksLikeBinary(result.bytes, minOf(result.bytes.size, 8192))) {
                    binaryPending = result.bytes
                    readOnlyReason = "Arquivo binário exibido como texto (somente leitura)."
                } else {
                    applyDecoded(result.bytes, result.truncated)
                }
                error = null
            }
            .onFailure {
                error = it.message ?: "Falha ao ler o arquivo."
            }
        loading = false
    }

    LaunchedEffect(document?.name, dirty) {
        val base = document?.name ?: "Sem título"
        onTitleChanged(
            (if (dirty) "*" else "") + "$base — ${DesktopApp.NOTEPAD.label}"
        )
    }

    val saveAsLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("text/plain")
        ) { uri: Uri? ->
            if (uri != null) {
                val text = value.text
                scope.launch {
                    saving = true
                    storage.writeBytes(
                        uri.toString(),
                        encodePocketText(text, meta.charsetName, meta.bom, meta.lineEnding),
                    )
                        .onSuccess {
                            savedText = text
                            val described =
                                storage.describeDocument(uri.toString()).getOrNull()
                            onDocumentChanged(
                                DesktopDocument(
                                    uri = uri.toString(),
                                    name = described?.name ?: "documento.txt",
                                    mimeType = "text/plain",
                                    sizeBytes = described?.size ?: -1L,
                                )
                            )
                        }
                        .onFailure {
                            statusMessage = it.message ?: "Falha ao salvar."
                        }
                    saving = false
                }
            }
        }

    val picker =
        rememberDocumentPicker(storage) { picked ->
            onDocumentChanged(picked)
        }

    fun save(forceSaveAs: Boolean = false) {
        if (!canSaveInPlace || forceSaveAs) {
            saveAsLauncher.launch(document?.name ?: "Sem título.txt")
            return
        }
        val target = document ?: return
        val text = value.text
        scope.launch {
            saving = true
            storage.writeBytes(
                target.uri,
                encodePocketText(text, meta.charsetName, meta.bom, meta.lineEnding),
            )
                .onSuccess {
                    savedText = text
                    statusMessage = "Salvo."
                }
                .onFailure {
                    statusMessage = it.message ?: "Falha ao salvar."
                }
            saving = false
        }
    }

    fun findNext(backwards: Boolean = false) {
        val query = findQuery
        if (query.isEmpty()) return
        val text = value.text
        val index =
            if (backwards) {
                val start = (value.selection.min - 1).coerceAtLeast(0)
                text.lastIndexOf(query, start, ignoreCase = true)
                    .takeIf { it >= 0 }
                    ?: text.lastIndexOf(query, ignoreCase = true)
            } else {
                text.indexOf(query, value.selection.max, ignoreCase = true)
                    .takeIf { it >= 0 }
                    ?: text.indexOf(query, 0, ignoreCase = true)
            }
        if (index >= 0) {
            value = value.copy(selection = TextRange(index, index + query.length))
            statusMessage = null
        } else {
            statusMessage = "“$query” não encontrado."
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) {
                    return@onPreviewKeyEvent false
                }
                when (event.key) {
                    Key.S -> {
                        save(forceSaveAs = event.isShiftPressed)
                        true
                    }
                    Key.F -> {
                        findOpen = true
                        true
                    }
                    Key.O -> {
                        picker(arrayOf("text/*", "application/json", "application/xml", "*/*"))
                        true
                    }
                    Key.Equals, Key.Plus -> {
                        fontSize = (fontSize + 1).coerceAtMost(32)
                        true
                    }
                    Key.Minus -> {
                        fontSize = (fontSize - 1).coerceAtLeast(8)
                        true
                    }
                    else -> false
                }
            },
    ) {
        DocumentToolbar {
            ToolbarButton("Abrir") {
                picker(arrayOf("text/*", "application/json", "application/xml", "*/*"))
            }
            ToolbarButton(
                if (saving) "Salvando…" else "Salvar",
                enabled = !saving && readOnlyReason == null && (dirty || document == null),
            ) { save() }
            ToolbarButton("Salvar como", enabled = !saving) { save(forceSaveAs = true) }
            ToolbarButton("Localizar", selected = findOpen) { findOpen = !findOpen }
            ToolbarButton("Quebra", selected = wordWrap) { wordWrap = !wordWrap }
            ToolbarButton("A−") { fontSize = (fontSize - 1).coerceAtLeast(8) }
            ToolbarButton("A+") { fontSize = (fontSize + 1).coerceAtMost(32) }
        }

        if (findOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { findQuery = it },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(max = 48.dp),
                    singleLine = true,
                    placeholder = { Text("Localizar", fontSize = 11.sp) },
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                )
                ToolbarButton("↑") { findNext(backwards = true) }
                ToolbarButton("↓") { findNext() }
            }
        }

        readOnlyReason?.let { reason ->
            Text(
                reason,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                fontSize = 11.sp,
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            val pendingBinary = binaryPending
            when {
                loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                error != null ->
                    DocumentError(
                        message = error.orEmpty(),
                        onOpenWithAndroid = document?.let { { onOpenWithAndroid(it) } },
                    )

                pendingBinary != null ->
                    DocumentEmptyState(
                        app = DesktopApp.NOTEPAD,
                        message =
                            "Este arquivo parece ser binário (não é texto). " +
                                "Mostrar o conteúdo como texto pode exibir caracteres sem sentido.",
                        onOpen = {
                            picker(arrayOf("text/*", "*/*"))
                        },
                        extra = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        binaryPending = null
                                        applyDecoded(pendingBinary, truncated = false)
                                        readOnlyReason =
                                            "Arquivo binário exibido como texto (somente leitura)."
                                    }
                                ) { Text("Mostrar mesmo assim") }
                                if (document != null) {
                                    OutlinedButton(onClick = { onOpenWithAndroid(document) }) {
                                        Text("Outro aplicativo…")
                                    }
                                }
                            }
                        },
                    )

                readOnlyReason != null ->
                    ReadOnlyTextView(
                        text = value.text,
                        fontSize = fontSize,
                        wordWrap = wordWrap,
                    )

                else ->
                    EditableTextArea(
                        value = value,
                        onValueChange = { value = it },
                        fontSize = fontSize,
                        wordWrap = wordWrap,
                    )
            }
        }

        val (line, column) =
            remember(value.text, value.selection) {
                pocketLineColumn(value.text, value.selection.start)
            }
        DocumentStatusBar(
            left =
                statusMessage
                    ?: "Ln $line, Col $column  ·  ${value.text.length} caracteres",
            right = "${meta.encodingLabel}  ·  ${meta.lineEnding.label}",
        )
    }
}

@Composable
private fun EditableTextArea(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    fontSize: Int,
    wordWrap: Boolean,
) {
    val style =
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontSize = fontSize.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minWidth = maxWidth
        val minHeight = maxHeight
        val vertical = rememberScrollState()
        val horizontal = rememberScrollState()
        val fieldModifier =
            if (wordWrap) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(vertical)
                    .padding(10.dp)
            } else {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(vertical)
                    .horizontalScroll(horizontal)
                    .padding(10.dp)
            }
        Box(fieldModifier) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = style,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier =
                    if (wordWrap) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = minHeight - 20.dp)
                    } else {
                        Modifier
                            .widthIn(min = minWidth - 20.dp)
                            .heightIn(min = minHeight - 20.dp)
                    },
            )
        }
    }
}

@Composable
private fun ReadOnlyTextView(
    text: String,
    fontSize: Int,
    wordWrap: Boolean,
) {
    val lines = remember(text) { text.split('\n') }
    val horizontal = rememberScrollState()
    val gutterWidth = (lines.size.toString().length * (fontSize * 0.62f) + 12).dp
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .then(if (wordWrap) Modifier else Modifier.horizontalScroll(horizontal))
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        itemsIndexed(lines) { index, line ->
            Row {
                Text(
                    (index + 1).toString(),
                    modifier = Modifier.width(gutterWidth),
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSize.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    line.ifEmpty { " " },
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSize.sp,
                    softWrap = wordWrap,
                )
            }
        }
    }
}
