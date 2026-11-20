package dev.pocketpc.core.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpc.core.desktop.DesktopApp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.storage.PocketFileKind
import dev.pocketpc.core.storage.PocketOpener
import dev.pocketpc.core.storage.StorageRepository
import dev.pocketpc.core.storage.pocketFileKind
import dev.pocketpc.core.storage.pocketOpenersFor
import kotlinx.coroutines.launch

/**
 * Lets a document program open a file chosen with the Android document
 * picker, for windows started from the Start menu without a file.
 */
@Composable
internal fun rememberDocumentPicker(
    storage: StorageRepository,
    onPicked: (DesktopDocument) -> Unit,
): (Array<String>) -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                scope.launch {
                    val described =
                        storage.describeDocument(uri.toString()).getOrNull()
                    onPicked(
                        DesktopDocument(
                            uri = uri.toString(),
                            name = described?.name ?: "arquivo",
                            mimeType = described?.mimeType,
                            sizeBytes = described?.size ?: -1L,
                        )
                    )
                }
            }
        }
    return { types -> launcher.launch(types) }
}

@Composable
internal fun DocumentEmptyState(
    app: DesktopApp,
    message: String,
    onOpen: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIconTile(app = app, size = 56)
            Text(
                app.label,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onOpen) {
                Text("Abrir arquivo…")
            }
            extra?.invoke()
        }
    }
}

@Composable
internal fun DocumentError(
    message: String,
    onOpenWithAndroid: (() -> Unit)?,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Não foi possível abrir",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.error,
            )
            if (onOpenWithAndroid != null) {
                OutlinedButton(onClick = onOpenWithAndroid) {
                    Text("Abrir com outro aplicativo…")
                }
            }
        }
    }
}

@Composable
internal fun DocumentToolbar(
    content: @Composable RowScope.() -> Unit,
) {
    Surface(tonalElevation = 1.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

@Composable
internal fun ToolbarButton(
    label: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors =
        if (selected) {
            ButtonDefaults.filledTonalButtonColors()
        } else {
            ButtonDefaults.outlinedButtonColors()
        }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = colors,
        modifier = Modifier
            .height(32.dp)
            .widthIn(min = 34.dp),
        contentPadding = PaddingValues(horizontal = 8.dp),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
internal fun DocumentStatusBar(
    left: String,
    right: String = "",
) {
    Surface(tonalElevation = 1.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                left,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (right.isNotEmpty()) {
                Spacer(Modifier.width(12.dp))
                Text(right, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

/** PC-style "Abrir com" dialog listing every program able to open a file. */
@Composable
internal fun OpenWithDialog(
    document: DesktopDocument,
    onPick: (PocketOpener) -> Unit,
    onDismiss: () -> Unit,
) {
    val kind = pocketFileKind(document.name, document.mimeType)
    val openers = pocketOpenersFor(kind)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Abrir com",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "${document.name}  ·  ${kind.label}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(openers) { opener ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(opener) },
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation =
                                if (opener == openers.first()) 4.dp else 1.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val app = opener.desktopApp()
                                if (app != null) {
                                    AppIconTile(app = app, size = 30)
                                } else {
                                    Surface(
                                        modifier = Modifier.size(30.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("A", fontSize = 13.sp)
                                        }
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        opener.label +
                                            if (opener == openers.first()) "  (padrão)" else "",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        opener.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        },
    )
}

internal fun PocketOpener.desktopApp(): DesktopApp? =
    when (this) {
        PocketOpener.NOTEPAD -> DesktopApp.NOTEPAD
        PocketOpener.PHOTOS -> DesktopApp.PHOTOS
        PocketOpener.MEDIA_PLAYER -> DesktopApp.MEDIA_PLAYER
        PocketOpener.PDF_READER -> DesktopApp.PDF_READER
        PocketOpener.ARCHIVES -> DesktopApp.ARCHIVES
        PocketOpener.BROWSER -> DesktopApp.BROWSER
        PocketOpener.PC_RUNTIME -> DesktopApp.RUNTIMES
        PocketOpener.ANDROID_INSTALLER -> DesktopApp.APPS
        PocketOpener.ANDROID_APP -> null
    }

internal fun formatDuration(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

/** Short type badge used by the Explorer and archive listings. */
internal fun pocketKindGlyph(kind: PocketFileKind): String =
    when (kind) {
        PocketFileKind.TEXT -> "TXT"
        PocketFileKind.CODE -> "</>"
        PocketFileKind.IMAGE -> "IMG"
        PocketFileKind.VIDEO -> "VID"
        PocketFileKind.AUDIO -> "MUS"
        PocketFileKind.PDF -> "PDF"
        PocketFileKind.ZIP_ARCHIVE,
        PocketFileKind.OTHER_ARCHIVE,
        -> "ZIP"
        PocketFileKind.WEB_PAGE -> "WEB"
        PocketFileKind.INTERNET_SHORTCUT -> "URL"
        PocketFileKind.OFFICE_DOCUMENT -> "DOC"
        PocketFileKind.EBOOK -> "BOOK"
        PocketFileKind.FONT -> "FNT"
        PocketFileKind.ANDROID_PACKAGE,
        PocketFileKind.ANDROID_BUNDLE,
        -> "APK"
        PocketFileKind.PC_INSTALLER -> "PC"
        PocketFileKind.DISK_IMAGE -> "ISO"
        PocketFileKind.UNKNOWN -> "•"
    }
