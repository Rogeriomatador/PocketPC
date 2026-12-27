package dev.pocketpc.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pocketpc.core.runtime.ExecutionSubstrateStatus
import dev.pocketpc.core.update.PocketPcRuntimeBundleInstaller
import dev.pocketpc.core.update.RuntimeBundleFeed
import dev.pocketpc.core.update.remainingBytes

/**
 * One-tap setup of the PC runtime: downloads the published Ubuntu rootfs, Box64
 * and Wine packages and installs them through the verified managers.
 */
@Composable
internal fun PcRuntimeSetupCard(
    bundleInstaller: PocketPcRuntimeBundleInstaller,
    substrate: ExecutionSubstrateStatus,
    runtimeInstalled: Boolean,
    rootfsProblems: List<String>,
    box64Installed: Boolean,
    wineInstalled: Boolean,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onFinished: suspend () -> Unit,
) {
    var feed by remember { mutableStateOf<RuntimeBundleFeed?>(null) }
    var feedChecked by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf("") }
    val progress by bundleInstaller.progress.collectAsState()
    val rootfsReady = runtimeInstalled && rootfsProblems.isEmpty()
    val allReady = rootfsReady && box64Installed && wineInstalled

    LaunchedEffect(bundleInstaller) {
        bundleInstaller.fetchFeed()
            .onSuccess { feed = it }
            .onFailure { feedError = "Não consegui ler a lista de pacotes: ${it.message ?: it.javaClass.simpleName}" }
        feedChecked = true
    }
    LaunchedEffect(progress.running) {
        if (progress.running) onBusyChange(true)
    }
    LaunchedEffect(progress.finishedAtMillis) {
        if (bundleInstaller.acknowledgeFinish(progress.finishedAtMillis)) {
            onBusyChange(false)
            onFinished()
        }
    }

    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Runtime do PC", style = MaterialTheme.typography.titleSmall)
            Text(
                if (substrate.prootReady) {
                    "PRoot desta versão: aprovado para Home Test e conferido (SHA-256)."
                } else {
                    "PRoot desta versão ainda não está aprovado; sem ele o Linux não executa."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                buildString {
                    append("Linux (Ubuntu): ")
                    append(
                        when {
                            rootfsReady -> "pronto"
                            runtimeInstalled -> "instalado, falta preparar"
                            else -> "não instalado"
                        },
                    )
                    append(" • Box64: ")
                    append(if (box64Installed) "instalado" else "não instalado")
                    append(" • Wine: ")
                    append(if (wineInstalled) "instalado" else "não instalado")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (runtimeInstalled && rootfsProblems.isNotEmpty()) {
                Text(
                    "O Linux não está pronto: " + rootfsProblems.joinToString("; "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val currentFeed = feed
            when {
                allReady -> Unit
                progress.running -> Unit
                !feedChecked -> Text("Procurando pacotes publicados…", style = MaterialTheme.typography.bodySmall)
                currentFeed == null && feedError.isEmpty() ->
                    Text(
                        "Os pacotes do runtime ainda não foram publicados para esta versão.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                currentFeed != null -> {
                    val toolIds =
                        buildSet {
                            if (box64Installed) add("box64")
                            if (wineInstalled) add("wine")
                        }
                    val remaining = currentFeed.remainingBytes(runtimeInstalled, toolIds)
                    Button(
                        enabled = !busy,
                        onClick = { bundleInstaller.start() },
                    ) {
                        Text(
                            if (remaining > 0L) {
                                "Baixar e instalar (${formatRuntimeBytes(remaining)})"
                            } else {
                                "Preparar o Linux"
                            },
                        )
                    }
                }
            }
            if (feedError.isNotEmpty()) {
                Text(feedError, style = MaterialTheme.typography.bodySmall)
            }
            if (progress.message.isNotEmpty()) {
                Text(progress.message, style = MaterialTheme.typography.bodySmall)
            }
            if (!allReady) {
                Text(
                    "Use Wi-Fi: o download é grande. Tudo é conferido por SHA-256 antes de instalar. " +
                        "A instalação continua mesmo se você rolar ou minimizar a janela.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun formatRuntimeBytes(bytes: Long): String {
    val mib = bytes / (1024.0 * 1024.0)
    return if (mib >= 1024.0) "%.1f GB".format(mib / 1024.0) else "%.0f MB".format(mib)
}
