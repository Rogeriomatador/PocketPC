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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pocketpc.core.runtime.ExecutionSubstrateStatus
import dev.pocketpc.core.update.PocketPcRuntimeBundleInstaller
import dev.pocketpc.core.update.RuntimeBundleFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One-tap setup of the PC runtime: downloads the published Ubuntu rootfs, Box64
 * and Wine packages and installs them through the verified managers.
 */
@Composable
internal fun PcRuntimeSetupCard(
    bundleInstaller: PocketPcRuntimeBundleInstaller,
    substrate: ExecutionSubstrateStatus,
    runtimeInstalled: Boolean,
    box64Installed: Boolean,
    wineInstalled: Boolean,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onFinished: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var feed by remember { mutableStateOf<RuntimeBundleFeed?>(null) }
    var feedChecked by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val allInstalled = runtimeInstalled && box64Installed && wineInstalled

    LaunchedEffect(bundleInstaller) {
        bundleInstaller.fetchFeed()
            .onSuccess { feed = it }
            .onFailure { message = "Não consegui ler a lista de pacotes: ${it.message ?: it.javaClass.simpleName}" }
        feedChecked = true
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
                    append(if (runtimeInstalled) "instalado" else "não instalado")
                    append(" • Box64: ")
                    append(if (box64Installed) "instalado" else "não instalado")
                    append(" • Wine: ")
                    append(if (wineInstalled) "instalado" else "não instalado")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            val currentFeed = feed
            when {
                allInstalled -> Unit
                !feedChecked -> Text("Procurando pacotes publicados…", style = MaterialTheme.typography.bodySmall)
                currentFeed == null && message.isEmpty() ->
                    Text(
                        "Os pacotes do runtime ainda não foram publicados para esta versão.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                currentFeed != null ->
                    Button(
                        enabled = !busy,
                        onClick = {
                            onBusyChange(true)
                            scope.launch {
                                try {
                                    bundleInstaller
                                        .installAll { text ->
                                            withContext(Dispatchers.Main) { message = text }
                                        }
                                        .onSuccess {
                                            message =
                                                "Runtime instalado: Linux ${it.runtime.manifest.version}, " +
                                                    it.tools.joinToString { tool -> tool.manifest.id + " " + tool.manifest.version } +
                                                    "."
                                        }
                                        .onFailure {
                                            if (it is CancellationException) throw it
                                            message = "A instalação parou: ${it.message ?: it.javaClass.simpleName}"
                                        }
                                    onFinished()
                                } finally {
                                    onBusyChange(false)
                                }
                            }
                        },
                    ) {
                        Text("Baixar e instalar (${formatRuntimeBytes(currentFeed.totalBytes)})")
                    }
            }
            if (message.isNotEmpty()) {
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
            if (!allInstalled) {
                Text(
                    "Use Wi-Fi: o download é grande. Tudo é conferido por SHA-256 antes de instalar.",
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
