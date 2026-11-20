package dev.pocketpc.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pocketpc.core.desktop.DesktopApp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.storage.PocketFileKind
import dev.pocketpc.core.storage.StorageRepository
import dev.pocketpc.core.storage.pocketFileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PHOTOS_MAX_EDGE_PX = 4096

private class DecodedPhoto(
    val image: ImageBitmap,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

/**
 * PocketPC Photos: zoom (pinch, mouse wheel, buttons), pan, rotate and
 * previous/next navigation through the images of the same folder.
 */
@Composable
fun PhotosApp(
    document: DesktopDocument?,
    storage: StorageRepository,
    onNavigate: (DesktopDocument) -> Unit,
    onOpenWithAndroid: (DesktopDocument) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val picker = rememberDocumentPicker(storage, onNavigate)

    if (document == null) {
        DocumentEmptyState(
            app = DesktopApp.PHOTOS,
            message = "Abra uma imagem PNG, JPG, WebP, GIF, BMP ou HEIC.",
            onOpen = { picker(arrayOf("image/*")) },
        )
        return
    }

    var photo by remember(document.uri) { mutableStateOf<DecodedPhoto?>(null) }
    var error by remember(document.uri) { mutableStateOf<String?>(null) }
    var scale by remember(document.uri) { mutableFloatStateOf(1f) }
    var offset by remember(document.uri) { mutableStateOf(Offset.Zero) }
    var rotation by remember(document.uri) { mutableFloatStateOf(0f) }
    var siblings by remember(document.parentUri) {
        mutableStateOf<List<DesktopDocument>>(emptyList())
    }

    LaunchedEffect(document.uri) {
        photo = null
        error = null
        runCatching { decodePhoto(context, Uri.parse(document.uri)) }
            .onSuccess { photo = it }
            .onFailure {
                error =
                    it.message
                        ?: "Formato de imagem não suportado por este Android."
            }
    }

    LaunchedEffect(document.parentUri) {
        val parent = document.parentUri ?: return@LaunchedEffect
        storage.list(parent).onSuccess { listing ->
            siblings =
                listing.entries
                    .filter {
                        !it.directory &&
                            pocketFileKind(it.name, it.mimeType) == PocketFileKind.IMAGE
                    }
                    .map {
                        DesktopDocument(
                            uri = it.uri,
                            name = it.name,
                            mimeType = it.mimeType,
                            sizeBytes = it.size,
                            parentUri = parent,
                        )
                    }
        }
    }

    val index = siblings.indexOfFirst { it.uri == document.uri }
    fun go(delta: Int) {
        if (index < 0 || siblings.isEmpty()) return
        onNavigate(siblings[(index + delta).mod(siblings.size)])
    }

    fun resetView() {
        scale = 1f
        offset = Offset.Zero
    }

    Column(Modifier.fillMaxSize()) {
        DocumentToolbar {
            ToolbarButton("◀", enabled = siblings.size > 1 && index >= 0) { go(-1) }
            ToolbarButton("▶", enabled = siblings.size > 1 && index >= 0) { go(1) }
            ToolbarButton("−") { scale = (scale / 1.25f).coerceAtLeast(0.2f) }
            ToolbarButton("${(scale * 100).toInt()}%") { resetView() }
            ToolbarButton("+") { scale = (scale * 1.25f).coerceAtMost(12f) }
            ToolbarButton("⟳") { rotation = (rotation + 90f) % 360f }
            ToolbarButton("Abrir") { picker(arrayOf("image/*")) }
            ToolbarButton("Outro app") { onOpenWithAndroid(document) }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF111317))
                .pointerInput(document.uri) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(0.2f, 12f)
                        offset += pan
                    }
                }
                .pointerInput(document.uri) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.01f) {
                                resetView()
                            } else {
                                scale = 2.5f
                            }
                        },
                    )
                }
                .pointerInput(document.uri) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll) {
                                val delta =
                                    event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (delta != 0f) {
                                    scale =
                                        (if (delta < 0f) scale * 1.15f else scale / 1.15f)
                                            .coerceIn(0.2f, 12f)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val current = photo
            when {
                error != null ->
                    DocumentError(
                        message = error.orEmpty(),
                        onOpenWithAndroid = { onOpenWithAndroid(document) },
                    )

                current == null ->
                    CircularProgressIndicator()

                else ->
                    Image(
                        bitmap = current.image,
                        contentDescription = document.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                                rotationZ = rotation
                            },
                    )
            }
        }

        val info =
            photo?.let { "${it.sourceWidth} × ${it.sourceHeight} px" } ?: "Carregando…"
        DocumentStatusBar(
            left =
                buildString {
                    append(document.name)
                    if (document.sizeBytes >= 0) {
                        append("  ·  ")
                        append(formatBytes(document.sizeBytes))
                    }
                },
            right =
                if (index >= 0 && siblings.size > 1) {
                    "$info  ·  ${index + 1} de ${siblings.size}"
                } else {
                    info
                },
        )
    }
}

private suspend fun decodePhoto(context: Context, uri: Uri): DecodedPhoto =
    withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            var width = 0
            var height = 0
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap =
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    width = info.size.width
                    height = info.size.height
                    val largest = maxOf(width, height)
                    if (largest > PHOTOS_MAX_EDGE_PX) {
                        val ratio = PHOTOS_MAX_EDGE_PX.toFloat() / largest
                        decoder.setTargetSize(
                            (width * ratio).toInt().coerceAtLeast(1),
                            (height * ratio).toInt().coerceAtLeast(1),
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            DecodedPhoto(bitmap.asImageBitmap(), width, height)
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (
                bounds.outWidth / sample > PHOTOS_MAX_EDGE_PX ||
                bounds.outHeight / sample > PHOTOS_MAX_EDGE_PX
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap: Bitmap =
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                } ?: error("Formato de imagem não suportado.")
            DecodedPhoto(bitmap.asImageBitmap(), bounds.outWidth, bounds.outHeight)
        }
    }
