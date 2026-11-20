package dev.pocketpc.core.ui

import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.pocketpc.core.desktop.DesktopApp
import dev.pocketpc.core.desktop.DesktopDocument
import dev.pocketpc.core.storage.PocketFileKind
import dev.pocketpc.core.storage.StorageRepository
import dev.pocketpc.core.storage.pocketFileKind
import kotlinx.coroutines.delay

private val PLAYBACK_SPEEDS = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

/**
 * PocketPC Media Player: plays video and audio with Android's platform
 * decoders (whatever codecs this phone supports), with seek, speed, loop and
 * mute controls.
 */
@Composable
fun MediaPlayerApp(
    document: DesktopDocument?,
    storage: StorageRepository,
    onDocumentChanged: (DesktopDocument) -> Unit,
    onOpenWithAndroid: (DesktopDocument) -> Unit,
) {
    val picker = rememberDocumentPicker(storage, onDocumentChanged)

    if (document == null) {
        DocumentEmptyState(
            app = DesktopApp.MEDIA_PLAYER,
            message = "Abra um vídeo (MP4, MKV, WebM…) ou uma música (MP3, FLAC, OGG…).",
            onOpen = { picker(arrayOf("video/*", "audio/*")) },
        )
        return
    }

    key(document.uri) {
        MediaPlayerSurface(
            document = document,
            onOpen = { picker(arrayOf("video/*", "audio/*")) },
            onOpenWithAndroid = { onOpenWithAndroid(document) },
        )
    }
}

@Composable
private fun MediaPlayerSurface(
    document: DesktopDocument,
    onOpen: () -> Unit,
    onOpenWithAndroid: () -> Unit,
) {
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    var hasVideo by remember {
        mutableStateOf(pocketFileKind(document.name, document.mimeType) != PocketFileKind.AUDIO)
    }
    var muted by remember { mutableStateOf(false) }
    var looping by remember { mutableStateOf(false) }
    var speedIndex by remember { mutableIntStateOf(1) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            videoView?.stopPlayback()
            videoView = null
            player = null
        }
    }

    LaunchedEffect(prepared) {
        while (prepared) {
            val view = videoView ?: break
            if (seeking == null) {
                position = view.currentPosition.toLong()
            }
            playing = view.isPlaying
            delay(if (playing) 250L else 600L)
        }
    }

    fun togglePlay() {
        val view = videoView ?: return
        if (view.isPlaying) view.pause() else view.start()
        playing = view.isPlaying
    }

    fun applySpeed(index: Int) {
        speedIndex = index
        val mp = player ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val wasPlaying = mp.isPlaying
                mp.playbackParams = PlaybackParams().setSpeed(PLAYBACK_SPEEDS[index])
                if (!wasPlaying) mp.pause()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    // VideoView sizes itself to the video's aspect ratio; the
                    // wrapping FrameLayout keeps it centered in the window.
                    android.widget.FrameLayout(context).apply {
                        val view = VideoView(context)
                        addView(
                            view,
                            android.widget.FrameLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.Gravity.CENTER,
                            ),
                        )
                        view.setOnPreparedListener { mp ->
                            player = mp
                            prepared = true
                            duration = mp.duration.toLong().coerceAtLeast(0L)
                            hasVideo = mp.videoWidth > 0 && mp.videoHeight > 0
                            mp.isLooping = looping
                            if (muted) mp.setVolume(0f, 0f)
                            view.start()
                            playing = true
                        }
                        view.setOnCompletionListener {
                            playing = false
                            position = duration
                        }
                        view.setOnErrorListener { _, what, extra ->
                            error =
                                "O Android não conseguiu reproduzir este arquivo " +
                                    "(codec ou formato não suportado: $what/$extra)."
                            prepared = false
                            true
                        }
                        view.setVideoURI(Uri.parse(document.uri))
                        videoView = view
                    }
                },
            )

            if (!hasVideo && error == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF151821))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    AppIconTile(app = DesktopApp.MEDIA_PLAYER, size = 72, active = playing)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        document.name,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            error?.let { message ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    DocumentError(message = message, onOpenWithAndroid = onOpenWithAndroid)
                }
            }
        }

        Surface(tonalElevation = 2.dp) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatDuration(seeking?.toLong() ?: position),
                        fontSize = 10.sp,
                        modifier = Modifier.width(52.dp),
                    )
                    Slider(
                        value =
                            (seeking ?: position.toFloat())
                                .coerceIn(0f, duration.toFloat().coerceAtLeast(1f)),
                        onValueChange = { seeking = it },
                        onValueChangeFinished = {
                            seeking?.let { target ->
                                videoView?.seekTo(target.toInt())
                                position = target.toLong()
                            }
                            seeking = null
                        },
                        valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                        enabled = prepared && duration > 0,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        formatDuration(duration),
                        fontSize = 10.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(52.dp),
                    )
                }
XX, enabled = prepared) {
                        videoView?.let { it.seekTo((it.currentPosition - 10_000).coerceAtLeast(0)) }
                    }
                    ToolbarButton(if (playing) "❚❚ Pausar" else "▶ Reproduzir", enabled = prepared) {
                        togglePlay()
                    }
                    ToolbarButton("+10s", enabled = prepared) {
                        videoView?.let {
                            it.seekTo((it.currentPosition + 10_000).coerceAtMost(duration.toInt()))
                        }
                    }
                    ToolbarButton(if (muted) "Som: off" else "Som: on", enabled = prepared) {
                        muted = !muted
                        val volume = if (muted) 0f else 1f
                        runCatching { player?.setVolume(volume, volume) }
                    }
                    ToolbarButton("Repetir", selected = looping, enabled = prepared) {
                        looping = !looping
                        runCatching { player?.isLooping = looping }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        ToolbarButton("${PLAYBACK_SPEEDS[speedIndex]}x", enabled = prepared) {
                            applySpeed((speedIndex + 1) % PLAYBACK_SPEEDS.size)
                        }
                    }
                    ToolbarButton("Abrir") { onOpen() }
                }
            }
        }
    }
}
