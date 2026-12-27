package dev.pocketpc.core.runtime

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Starter content that PocketPC can offer without the user hunting for files:
 * a Windows game bundled by the release build, and an honest route for Roblox.
 *
 * Nothing here claims that a Windows program runs on the device. It only
 * decides what can be installed into PocketDrive and what to tell the user.
 */
object BundledPcGames {
    const val ASSET_DIRECTORY = "pc-games"
    const val POCKET_MINES_FILE_NAME = "pocket-mines-win64.exe"
    const val POCKET_MINES_ASSET =
        "$ASSET_DIRECTORY/$POCKET_MINES_FILE_NAME"
    const val POCKET_MINES_SHA256_ASSET =
        "$POCKET_MINES_ASSET.sha256"

    /** Upper bound for the bundled EXE; Pocket Mines is far smaller. */
    const val MAX_BUNDLED_GAME_BYTES = 16L * 1024L * 1024L

    private val sha256Line =
        Regex("^([0-9a-fA-F]{64})(?:[ \\t]+\\*?([^\\r\\n]+))?\\s*$")

    /**
     * Parses one `sha256sum` line ("<hex>  <name>") and returns the digest in
     * lower case, or null when the line is malformed or names another file.
     */
    fun parseSha256Line(
        content: String,
        expectedFileName: String = POCKET_MINES_FILE_NAME,
    ): String? {
        val line =
            content
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: return null
        val match = sha256Line.matchEntire(line) ?: return null
        val named = match.groupValues[2].trim()
        if (named.isNotEmpty() && named.substringAfterLast('/') != expectedFileName) {
            return null
        }
        return match.groupValues[1].lowercase(Locale.ROOT)
    }

    /** Reads at most [maxBytes] and returns the SHA-256, or null when larger. */
    fun sha256Of(
        input: InputStream,
        maxBytes: Long = MAX_BUNDLED_GAME_BYTES,
    ): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            digest.update(buffer, 0, read)
        }
        if (total == 0L) return null
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** True only when the bytes match the digest that shipped next to them. */
    fun verify(
        payload: InputStream,
        sha256File: String,
    ): Boolean {
        val expected = parseSha256Line(sha256File) ?: return false
        val actual = sha256Of(payload) ?: return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.US_ASCII),
            actual.toByteArray(Charsets.US_ASCII),
        )
    }
}

enum class RobloxRoute {
    /** The official Android app is installed; PocketPC opens it. */
    OPEN_ANDROID_APP,

    /** Not installed; PocketPC sends the user to the official store listing. */
    INSTALL_FROM_PLAY_STORE,
}

/**
 * Facts published by Roblox itself that no PocketPC change can work around.
 * Sources are kept so the UI and docs can name them.
 */
object RobloxPlatformPolicy {
    const val ANDROID_PACKAGE = "com.roblox.client"
    const val PLAY_STORE_MARKET_URI =
        "market://details?id=$ANDROID_PACKAGE"
    const val PLAY_STORE_WEB_URL =
        "https://play.google.com/store/apps/details?id=$ANDROID_PACKAGE"

    /**
     * Roblox's Windows Player ships the Hyperion anti-cheat, which refuses to
     * run under Wine (Roblox staff, Developer Forum, 2023). PocketPC runs
     * Windows programs through Box64 + Wine, so the Windows Player is
     * blocked by Roblox, not by a missing PocketPC feature.
     */
    const val WINDOWS_PLAYER_BLOCKED_UNDER_WINE = true

    /**
     * Since 7 August 2025 Roblox disconnects players it detects on third-party
     * emulators unless they have edit/test permission on the experience.
     */
    const val EMULATED_PLAYERS_DISCONNECTED = true

    const val BLOCKER_PUBLISHER_ANTI_CHEAT =
        "ROBLOX_WINDOWS_PLAYER_BLOCKED_BY_PUBLISHER_ANTI_CHEAT"

    val sources: List<String> =
        listOf(
            "https://devforum.roblox.com/t/the-new-roblox-64-bit-byfron-client-forbids-wine-users-from-using-it-most-likely-unintentional/2305528",
            "https://devforum.roblox.com/t/an-update-on-using-third-party-emulators/3867040",
        )

    const val USER_SUMMARY =
        "A versão de PC do Roblox usa um anti-cheat (Hyperion) que a própria " +
            "Roblox não deixa rodar no Wine, e a Roblox desconecta jogadores " +
            "em emuladores. Por isso o PocketPC não consegue rodar o Roblox de PC. " +
            "O caminho que funciona é o app oficial do Roblox para Android, " +
            "que o PocketPC abre daqui."

    fun route(androidAppInstalled: Boolean): RobloxRoute =
        if (androidAppInstalled) {
            RobloxRoute.OPEN_ANDROID_APP
        } else {
            RobloxRoute.INSTALL_FROM_PLAY_STORE
        }
}
