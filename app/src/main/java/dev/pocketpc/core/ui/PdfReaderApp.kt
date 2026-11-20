package dev.pocketpc.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpc.core.desktop.DesktopApp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.storage.StorageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val PDF_MAX_RENDER_WIDTH_PX = 2600
private const val PDF_BITMAP_CACHE_PAGES = 8

/**
 * Owns a platform [PdfRenderer]. The renderer allows a single open page at a
 * time and is not thread safe, so every call goes through one mutex on a
 * single-threaded dispatcher.
 */
private class PdfDocumentSession(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    val pageSizes: List<Pair<Int, Int>>,
) {
    private val mutex = Mutex()
    private val cache = LinkedHashMap<String, ImageBitmap>(16, 0.75f, true)
    var closed = false
        private set

    val pageCount: Int get() = pageSizes.size

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun render(index: Int, widthPx: Int): ImageBitmap? =
        withContext(PDF_DISPATCHER) {
            mutex.withLock {
                if (closed) return@withLock null
                val key = "$index@$widthPx"
                cache[key]?.let { return@withLock it }
                val (pageWidth, pageHeight) = pageSizes[index]
                val width = widthPx.coerceIn(64, PDF_MAX_RENDER_WIDTH_PX)
                val height =
                    (width.toFloat() * pageHeight / pageWidth.coerceAtLeast(1))
                        .roundToInt()
                        .coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(AndroidColor.WHITE)
                renderer.openPage(index).use { page ->
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                val image = bitmap.asImageBitmap()
                cache[key] = image
                while (cache.size > PDF_BITMAP_CACHE_PAGES) {
                    cache.remove(cache.keys.first())
                }
                image
            }
        }

    suspend fun close() {
        withContext(PDF_DISPATCHER) {
            mutex.withLock {
                if (!closed) {
                    closed = true
                    cache.clear()
                    runCatching { renderer.close() }
                    runCatching { descriptor.close() }
                }
            }
        }
    }

    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        val PDF_DISPATCHER = Dispatchers.IO.limitedParallelism(1)

        suspend fun open(context: Context, uri: Uri): PdfDocumentSession =
            withContext(PDF_DISPATCHER) {
                val descriptor =
                    context.contentResolver.openFileDescriptor(uri, "r")
                        ?: error("O provedor não abriu o PDF.")
                try {
                    val renderer = PdfRenderer(descriptor)
                    val sizes =
                        (0 until renderer.pageCount).map { index ->
                            renderer.openPage(index).use { it.width to it.height }
                        }
                    PdfDocumentSession(descriptor, renderer, sizes)
                } catch (security: SecurityException) {
                    descriptor.close()
                    throw IllegalStateException(
                        "Este PDF é protegido por senha. Abra-o com outro aplicativo.",
                        security,
                    )
                } catch (failure: Exception) {
                    descriptor.close()
                    throw IllegalStateException(
                        "O PDF está corrompido ou usa um recurso não suportado.",
                        failure,
                    )
                }
            }
    }
}

/** PocketPC PDF Reader: continuous pages, zoom and page navigation. */
@Composable
fun PdfReaderApp(
    document: DesktopDocument?,
    storage: StorageRepository,
    onDocumentChanged: (DesktopDocument) -> Unit,
    onOpenWithAndroid: (DesktopDocument) -> Unit,
) {
    val picker = rememberDocumentPicker(storage, onDocumentChanged)

    if (document == null) {
        DocumentEmptyState(
            app = DesktopApp.PDF_READER,
            message = "Abra um documento PDF para ler.",
            onOpen = { picker(arrayOf("application/pdf")) },
        )
        return
    }

    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var session by remember(document.uri) { mutableStateOf<PdfDocumentSession?>(null) }
    var error by remember(document.uri) { mutableStateOf<String?>(null) }
    var zoom by remember(document.uri) { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()

    LaunchedEffect(document.uri) {
        val opened =
            runCatching { PdfDocumentSession.open(context, Uri.parse(document.uri)) }
                .getOrElse {
                    error = it.message ?: "Falha ao abrir o PDF."
                    return@LaunchedEffect
                }
        session = opened
        try {
            awaitCancellation()
        } finally {
            session = null
            withContext(NonCancellable) { opened.close() }
        }
    }

    val current = session
    val pageCount = current?.pageCount ?: 0
    val currentPage = (listState.firstVisibleItemIndex + 1).coerceAtMost(pageCount.coerceAtLeast(1))

    Column(Modifier.fillMaxSize()) {
        DocumentToolbar {
            ToolbarButton("◀", enabled = currentPage > 1) {
                scope.launch { listState.animateScrollToItem((currentPage - 2).coerceAtLeast(0)) }
            }
            Text(
                if (pageCount > 0) "$currentPage / $pageCount" else "…",
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            ToolbarButton("▶", enabled = currentPage < pageCount) {
                scope.launch { listState.animateScrollToItem(currentPage.coerceAtMost(pageCount - 1)) }
            }
            ToolbarButton("−") { zoom = (zoom / 1.25f).coerceAtLeast(0.5f) }
            ToolbarButton("${(zoom * 100).roundToInt()}%") { zoom = 1f }
            ToolbarButton("+") { zoom = (zoom * 1.25f).coerceAtMost(4f) }
            ToolbarButton("Abrir") { picker(arrayOf("application/pdf")) }
            ToolbarButton("Outro app") { onOpenWithAndroid(document) }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF3A3D44)),
        ) {
            when {
                error != null ->
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                        DocumentError(
                            message = error.orEmpty(),
                            onOpenWithAndroid = { onOpenWithAndroid(document) },
                        )
                    }

                current == null ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                else ->
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val pageWidth = (maxWidth - 24.dp) * zoom
                        val pageWidthPx = with(density) { pageWidth.roundToPx() }
                        val horizontal = rememberScrollState()
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(horizontal),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            items(count = current.pageCount, key = { it }) { index ->
                                PdfPage(
                                    session = current,
                                    index = index,
                                    width = pageWidth,
                                    widthPx = pageWidthPx,
                                )
                            }
                        }
                    }
            }
        }

        DocumentStatusBar(
            left = document.name,
            right = if (pageCount > 0) "$pageCount página(s)" else "",
        )
    }
}

@Composable
private fun PdfPage(
    session: PdfDocumentSession,
    index: Int,
    width: androidx.compose.ui.unit.Dp,
    widthPx: Int,
) {
    val (pageWidth, pageHeight) = session.pageSizes[index]
    val ratio = pageHeight.toFloat() / pageWidth.coerceAtLeast(1)
    var image by remember(index, widthPx) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(index, widthPx) {
        image = runCatching { session.render(index, widthPx) }.getOrNull()
    }

    Box(
        modifier = Modifier
            .width(width)
            .height(width * ratio)
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap == null) {
            Text("Página ${index + 1}", color = Color.Gray, fontSize = 11.sp)
        } else {
            Image(
                bitmap = bitmap,
                contentDescription = "Página ${index + 1}",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
