package dev.pocketpc.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketFileAssociationsTest {

    @Test
    fun commonDesktopFilesOpenInBuiltInPrograms() {
        assertEquals(PocketOpener.NOTEPAD, pocketDefaultOpener("notas.txt"))
        assertEquals(PocketOpener.NOTEPAD, pocketDefaultOpener("config.JSON"))
        assertEquals(PocketOpener.NOTEPAD, pocketDefaultOpener("script.ps1"))
        assertEquals(PocketOpener.NOTEPAD, pocketDefaultOpener("app.ts"))
        assertEquals(PocketOpener.NOTEPAD, pocketDefaultOpener("README"))
        assertEquals(PocketOpener.NOTEPAD, pocketDefaultOpener(".gitignore"))
        assertEquals(PocketOpener.PHOTOS, pocketDefaultOpener("Foto.JPG"))
        assertEquals(PocketOpener.PHOTOS, pocketDefaultOpener("tela.webp"))
        assertEquals(PocketOpener.MEDIA_PLAYER, pocketDefaultOpener("filme.mkv"))
        assertEquals(PocketOpener.MEDIA_PLAYER, pocketDefaultOpener("musica.mp3"))
        assertEquals(PocketOpener.PDF_READER, pocketDefaultOpener("manual.pdf"))
        assertEquals(PocketOpener.ARCHIVES, pocketDefaultOpener("pacote.zip"))
        assertEquals(PocketOpener.BROWSER, pocketDefaultOpener("index.html"))
        assertEquals(PocketOpener.BROWSER, pocketDefaultOpener("site.url"))
    }

    @Test
    fun packagesKeepTheirDedicatedHandlers() {
        assertEquals(PocketOpener.PC_RUNTIME, pocketDefaultOpener("setup.exe"))
        assertEquals(PocketOpener.PC_RUNTIME, pocketDefaultOpener("app.msi"))
        assertEquals(PocketOpener.ANDROID_INSTALLER, pocketDefaultOpener("app.apk"))
        assertEquals(PocketFileKind.ANDROID_BUNDLE, pocketFileKind("app.xapk"))
        assertEquals(PocketOpener.ANDROID_APP, pocketDefaultOpener("app.xapk"))
    }

    @Test
    fun unknownFilesFallBackToAndroidAppsAndNotepad() {
        val openers = pocketOpenersFor(pocketFileKind("dados.xyz123"))
        assertEquals(PocketOpener.ANDROID_APP, openers.first())
        assertTrue(PocketOpener.NOTEPAD in openers)
        assertEquals(PocketOpener.ANDROID_APP, pocketDefaultOpener("planilha.xlsx"))
    }

    @Test
    fun everyKindCanBeOpenedAsTextOrWithAnotherApp() {
        PocketFileKind.entries.forEach { kind ->
            val openers = pocketOpenersFor(kind)
            assertTrue(kind.name, PocketOpener.NOTEPAD in openers)
            assertTrue(kind.name, PocketOpener.ANDROID_APP in openers)
            assertEquals(kind.name, openers.distinct(), openers)
        }
    }

    @Test
    fun mimeTypeIsUsedWhenTheNameIsNotConclusive() {
        assertEquals(PocketFileKind.IMAGE, pocketFileKind("captura", "image/png"))
        assertEquals(PocketFileKind.VIDEO, pocketFileKind("gravacao", "video/mp4"))
        assertEquals(PocketFileKind.TEXT, pocketFileKind("saida", "text/plain; charset=utf-8"))
        assertEquals(PocketFileKind.UNKNOWN, pocketFileKind("blob", null))
    }

    @Test
    fun extensionParsingHandlesEdgeCases() {
        assertEquals("gz", pocketFileExtension("backup.tar.gz"))
        assertEquals("", pocketFileExtension("arquivo."))
        assertEquals("", pocketFileExtension("semextensao"))
        assertEquals("gitignore", pocketFileExtension(".gitignore"))
    }

    @Test
    fun guessesMimeTypesForAndroidHandoff() {
        assertEquals("application/pdf", pocketGuessMimeType("a.pdf"))
        assertEquals("text/plain", pocketGuessMimeType("main.kt"))
        assertEquals("image/png", pocketGuessMimeType("x.bin", "image/png"))
        assertEquals("video/mp4", pocketGuessMimeType("x.mp4", "application/octet-stream"))
        assertEquals("*/*", pocketGuessMimeType("x.unknownext"))
    }

    @Test
    fun parsesWindowsAndMacInternetShortcuts() {
        val windows =
            "[InternetShortcut]\r\nURL=https://example.com/a?b=1\r\nIconIndex=0\r\n"
        assertEquals("https://example.com/a?b=1", parseInternetShortcut(windows))

        val mac =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <plist version="1.0"><dict><key>URL</key>
            <string>https://example.org/x?a=1&amp;b=2</string></dict></plist>
            """.trimIndent()
        assertEquals("https://example.org/x?a=1&b=2", parseInternetShortcut(mac))
    }

    @Test
    fun internetShortcutsRejectNonWebTargets() {
        assertNull(parseInternetShortcut("[InternetShortcut]\nURL=file:///etc/passwd\n"))
        assertNull(parseInternetShortcut("[InternetShortcut]\nURL=javascript:alert(1)\n"))
        assertNull(parseInternetShortcut("nada aqui"))
    }

    @Test
    fun detectsBinaryContent() {
        assertFalse(looksLikeBinary("olá mundo\nlinha 2\t ok".toByteArray()))
        assertTrue(looksLikeBinary(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x14)))
        assertFalse(looksLikeBinary(ByteArray(0)))
    }

    @Test
    fun archiveEntriesCannotEscapeTheExtractionFolder() {
        assertEquals(listOf("docs", "a.txt"), safeArchiveEntrySegments("docs/a.txt"))
        assertEquals(listOf("docs", "a.txt"), safeArchiveEntrySegments("./docs//a.txt"))
        assertEquals(listOf("win", "b.txt"), safeArchiveEntrySegments("win\\b.txt"))
        assertNull(safeArchiveEntrySegments("../evil.txt"))
        assertNull(safeArchiveEntrySegments("docs/../../evil.txt"))
        assertNull(safeArchiveEntrySegments("/etc/passwd"))
        assertNull(safeArchiveEntrySegments("C:/Windows/evil.dll"))
        assertNull(safeArchiveEntrySegments(""))
    }
}
