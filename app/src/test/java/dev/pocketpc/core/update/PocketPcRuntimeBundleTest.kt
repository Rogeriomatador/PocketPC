package dev.pocketpc.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PocketPcRuntimeBundleTest {
    private val base = RUNTIME_BUNDLE_ASSET_PREFIX + "runtime-2026-12-16/"

    private fun file(name: String, bytes: Long = 10) =
        """{"url":"$base$name","sha256":"${"a".repeat(64)}","bytes":$bytes}"""

    private fun tool(id: String, url: String = "$base$id.zip") =
        """{"id":"$id","version":"1.0","url":"$url","sha256":"${"b".repeat(64)}","bytes":20}"""

    private fun feed(
        published: Boolean = true,
        tools: String = "[${tool("box64")},${tool("wine")}]",
        packageName: String = "dev.pocketpc.core",
    ) =
        """
        {"schemaVersion":1,"packageName":"$packageName","published":$published,
         "releaseTag":"runtime-2026-12-16",
         "rootfs":{"id":"ubuntu-base","version":"24.04","manifest":${file("runtime-manifest.json")},
                   "archive":${file("rootfs.tar.gz", 1000)}},
         "tools":$tools}
        """.trimIndent()

    @Test
    fun acceptsPinnedReleaseFeed() {
        val parsed = requireNotNull(parseRuntimeBundleFeed(feed(), "dev.pocketpc.core"))
        assertEquals("runtime-2026-12-16", parsed.releaseTag)
        assertEquals(listOf("box64", "wine"), parsed.tools.map { it.id })
        assertEquals(10L + 1000L + 20L + 20L, parsed.totalBytes)
    }

    @Test
    fun remainingBytesCountsOnlyWhatIsMissing() {
        val parsed = requireNotNull(parseRuntimeBundleFeed(feed(), "dev.pocketpc.core"))
        assertEquals(1050L, parsed.remainingBytes(rootfsInstalled = false, installedToolIds = emptySet()))
        assertEquals(40L, parsed.remainingBytes(rootfsInstalled = true, installedToolIds = emptySet()))
        assertEquals(20L, parsed.remainingBytes(rootfsInstalled = true, installedToolIds = setOf("box64")))
        assertEquals(0L, parsed.remainingBytes(rootfsInstalled = true, installedToolIds = setOf("box64", "wine")))
    }

    @Test
    fun unpublishedFeedOffersNothing() {
        assertNull(parseRuntimeBundleFeed(feed(published = false), "dev.pocketpc.core"))
    }

    @Test
    fun rejectsForeignHostsAndQueryTricks() {
        for (url in listOf(
            "https://example.com/box64.zip",
            "http://github.com/Rogeriomatador/PocketPC-Updates/releases/download/x/box64.zip",
            base + "box64.zip?x=1",
            base + "../box64.zip",
        )) {
            expectFailure("URL_NOT_TRUSTED") {
                parseRuntimeBundleFeed(feed(tools = "[${tool("box64", url)},${tool("wine")}]"), "dev.pocketpc.core")
            }
        }
    }

    @Test
    fun requiresExactlyBox64ThenWine() {
        expectFailure("TOOL_SET_INVALID") {
            parseRuntimeBundleFeed(feed(tools = "[${tool("box64")}]"), "dev.pocketpc.core")
        }
        expectFailure("TOOL_NOT_ALLOWED") {
            parseRuntimeBundleFeed(feed(tools = "[${tool("box64")},${tool("roblox")}]"), "dev.pocketpc.core")
        }
    }

    @Test
    fun rejectsOtherPackage() {
        expectFailure("PACKAGE_MISMATCH") {
            parseRuntimeBundleFeed(feed(packageName = "other.app"), "dev.pocketpc.core")
        }
    }

    private fun expectFailure(marker: String, block: () -> Unit) {
        try {
            block()
            fail("expected $marker")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains(marker))
        } catch (error: IllegalStateException) {
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains(marker))
        }
    }
}
