package dev.pocketpc.core.storage

import java.util.Locale

/**
 * PC-style file associations.
 *
 * Every file shown by PocketPC resolves to a [PocketFileKind] and an ordered
 * list of [PocketOpener]s. The first opener is the default program (what a
 * double-click does); the rest populate "Abrir com".
 *
 * This file is pure Kotlin so the association table is covered by JVM tests.
 */
enum class PocketFileKind(
    val label: String,
) {
    TEXT("Documento de texto"),
    CODE("Código-fonte"),
    IMAGE("Imagem"),
    VIDEO("Vídeo"),
    AUDIO("Áudio"),
    PDF("Documento PDF"),
    ZIP_ARCHIVE("Arquivo ZIP"),
    OTHER_ARCHIVE("Arquivo compactado"),
    WEB_PAGE("Página da web"),
    INTERNET_SHORTCUT("Atalho da Internet"),
    OFFICE_DOCUMENT("Documento do Office"),
    EBOOK("Livro digital"),
    FONT("Fonte"),
    ANDROID_PACKAGE("Pacote Android"),
    ANDROID_BUNDLE("Pacote Android em bundle"),
    PC_INSTALLER("Instalador de PC"),
    DISK_IMAGE("Imagem de disco"),
    UNKNOWN("Arquivo"),
}

enum class PocketOpener(
    val label: String,
    val description: String,
) {
    NOTEPAD(
        "Bloco de Notas",
        "Editor de texto do PocketPC",
    ),
    PHOTOS(
        "Fotos",
        "Visualizador de imagens do PocketPC",
    ),
    MEDIA_PLAYER(
        "Player de Mídia",
        "Reprodutor de vídeo e áudio do PocketPC",
    ),
    PDF_READER(
        "Leitor de PDF",
        "Leitor de documentos PDF do PocketPC",
    ),
    ARCHIVES(
        "Compactados",
        "Explorar e extrair arquivos ZIP",
    ),
    BROWSER(
        "Navegador",
        "Abrir no navegador do PocketPC",
    ),
    PC_RUNTIME(
        "Runtimes de PC",
        "Verificar compatibilidade do software de PC",
    ),
    ANDROID_INSTALLER(
        "Instalador do Android",
        "Instalar como aplicativo Android",
    ),
    ANDROID_APP(
        "Outro aplicativo…",
        "Escolher um aplicativo Android instalado",
    ),
}

private val TEXT_EXTENSIONS =
    setOf(
        "txt", "text", "md", "markdown", "rst", "log", "csv", "tsv",
        "ini", "cfg", "conf", "config", "properties", "env", "nfo",
        "srt", "vtt", "ass", "sub", "lrc", "diz", "readme", "me",
    )

private val CODE_EXTENSIONS =
    setOf(
        "json", "jsonc", "json5", "xml", "yaml", "yml", "toml", "gradle",
        "kt", "kts", "java", "c", "h", "cc", "cpp", "cxx", "hpp", "hh",
        "cs", "fs", "vb", "go", "rs", "swift", "m", "mm", "dart", "scala",
        "py", "pyw", "rb", "php", "pl", "pm", "lua", "r", "jl", "zig",
        "js", "mjs", "cjs", "ts", "tsx", "jsx", "vue", "svelte", "css",
        "scss", "sass", "less", "sh", "bash", "zsh", "fish", "bat", "cmd",
        "ps1", "psm1", "psd1", "sql", "cmake", "make", "mk", "dockerfile",
        "gitignore", "gitattributes", "editorconfig", "reg", "inf", "asm",
        "s", "tex", "bib", "csproj", "sln", "vcxproj", "plist", "lock",
        "patch", "diff", "proto", "graphql", "gql", "hcl", "tf",
    )

private val IMAGE_EXTENSIONS =
    setOf(
        "png", "jpg", "jpeg", "jpe", "jfif", "webp", "gif", "bmp", "dib",
        "heic", "heif", "avif", "ico", "wbmp",
    )

private val VIDEO_EXTENSIONS =
    setOf(
        "mp4", "m4v", "mkv", "webm", "3gp", "3g2", "mov", "m2ts",
        "mts", "avi", "flv", "wmv", "mpg", "mpeg",
    )

private val AUDIO_EXTENSIONS =
    setOf(
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "wave",
        "amr", "mid", "midi", "wma", "weba", "xmf", "mka",
    )

private val WEB_EXTENSIONS =
    setOf("html", "htm", "xhtml", "mht", "mhtml", "svg")

private val SHORTCUT_EXTENSIONS =
    setOf("url", "webloc", "website")

private val OFFICE_EXTENSIONS =
    setOf(
        "doc", "docx", "docm", "dot", "dotx", "odt", "rtf",
        "xls", "xlsx", "xlsm", "ods",
        "ppt", "pptx", "pps", "ppsx", "odp",
        "pages", "numbers", "key",
    )

private val EBOOK_EXTENSIONS =
    setOf("epub", "mobi", "azw", "azw3", "fb2", "djvu", "cbz", "cbr")

private val FONT_EXTENSIONS =
    setOf("ttf", "otf", "woff", "woff2")

private val ZIP_EXTENSIONS =
    setOf("zip", "jar")

private val OTHER_ARCHIVE_EXTENSIONS =
    setOf("7z", "rar", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "zst", "lz", "lzma", "cab")

/**
 * Files named like `README`, `LICENSE` or `Makefile` have no extension but
 * are plain text on every desktop OS.
 */
private val WELL_KNOWN_TEXT_NAMES =
    setOf(
        "readme", "license", "licence", "copying", "authors", "changelog",
        "changes", "news", "todo", "makefile", "dockerfile", "procfile",
        "gemfile", "rakefile", "vagrantfile", "cmakelists.txt", ".gitignore",
        ".gitattributes", ".editorconfig", ".env", ".bashrc", ".profile",
        ".zshrc", ".npmrc",
    )

fun pocketFileExtension(name: String): String {
    val trimmed = name.trim()
    val dot = trimmed.lastIndexOf('.')
    if (dot <= 0 || dot == trimmed.lastIndex) {
        // ".gitignore" style names are treated as their own extension.
        return if (dot == 0 && trimmed.length > 1) {
            trimmed.substring(1).lowercase(Locale.ROOT)
        } else {
            ""
        }
    }
    return trimmed.substring(dot + 1).lowercase(Locale.ROOT)
}

fun pocketFileKind(
    name: String,
    mimeType: String? = null,
): PocketFileKind {
    val extension = pocketFileExtension(name)
    val lowerName = name.trim().lowercase(Locale.ROOT)

    // Packages keep their dedicated classification from PocketDrive.
    when (classifyPocketFile(name)) {
        PocketFileClass.PC_INSTALLER -> return PocketFileKind.PC_INSTALLER
        PocketFileClass.DISK_IMAGE -> return PocketFileKind.DISK_IMAGE
        PocketFileClass.ANDROID_PACKAGE ->
            return if (extension == "apk") {
                PocketFileKind.ANDROID_PACKAGE
            } else {
                PocketFileKind.ANDROID_BUNDLE
            }
        else -> Unit
    }

    when (extension) {
        "pdf" -> return PocketFileKind.PDF
        in ZIP_EXTENSIONS -> return PocketFileKind.ZIP_ARCHIVE
        in OTHER_ARCHIVE_EXTENSIONS -> return PocketFileKind.OTHER_ARCHIVE
        in IMAGE_EXTENSIONS -> return PocketFileKind.IMAGE
        in VIDEO_EXTENSIONS -> return PocketFileKind.VIDEO
        in AUDIO_EXTENSIONS -> return PocketFileKind.AUDIO
        in WEB_EXTENSIONS -> return PocketFileKind.WEB_PAGE
        in SHORTCUT_EXTENSIONS -> return PocketFileKind.INTERNET_SHORTCUT
        in OFFICE_EXTENSIONS -> return PocketFileKind.OFFICE_DOCUMENT
        in EBOOK_EXTENSIONS -> return PocketFileKind.EBOOK
        in FONT_EXTENSIONS -> return PocketFileKind.FONT
        in TEXT_EXTENSIONS -> return PocketFileKind.TEXT
        in CODE_EXTENSIONS -> return PocketFileKind.CODE
    }

    if (lowerName in WELL_KNOWN_TEXT_NAMES) {
        return PocketFileKind.TEXT
    }

    // Fall back to the provider's MIME type when the name is not conclusive.
    val mime = mimeType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
    return when {
        mime == null || mime.isEmpty() -> PocketFileKind.UNKNOWN
        mime == "application/pdf" -> PocketFileKind.PDF
        mime == "application/zip" -> PocketFileKind.ZIP_ARCHIVE
        mime.startsWith("image/") -> PocketFileKind.IMAGE
        mime.startsWith("video/") -> PocketFileKind.VIDEO
        mime.startsWith("audio/") -> PocketFileKind.AUDIO
        mime == "text/html" -> PocketFileKind.WEB_PAGE
        mime.startsWith("text/") -> PocketFileKind.TEXT
        mime == "application/json" ||
            mime == "application/xml" ||
            mime == "application/javascript" ||
            mime == "application/x-sh" -> PocketFileKind.CODE
        mime == "application/vnd.android.package-archive" ->
            PocketFileKind.ANDROID_PACKAGE
        else -> PocketFileKind.UNKNOWN
    }
}

/**
 * Ordered programs able to open [kind]. The first item is the default.
 *
 * Like on a desktop OS, any file can still be opened as text in the
 * Notepad or handed to another (Android) application.
 */
fun pocketOpenersFor(kind: PocketFileKind): List<PocketOpener> {
    val primary =
        when (kind) {
            PocketFileKind.TEXT,
            PocketFileKind.CODE,
            -> listOf(PocketOpener.NOTEPAD)

            PocketFileKind.IMAGE -> listOf(PocketOpener.PHOTOS, PocketOpener.BROWSER)
            PocketFileKind.VIDEO,
            PocketFileKind.AUDIO,
            -> listOf(PocketOpener.MEDIA_PLAYER)

            PocketFileKind.PDF -> listOf(PocketOpener.PDF_READER)
            PocketFileKind.ZIP_ARCHIVE -> listOf(PocketOpener.ARCHIVES)
            PocketFileKind.WEB_PAGE -> listOf(PocketOpener.BROWSER, PocketOpener.NOTEPAD)
            PocketFileKind.INTERNET_SHORTCUT -> listOf(PocketOpener.BROWSER, PocketOpener.NOTEPAD)
            PocketFileKind.ANDROID_PACKAGE -> listOf(PocketOpener.ANDROID_INSTALLER)
            PocketFileKind.PC_INSTALLER -> listOf(PocketOpener.PC_RUNTIME)
            PocketFileKind.OFFICE_DOCUMENT,
            PocketFileKind.EBOOK,
            PocketFileKind.FONT,
            PocketFileKind.OTHER_ARCHIVE,
            PocketFileKind.ANDROID_BUNDLE,
            PocketFileKind.DISK_IMAGE,
            PocketFileKind.UNKNOWN,
            -> listOf(PocketOpener.ANDROID_APP)
        }

    val fallbacks =
        listOf(
            PocketOpener.ANDROID_APP,
            PocketOpener.NOTEPAD,
        )

    return (primary + fallbacks).distinct()
}

fun pocketDefaultOpener(
    name: String,
    mimeType: String? = null,
): PocketOpener =
    pocketOpenersFor(pocketFileKind(name, mimeType)).first()

/**
 * Best-effort MIME type for handing a file to Android when the document
 * provider did not report one.
 */
fun pocketGuessMimeType(
    name: String,
    providerMime: String? = null,
): String {
    if (!providerMime.isNullOrBlank() && providerMime != "application/octet-stream") {
        return providerMime
    }
    return when (val extension = pocketFileExtension(name)) {
        "txt", "log", "ini", "cfg", "conf", "nfo" -> "text/plain"
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml" -> "text/xml"
        "html", "htm", "xhtml" -> "text/html"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg", "jpe", "jfif" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp", "dib" -> "image/bmp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "avif" -> "image/avif"
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        "wav", "wave" -> "audio/wav"
        "mid", "midi" -> "audio/midi"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "7z" -> "application/x-7z-compressed"
        "rar" -> "application/vnd.rar"
        "tar" -> "application/x-tar"
        "gz", "tgz" -> "application/gzip"
        "epub" -> "application/epub+zip"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "odt" -> "application/vnd.oasis.opendocument.text"
        "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
        "odp" -> "application/vnd.oasis.opendocument.presentation"
        "rtf" -> "application/rtf"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "apk" -> "application/vnd.android.package-archive"
        else ->
            if (extension in CODE_EXTENSIONS || extension in TEXT_EXTENSIONS) {
                "text/plain"
            } else {
                providerMime?.takeIf { it.isNotBlank() } ?: "*/*"
            }
    }
}

/**
 * Extracts the target of a Windows `.url`/`.website` (INI) or macOS
 * `.webloc` (plist) Internet shortcut. Only http(s) targets are accepted.
 */
fun parseInternetShortcut(content: String): String? {
    val candidates = mutableListOf<String>()

    content.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.startsWith("URL=", ignoreCase = true)) {
            candidates += line.substring(4).trim()
        }
    }

    Regex("""<string>\s*([^<]+?)\s*</string>""", RegexOption.IGNORE_CASE)
        .findAll(content)
        .forEach { match -> candidates += match.groupValues[1] }

    return candidates
        .map { it.replace("&amp;", "&") }
        .firstOrNull {
            it.startsWith("https://", ignoreCase = true) ||
                it.startsWith("http://", ignoreCase = true)
        }
}

/**
 * Heuristic used by the Notepad to warn before showing binary data.
 * A file is binary if it contains NUL bytes or too many control bytes.
 */
fun looksLikeBinary(sample: ByteArray, length: Int = sample.size): Boolean {
    val size = length.coerceIn(0, sample.size)
    if (size == 0) return false
    var control = 0
    for (index in 0 until size) {
        val value = sample[index].toInt() and 0xFF
        if (value == 0) return true
        if (value < 0x09 || (value in 0x0E..0x1F)) control++
    }
    return control * 100 / size > 10
}

/**
 * Normalizes a ZIP entry path and rejects entries that would escape the
 * extraction folder ("zip slip"). Returns the safe path segments or null.
 */
fun safeArchiveEntrySegments(entryName: String): List<String>? {
    val normalized = entryName.replace('\\', '/')
    if (normalized.startsWith("/")) return null
    if (Regex("^[A-Za-z]:").containsMatchIn(normalized)) return null

    val segments =
        normalized
            .split('/')
            .filter { it.isNotEmpty() && it != "." }

    if (segments.isEmpty()) return null
    if (segments.any { it == ".." }) return null
    if (segments.any { segment -> segment.any { it.code < 0x20 } }) return null
    return segments
}
