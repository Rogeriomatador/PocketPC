package dev.pocketpc.core.desktop

/**
 * A file or address handed to PocketPC by another Android app
 * ("Abrir com PocketPC" / "Compartilhar").
 */
sealed interface DesktopOpenRequest {
    data class Document(
        val uri: String,
        val mimeType: String?,
    ) : DesktopOpenRequest

    data class WebAddress(
        val url: String,
    ) : DesktopOpenRequest
}

/** First http(s) address found in shared text, if any. */
fun firstWebAddress(text: String?): String? {
    if (text.isNullOrBlank()) return null
    return Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
        .find(text)
        ?.value
        ?.trimEnd('.', ',', ')', ';')
}
