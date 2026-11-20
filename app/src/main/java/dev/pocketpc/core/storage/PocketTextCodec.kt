package dev.pocketpc.core.storage

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

enum class PocketLineEnding(val label: String, val sequence: String) {
    LF("LF", "\n"),
    CRLF("CRLF", "\r\n"),
    CR("CR", "\r"),
}

/**
 * Text decoded by the Notepad together with the information needed to save
 * it back exactly like a desktop editor would (same encoding, BOM and line
 * endings).
 */
data class PocketDecodedText(
    val text: String,
    val charsetName: String,
    val bom: Boolean,
    val lineEnding: PocketLineEnding,
) {
    val encodingLabel: String
        get() =
            when {
                charsetName == "UTF-8" && bom -> "UTF-8 com BOM"
                charsetName == "UTF-16LE" -> "UTF-16 LE"
                charsetName == "UTF-16BE" -> "UTF-16 BE"
                charsetName == "windows-1252" -> "ANSI (Windows-1252)"
                else -> charsetName
            }
}

private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

/**
 * Decodes bytes using the BOM when present, strict UTF-8 otherwise and
 * Windows-1252 ("ANSI") as the final fallback. Line endings are normalized to
 * `\n` for editing; the original style is reported in [PocketDecodedText].
 */
fun decodePocketText(bytes: ByteArray): PocketDecodedText {
    val (charsetName, bom, offset) =
        when {
            bytes.size >= 3 &&
                bytes[0] == UTF8_BOM[0] &&
                bytes[1] == UTF8_BOM[1] &&
                bytes[2] == UTF8_BOM[2] -> Triple("UTF-8", true, 3)

            bytes.size >= 2 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xFE.toByte() -> Triple("UTF-16LE", true, 2)

            bytes.size >= 2 &&
                bytes[0] == 0xFE.toByte() &&
                bytes[1] == 0xFF.toByte() -> Triple("UTF-16BE", true, 2)

            isStrictUtf8(bytes) -> Triple("UTF-8", false, 0)
            else -> Triple("windows-1252", false, 0)
        }

    val raw =
        String(
            bytes,
            offset,
            bytes.size - offset,
            Charset.forName(charsetName),
        )

    val lineEnding =
        when {
            raw.contains("\r\n") -> PocketLineEnding.CRLF
            raw.contains('\n') -> PocketLineEnding.LF
            raw.contains('\r') -> PocketLineEnding.CR
            else -> PocketLineEnding.LF
        }

    return PocketDecodedText(
        text = raw.replace("\r\n", "\n").replace('\r', '\n'),
        charsetName = charsetName,
        bom = bom,
        lineEnding = lineEnding,
    )
}

fun encodePocketText(
    text: String,
    charsetName: String = "UTF-8",
    bom: Boolean = false,
    lineEnding: PocketLineEnding = PocketLineEnding.LF,
): ByteArray {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    val withEndings =
        if (lineEnding == PocketLineEnding.LF) {
            normalized
        } else {
            normalized.replace("\n", lineEnding.sequence)
        }
    val body = withEndings.toByteArray(Charset.forName(charsetName))
    if (!bom) return body
    val prefix =
        when (charsetName) {
            "UTF-8" -> UTF8_BOM
            "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
    return prefix + body
}

private fun isStrictUtf8(bytes: ByteArray): Boolean =
    try {
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        true
    } catch (_: CharacterCodingException) {
        // A file read only partially may end in the middle of a multi-byte
        // sequence; accept it when everything except the last 3 bytes is valid.
        bytes.size > 4 &&
            runCatching {
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, bytes.size - 3))
            }.isSuccess &&
            trailingUtf8SequenceIsIncomplete(bytes)
    }

private fun trailingUtf8SequenceIsIncomplete(bytes: ByteArray): Boolean {
    // Walk back to the last lead byte and check it announces more bytes
    // than are present.
    var index = bytes.lastIndex
    var continuation = 0
    while (index >= 0 && continuation < 3 && (bytes[index].toInt() and 0xC0) == 0x80) {
        continuation++
        index--
    }
    if (index < 0) return false
    val lead = bytes[index].toInt() and 0xFF
    val expected =
        when {
            lead and 0xE0 == 0xC0 -> 1
            lead and 0xF0 == 0xE0 -> 2
            lead and 0xF8 == 0xF0 -> 3
            else -> return false
        }
    return continuation < expected
}

/** 1-based line and column of [offset] inside [text]. */
fun pocketLineColumn(text: CharSequence, offset: Int): Pair<Int, Int> {
    val safe = offset.coerceIn(0, text.length)
    var line = 1
    var lineStart = 0
    for (index in 0 until safe) {
        if (text[index] == '\n') {
            line++
            lineStart = index + 1
        }
    }
    return line to (safe - lineStart + 1)
}
