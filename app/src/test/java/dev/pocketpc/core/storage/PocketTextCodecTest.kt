package dev.pocketpc.core.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketTextCodecTest {

    @Test
    fun utf8WithoutBomRoundTripsAndKeepsCrlf() {
        val original = "linha 1 ção\r\nlinha 2\r\n".toByteArray(Charsets.UTF_8)
        val decoded = decodePocketText(original)

        assertEquals("UTF-8", decoded.charsetName)
        assertFalse(decoded.bom)
        assertEquals(PocketLineEnding.CRLF, decoded.lineEnding)
        assertEquals("linha 1 ção\nlinha 2\n", decoded.text)

        val saved =
            encodePocketText(
                decoded.text,
                decoded.charsetName,
                decoded.bom,
                decoded.lineEnding,
            )
        assertArrayEquals(original, saved)
    }

    @Test
    fun bomsAreDetectedAndPreserved() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "oi".toByteArray()
        val decoded = decodePocketText(utf8Bom)
        assertTrue(decoded.bom)
        assertEquals("oi", decoded.text)
        assertEquals("UTF-8 com BOM", decoded.encodingLabel)
        assertArrayEquals(utf8Bom, encodePocketText(decoded.text, "UTF-8", true))

        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "ab".toByteArray(Charsets.UTF_16LE)
        val decoded16 = decodePocketText(utf16)
        assertEquals("UTF-16LE", decoded16.charsetName)
        assertEquals("ab", decoded16.text)
    }

    @Test
    fun legacyWindowsTextFallsBackToAnsi() {
        val ansi = "maçã".toByteArray(charset("windows-1252"))
        val decoded = decodePocketText(ansi)
        assertEquals("windows-1252", decoded.charsetName)
        assertEquals("maçã", decoded.text)
    }

    @Test
    fun truncatedUtf8IsStillRecognized() {
        val full = "abcdeç".toByteArray(Charsets.UTF_8)
        val cut = full.copyOf(full.size - 1)
        assertEquals("UTF-8", decodePocketText(cut).charsetName)
    }

    @Test
    fun reportsLineAndColumn() {
        val text = "ab\ncde\n"
        assertEquals(1 to 1, pocketLineColumn(text, 0))
        assertEquals(1 to 3, pocketLineColumn(text, 2))
        assertEquals(2 to 2, pocketLineColumn(text, 4))
        assertEquals(3 to 1, pocketLineColumn(text, 99))
    }
}
