package dev.pocketpc.core.update

import android.content.Context
import android.net.Uri
import dev.pocketpc.core.BuildConfig
import dev.pocketpc.core.runtime.GuestToolInstallManager
import dev.pocketpc.core.runtime.GuestToolPackageManager
import dev.pocketpc.core.runtime.InstalledGuestTool
import dev.pocketpc.core.runtime.InstalledRuntime
import dev.pocketpc.core.runtime.RootfsExecutionReadinessProbe
import dev.pocketpc.core.runtime.RootfsLinkManager
import dev.pocketpc.core.runtime.RuntimeInstallManager
import dev.pocketpc.core.runtime.RuntimePackageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads the PC runtime (Ubuntu rootfs, Box64 and Wine) that the Home Test
 * channel publishes in Rogeriomatador/PocketPC-Updates, then hands every file to
 * the existing verified staging and install managers. Nothing here bypasses the
 * manifest, SHA-256 or trust-policy checks those managers already enforce.
 */
internal const val RUNTIME_BUNDLE_FEED_URL =
    "https://raw.githubusercontent.com/Rogeriomatador/PocketPC-Updates/main/runtime/latest.json"

internal const val RUNTIME_BUNDLE_ASSET_PREFIX =
    "https://github.com/Rogeriomatador/PocketPC-Updates/releases/download/"

internal val RUNTIME_BUNDLE_TOOL_IDS = listOf("box64", "wine")

private const val MAX_FEED_BYTES = 64 * 1024
private const val MAX_MANIFEST_BYTES = 256L * 1024L
private const val MAX_ARCHIVE_BYTES = 2L * 1024L * 1024L * 1024L

data class RuntimeBundleFile(
    val url: String,
    val sha256: String,
    val bytes: Long,
)

data class RuntimeBundleRootfs(
    val id: String,
    val version: String,
    val manifest: RuntimeBundleFile,
    val archive: RuntimeBundleFile,
)

data class RuntimeBundleTool(
    val id: String,
    val version: String,
    val file: RuntimeBundleFile,
)

data class RuntimeBundleFeed(
    val releaseTag: String,
    val rootfs: RuntimeBundleRootfs,
    val tools: List<RuntimeBundleTool>,
) {
    val totalBytes: Long
        get() =
            rootfs.manifest.bytes +
                rootfs.archive.bytes +
                tools.sumOf { it.file.bytes }
}

/** Process-wide progress of the one-tap runtime install, so it survives the UI. */
data class RuntimeBundleProgress(
    val running: Boolean = false,
    val message: String = "",
    val failed: Boolean = false,
    val finishedAtMillis: Long = 0L,
)

/** Bytes the one-tap install still has to download for what is missing. */
internal fun RuntimeBundleFeed.remainingBytes(
    rootfsInstalled: Boolean,
    installedToolIds: Set<String>,
): Long =
    (if (rootfsInstalled) 0L else rootfs.manifest.bytes + rootfs.archive.bytes) +
        tools.filter { it.id !in installedToolIds }.sumOf { it.file.bytes }

data class RuntimeBundleOutcome(
    val runtime: InstalledRuntime,
    val tools: List<InstalledGuestTool>,
    val downloadedBytes: Long,
)

private val safeName = Regex("^[A-Za-z0-9._+-]{1,128}$")
private val sha256Regex = Regex("^[0-9a-f]{64}$")

private fun parseFile(
    json: JSONObject,
    maxBytes: Long,
    label: String,
): RuntimeBundleFile {
    val url = json.optString("url", "")
    val sha256 = json.optString("sha256", "").lowercase()
    val bytes = json.optLong("bytes", -1L)
    require(
        url.startsWith(RUNTIME_BUNDLE_ASSET_PREFIX) &&
            url.length <= 512 &&
            !url.contains("..") &&
            !url.contains('?') &&
            !url.contains('#') &&
            !url.contains('@')
    ) {
        "RUNTIME_BUNDLE_URL_NOT_TRUSTED:$label"
    }
    require(sha256Regex.matches(sha256)) {
        "RUNTIME_BUNDLE_SHA256_INVALID:$label"
    }
    require(bytes in 1L..maxBytes) {
        "RUNTIME_BUNDLE_SIZE_INVALID:$label"
    }
    return RuntimeBundleFile(url = url, sha256 = sha256, bytes = bytes)
}

internal fun parseRuntimeBundleFeed(
    raw: String,
    expectedPackageName: String,
): RuntimeBundleFeed? {
    val root = JSONObject(raw)
    require(root.optInt("schemaVersion", 0) == 1) {
        "RUNTIME_BUNDLE_SCHEMA_UNSUPPORTED"
    }
    require(root.optString("packageName", "") == expectedPackageName) {
        "RUNTIME_BUNDLE_PACKAGE_MISMATCH"
    }
    if (!root.optBoolean("published", false)) return null

    val releaseTag = root.optString("releaseTag", "")
    require(safeName.matches(releaseTag)) {
        "RUNTIME_BUNDLE_RELEASE_TAG_INVALID"
    }

    val rootfsJson =
        root.optJSONObject("rootfs")
            ?: error("RUNTIME_BUNDLE_ROOTFS_MISSING")
    val rootfsId = rootfsJson.optString("id", "")
    val rootfsVersion = rootfsJson.optString("version", "")
    require(safeName.matches(rootfsId) && safeName.matches(rootfsVersion)) {
        "RUNTIME_BUNDLE_ROOTFS_IDENTITY_INVALID"
    }
    val rootfs =
        RuntimeBundleRootfs(
            id = rootfsId,
            version = rootfsVersion,
            manifest =
                parseFile(
                    rootfsJson.getJSONObject("manifest"),
                    MAX_MANIFEST_BYTES,
                    "rootfs-manifest",
                ),
            archive =
                parseFile(
                    rootfsJson.getJSONObject("archive"),
                    MAX_ARCHIVE_BYTES,
                    "rootfs-archive",
                ),
        )

    val toolsJson =
        root.optJSONArray("tools")
            ?: error("RUNTIME_BUNDLE_TOOLS_MISSING")
    val tools = mutableListOf<RuntimeBundleTool>()
    for (index in 0 until toolsJson.length()) {
        val item = toolsJson.getJSONObject(index)
        val id = item.optString("id", "")
        val version = item.optString("version", "")
        require(id in RUNTIME_BUNDLE_TOOL_IDS) {
            "RUNTIME_BUNDLE_TOOL_NOT_ALLOWED:$id"
        }
        require(tools.none { it.id == id }) {
            "RUNTIME_BUNDLE_TOOL_DUPLICATE:$id"
        }
        require(safeName.matches(version)) {
            "RUNTIME_BUNDLE_TOOL_VERSION_INVALID:$id"
        }
        tools +=
            RuntimeBundleTool(
                id = id,
                version = version,
                file = parseFile(item, MAX_ARCHIVE_BYTES, id),
            )
    }
    require(tools.map { it.id } == RUNTIME_BUNDLE_TOOL_IDS) {
        "RUNTIME_BUNDLE_TOOL_SET_INVALID"
    }
    return RuntimeBundleFeed(
        releaseTag = releaseTag,
        rootfs = rootfs,
        tools = tools,
    )
}

class PocketPcRuntimeBundleInstaller(
    context: Context,
    private val runtimes: RuntimePackageManager,
    private val runtimeInstaller: RuntimeInstallManager,
    private val links: RootfsLinkManager,
    private val toolPackages: GuestToolPackageManager,
    private val toolInstaller: GuestToolInstallManager,
) {
    private val appContext = context.applicationContext
    private val downloadRoot =
        File(appContext.noBackupFilesDir, "runtime-bundle-downloads")

    val progress: StateFlow<RuntimeBundleProgress> get() = sharedProgress.asStateFlow()

    /**
     * Starts the install in a process-wide scope, so leaving the Runtimes card
     * (scrolling, minimizing or closing the window) no longer cancels it.
     * Returns false when an install is already running.
     */
    fun start(): Boolean =
        synchronized(lock) {
            if (activeJob?.isActive == true) return false
            sharedProgress.value =
                RuntimeBundleProgress(running = true, message = "Começando a instalação do runtime…")
            activeJob =
                sharedScope.launch {
                    val result =
                        installAll { text ->
                            sharedProgress.value =
                                RuntimeBundleProgress(running = true, message = text)
                        }
                    val now = System.currentTimeMillis()
                    sharedProgress.value =
                        result.fold(
                            onSuccess = {
                                RuntimeBundleProgress(
                                    message =
                                        "Runtime instalado: Linux ${it.runtime.manifest.version}, " +
                                            it.tools.joinToString { tool ->
                                                tool.manifest.id + " " + tool.manifest.version
                                            } + ".",
                                    finishedAtMillis = now,
                                )
                            },
                            onFailure = {
                                RuntimeBundleProgress(
                                    message =
                                        "A instalação parou: " +
                                            (it.message ?: it.javaClass.simpleName),
                                    failed = true,
                                    finishedAtMillis = now,
                                )
                            },
                        )
                }
            true
        }

    /** True once per finished install, so the UI reloads and clears busy only once. */
    fun acknowledgeFinish(finishedAtMillis: Long): Boolean =
        synchronized(lock) {
            if (finishedAtMillis <= 0L || finishedAtMillis == acknowledgedFinish) return false
            acknowledgedFinish = finishedAtMillis
            true
        }

    companion object {
        private val lock = Any()
        private var acknowledgedFinish = 0L
        private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val sharedProgress = MutableStateFlow(RuntimeBundleProgress())
        private var activeJob: Job? = null
    }

    suspend fun fetchFeed(): Result<RuntimeBundleFeed?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = fetchText(RUNTIME_BUNDLE_FEED_URL)
                parseRuntimeBundleFeed(raw, BuildConfig.APPLICATION_ID)
            }
        }

    suspend fun installAll(
        progress: suspend (String) -> Unit,
    ): Result<RuntimeBundleOutcome> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(downloadRoot.mkdirs() || downloadRoot.isDirectory) {
                    "RUNTIME_BUNDLE_DOWNLOAD_ROOT_FAILED"
                }
                downloadRoot.listFiles().orEmpty().forEach { it.deleteRecursively() }

                progress("Lendo a lista de pacotes do runtime…")
                val feed =
                    requireNotNull(fetchFeed().getOrThrow()) {
                        "RUNTIME_BUNDLE_NOT_PUBLISHED"
                    }
                var downloaded = 0L

                val (runtime, linkError) =
                    installRootfs(feed.rootfs, progress) { downloaded += it }

                val tools = mutableListOf<InstalledGuestTool>()
                val installedTools = toolInstaller.discover()
                for (tool in feed.tools) {
                    val existing =
                        installedTools.firstOrNull {
                            it.manifest.id == tool.id &&
                                it.manifest.version == tool.version
                        }
                    if (existing != null) {
                        tools += existing
                        continue
                    }
                    val label = if (tool.id == "box64") "Box64" else "Wine"
                    val zip = File(downloadRoot, tool.id + ".zip")
                    try {
                        download(tool.file, zip, label, progress)
                        downloaded += tool.file.bytes
                        progress("Conferindo e instalando $label…")
                        val staged =
                            toolPackages
                                .stageZip(Uri.fromFile(zip).toString())
                                .getOrThrow()
                        try {
                            require(
                                staged.manifest.id == tool.id &&
                                    staged.manifest.version == tool.version
                            ) {
                                "RUNTIME_BUNDLE_TOOL_IDENTITY_MISMATCH:${tool.id}"
                            }
                            tools += toolInstaller.install(staged.directory).getOrThrow()
                        } finally {
                            toolPackages.remove(staged)
                        }
                    } finally {
                        zip.delete()
                    }
                }
                require(linkError == null) {
                    "Box64 e Wine instalados, mas o Linux não ficou pronto: $linkError"
                }
                progress("Runtime instalado. Conferindo o PRoot e o Linux…")
                RuntimeBundleOutcome(runtime, tools, downloaded)
            }.also {
                downloadRoot.listFiles().orEmpty().forEach { file -> file.deleteRecursively() }
            }
        }

    private suspend fun installRootfs(
        rootfs: RuntimeBundleRootfs,
        progress: suspend (String) -> Unit,
        onDownloaded: (Long) -> Unit,
    ): Pair<InstalledRuntime, String?> {
        val existing =
            runtimeInstaller.discover().firstOrNull {
                it.manifest.id == rootfs.id &&
                    it.manifest.version == rootfs.version
            }
        val installed =
            if (existing != null) {
                existing
            } else {
                val manifestFile = File(downloadRoot, "runtime-manifest.json")
                val archiveFile = File(downloadRoot, "rootfs.tar.gz")
                try {
                    download(rootfs.manifest, manifestFile, "manifesto do Linux", progress)
                    download(rootfs.archive, archiveFile, "Linux (Ubuntu)", progress)
                    onDownloaded(rootfs.manifest.bytes + rootfs.archive.bytes)
                    progress("Conferindo o Linux (SHA-256)…")
                    val staged =
                        runtimes
                            .stage(
                                Uri.fromFile(manifestFile).toString(),
                                Uri.fromFile(archiveFile).toString(),
                            ).getOrThrow()
                    try {
                        require(
                            staged.manifest.id == rootfs.id &&
                                staged.manifest.version == rootfs.version
                        ) {
                            "RUNTIME_BUNDLE_ROOTFS_IDENTITY_MISMATCH"
                        }
                        progress("Extraindo o Linux…")
                        runtimeInstaller.install(staged).getOrThrow()
                    } finally {
                        runtimes.remove(staged)
                    }
                } finally {
                    manifestFile.delete()
                    archiveFile.delete()
                }
            }

        progress("Preparando os links do Linux…")
        val verified = links.verify(installed)
        val prepared =
            if (verified.prepared) verified else links.prepare(installed)
        val refreshed =
            runtimeInstaller.discover().firstOrNull {
                it.manifest.id == installed.manifest.id &&
                    it.manifest.version == installed.manifest.version
            } ?: installed
        if (!prepared.prepared) {
            return refreshed to ("links: " + prepared.message)
        }
        val readiness = RootfsExecutionReadinessProbe.assess(refreshed)
        return refreshed to
            readiness.errors.takeIf { !readiness.ready }?.joinToString("; ")
    }

    private suspend fun download(
        file: RuntimeBundleFile,
        destination: File,
        label: String,
        progress: suspend (String) -> Unit,
    ) {
        require(file.url.startsWith(RUNTIME_BUNDLE_ASSET_PREFIX)) {
            "RUNTIME_BUNDLE_URL_NOT_TRUSTED"
        }
        val usable = downloadRoot.usableSpace
        require(usable > file.bytes + 64L * 1024L * 1024L) {
            "Espaço insuficiente para baixar $label."
        }
        val connection = URL(file.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "PocketPC/" + BuildConfig.VERSION_NAME)
        try {
            val status = connection.responseCode
            require(status in 200..299) { "RUNTIME_BUNDLE_HTTP_$status:$label" }
            require(connection.url.protocol.equals("https", ignoreCase = true)) {
                "RUNTIME_BUNDLE_REDIRECT_DOWNGRADE"
            }
            val declared = connection.contentLengthLong
            if (declared >= 0L) {
                require(declared == file.bytes) { "RUNTIME_BUNDLE_CONTENT_LENGTH_MISMATCH:$label" }
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastReported = -1L
            connection.inputStream.buffered().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        total += count
                        require(total <= file.bytes) { "RUNTIME_BUNDLE_DOWNLOAD_TOO_LARGE:$label" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        val percent = total * 100L / file.bytes
                        if (percent / 5L != lastReported / 5L) {
                            lastReported = percent
                            progress("Baixando $label… $percent%")
                        }
                    }
                    output.fd.sync()
                }
            }
            require(total == file.bytes) { "RUNTIME_BUNDLE_DOWNLOAD_SIZE_MISMATCH:$label" }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            require(actual == file.sha256) { "RUNTIME_BUNDLE_SHA256_MISMATCH:$label" }
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchText(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "PocketPC/" + BuildConfig.VERSION_NAME)
        try {
            val status = connection.responseCode
            if (status == 404) {
                return "{\"schemaVersion\":1,\"packageName\":\"" +
                    BuildConfig.APPLICATION_ID +
                    "\",\"published\":false}"
            }
            require(status in 200..299) { "RUNTIME_BUNDLE_FEED_HTTP_$status" }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(4 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_FEED_BYTES) { "RUNTIME_BUNDLE_FEED_TOO_LARGE" }
                    output.write(buffer, 0, count)
                }
            }
            return output.toString(Charsets.UTF_8.name())
        } finally {
            connection.disconnect()
        }
    }
}
