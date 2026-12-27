package dev.pocketpc.core.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.net.Uri
import dev.pocketpc.core.runtime.BundledPcGames
import dev.pocketpc.core.runtime.PcApplicationGraphicsProfile
import dev.pocketpc.core.runtime.PcApplicationTarget
import dev.pocketpc.core.runtime.RobloxPlatformPolicy
import dev.pocketpc.core.runtime.RobloxRoute
import dev.pocketpc.core.storage.PocketDriveDirectory
import dev.pocketpc.core.storage.StorageEntry
import dev.pocketpc.core.storage.StorageRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Comece por aqui" cards at the top of Runtimes: install the bundled Windows
 * game into P:\Games with one tap, and open Roblox the way that actually works.
 */
@Composable
internal fun PcStarterContentCards(
    onSelectTarget: (PcApplicationTarget) -> Unit,
) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val storage = remember(appContext) { StorageRepository(appContext) }
    val gameBundled = remember(appContext) { bundledGameAvailable(appContext) }

    var installing by remember { mutableStateOf(false) }
    var installedEntry by remember { mutableStateOf<StorageEntry?>(null) }
    var gameStatus by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "Jogo Windows incluído: Pocket Mines",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "Campo Minado original para Windows 64 bits (GDI), feito para " +
                        "testar o runtime. Instala em P:\\Games e abre aqui no PocketPC. " +
                        "A execução depende dos pacotes PRoot, Box64 e Wine abaixo e ainda " +
                        "não tem validação física completa.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!gameBundled) {
                    Text(
                        "Esta versão do app não trouxe o Pocket Mines. Ele vem nas " +
                            "atualizações publicadas pela Central de Atualizações.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = gameBundled && !installing,
                        onClick = {
                            installing = true
                            gameStatus = "Verificando e copiando para P:\\Games…"
                            scope.launch {
                                val result = installBundledPocketMines(appContext, storage)
                                installing = false
                                result
                                    .onSuccess { entry ->
                                        installedEntry = entry
                                        gameStatus = "Instalado em P:\\Games\\${entry.name}."
                                    }
                                    .onFailure { error ->
                                        if (error is CancellationException) throw error
                                        gameStatus = "Não foi possível instalar: " +
                                            (error.message ?: error.javaClass.simpleName)
                                    }
                            }
                        },
                    ) { Text(if (installing) "Instalando…" else "Instalar em P:\\Games") }
                    val entry = installedEntry
                    if (entry != null) {
                        OutlinedButton(
                            onClick = {
                                onSelectTarget(
                                    PcApplicationTarget(
                                        uri = entry.uri,
                                        fileName = entry.name,
                                        sizeBytes = entry.size,
                                        graphicsProfile = PcApplicationGraphicsProfile.WINDOWED_GDI,
                                    ),
                                )
                                gameStatus = "Pocket Mines selecionado. Siga os passos do runtime abaixo para executar."
                            },
                        ) { Text("Abrir") }
                    }
                }
                if (gameStatus.isNotBlank()) {
                    Text(gameStatus, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium) {
            var robloxStatus by remember { mutableStateOf("") }
            val route = RobloxPlatformPolicy.route(robloxAndroidInstalled(appContext))
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Roblox", style = MaterialTheme.typography.titleSmall)
                Text(
                    RobloxPlatformPolicy.USER_SUMMARY,
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = {
                        robloxStatus =
                            when (route) {
                                RobloxRoute.OPEN_ANDROID_APP -> openRobloxAndroid(appContext)
                                RobloxRoute.INSTALL_FROM_PLAY_STORE -> openRobloxStoreListing(appContext)
                            }
                    },
                ) {
                    Text(
                        when (route) {
                            RobloxRoute.OPEN_ANDROID_APP -> "Abrir Roblox (Android)"
                            RobloxRoute.INSTALL_FROM_PLAY_STORE -> "Instalar Roblox na Play Store"
                        },
                    )
                }
                if (robloxStatus.isNotBlank()) {
                    Text(robloxStatus, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun bundledGameAvailable(context: Context): Boolean =
    runCatching {
        context.assets
            .list(BundledPcGames.ASSET_DIRECTORY)
            .orEmpty()
            .toSet()
            .containsAll(
                listOf(
                    BundledPcGames.POCKET_MINES_FILE_NAME,
                    BundledPcGames.POCKET_MINES_FILE_NAME + ".sha256",
                ),
            )
    }.getOrDefault(false)

private suspend fun installBundledPocketMines(
    context: Context,
    storage: StorageRepository,
): Result<StorageEntry> {
    val expectedDigestFile =
        withContext(Dispatchers.IO) {
            runCatching {
                context.assets
                    .open(BundledPcGames.POCKET_MINES_SHA256_ASSET)
                    .use { it.readBytes().toString(Charsets.UTF_8) }
            }
        }.getOrElse { return Result.failure(it) }

    val bundledVerified =
        withContext(Dispatchers.IO) {
            runCatching {
                context.assets
                    .open(BundledPcGames.POCKET_MINES_ASSET)
                    .use { BundledPcGames.verify(it, expectedDigestFile) }
            }.getOrDefault(false)
        }
    if (!bundledVerified) {
        return Result.failure(
            IllegalStateException("o arquivo do jogo dentro do app não passou na verificação SHA-256."),
        )
    }

    // Reuse an identical copy already in P:\Games instead of piling up duplicates.
    val existing =
        storage
            .pocketDirectoryUri(PocketDriveDirectory.GAMES)
            .mapCatching { storage.list(it).getOrThrow() }
            .getOrNull()
            ?.entries
            ?.firstOrNull { !it.directory && it.name == BundledPcGames.POCKET_MINES_FILE_NAME }
    if (existing != null) {
        val same =
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver
                        .openInputStream(Uri.parse(existing.uri))
                        ?.use { BundledPcGames.verify(it, expectedDigestFile) }
                        ?: false
                }.getOrDefault(false)
            }
        if (same) return Result.success(existing)
    }

    return withContext(Dispatchers.IO) {
        runCatching { context.assets.open(BundledPcGames.POCKET_MINES_ASSET) }
    }.fold(
        onSuccess = { input ->
            try {
                storage.importIntoPocketDrive(
                    directory = PocketDriveDirectory.GAMES,
                    fileName = BundledPcGames.POCKET_MINES_FILE_NAME,
                    mimeType = "application/vnd.microsoft.portable-executable",
                    source = input,
                )
            } finally {
                runCatching { input.close() }
            }
        },
        onFailure = { Result.failure(it) },
    )
}

private fun robloxAndroidInstalled(context: Context): Boolean =
    runCatching {
        context.packageManager
            .getLaunchIntentForPackage(RobloxPlatformPolicy.ANDROID_PACKAGE) != null
    }.getOrDefault(false)

private fun openRobloxAndroid(context: Context): String {
    val intent =
        context.packageManager
            .getLaunchIntentForPackage(RobloxPlatformPolicy.ANDROID_PACKAGE)
            ?: return "O app Roblox não foi encontrado neste celular."
    return runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ""
    }.getOrElse { "O Android não abriu o Roblox: " + (it.message ?: it.javaClass.simpleName) }
}

private fun openRobloxStoreListing(context: Context): String =
    openGooglePlayListing(
        context = context,
        marketUri = RobloxPlatformPolicy.PLAY_STORE_MARKET_URI,
        webUri = RobloxPlatformPolicy.PLAY_STORE_WEB_URL,
    ).fold(
        onSuccess = { "" },
        onFailure = { "Não foi possível abrir a Play Store neste aparelho." },
    )
