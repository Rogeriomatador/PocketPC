package dev.pocketpc.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest

class PcStarterContentTest {
    private val payload = "MZ pocket mines test payload".toByteArray()
    private val digest =
        MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun parsesSha256sumLineForTheBundledGame() {
        assertEquals(
            digest,
            BundledPcGames.parseSha256Line("$digest  pocket-mines-win64.exe\n"),
        )
        assertEquals(
            digest,
            BundledPcGames.parseSha256Line(digest.uppercase() + " *pocket-mines-win64.exe"),
        )
        assertEquals(digest, BundledPcGames.parseSha256Line(digest))
    }

    @Test
    fun rejectsMalformedOrForeignDigestLines() {
        assertNull(BundledPcGames.parseSha256Line(""))
        assertNull(BundledPcGames.parseSha256Line("abc  pocket-mines-win64.exe"))
        assertNull(BundledPcGames.parseSha256Line("$digest  other.exe"))
    }

    @Test
    fun verifiesOnlyMatchingPayload() {
        assertTrue(
            BundledPcGames.verify(
                ByteArrayInputStream(payload),
                "$digest  pocket-mines-win64.exe",
            ),
        )
        assertFalse(
            BundledPcGames.verify(
                ByteArrayInputStream(payload + 1),
                "$digest  pocket-mines-win64.exe",
            ),
        )
        assertFalse(
            BundledPcGames.verify(
                ByteArrayInputStream(ByteArray(0)),
                "$digest  pocket-mines-win64.exe",
            ),
        )
    }

    @Test
    fun refusesPayloadLargerThanLimit() {
        assertNull(
            BundledPcGames.sha256Of(
                ByteArrayInputStream(ByteArray(32)),
                maxBytes = 16,
            ),
        )
    }

    @Test
    fun robloxRouteNeverPointsAtTheWindowsPlayer() {
        assertEquals(
            RobloxRoute.OPEN_ANDROID_APP,
            RobloxPlatformPolicy.route(androidAppInstalled = true),
        )
        assertEquals(
            RobloxRoute.INSTALL_FROM_PLAY_STORE,
            RobloxPlatformPolicy.route(androidAppInstalled = false),
        )
        assertEquals("com.roblox.client", RobloxPlatformPolicy.ANDROID_PACKAGE)
        assertTrue(RobloxPlatformPolicy.sources.all { it.startsWith("https://devforum.roblox.com/") })
    }

    @Test
    fun readinessCarriesPublisherBlockSeparatelyFromRuntimeGates() {
        val readiness =
            RobloxLaunchReadiness(
                state = RobloxLaunchReadinessState.NOT_INSTALLED,
                controlledAttemptReady = false,
                integrationSmokePassed = false,
                gameplayValidated = false,
                selectedInstallation = null,
                blockers = emptyList(),
                detail = "",
            )
        assertEquals(
            RobloxPlatformPolicy.BLOCKER_PUBLISHER_ANTI_CHEAT,
            readiness.publisherBlocker,
        )
        assertFalse(readiness.blockers.contains(RobloxPlatformPolicy.BLOCKER_PUBLISHER_ANTI_CHEAT))
    }
}
