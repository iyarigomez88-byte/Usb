package io.usbc.core

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ScanEngineTest {
    private class Fixture(private val children: Map<String, List<Entry>>, private val failing: String? = null) : ReadOnlySource {
        override val rootId = "root"
        override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
            if (parentId == failing) throw IOException("fixture only")
            for (e in children[parentId].orEmpty()) if (!visit(e)) break
        }
    }
    private val source = Fixture(mapOf("root" to listOf(Entry("d", "backup", true), Entry("x", "readme.md", false)),
        "d" to listOf(Entry("r", "github-recovery-codes.txt", false, 100), Entry("u", "photo.jpg", false))))
    @Test fun locatesExactDocumentWithoutReadingBytes() {
        val result = ScanEngine().scan(source, ScanRequest(Preset.GITHUB_BACKUP))
        assertEquals(Status.COMPLETE, result.status); assertEquals(1, result.progress.matched)
        assertEquals("backup / github-recovery-codes.txt", result.findings.single().relativeLocation)
    }
    @Test fun combinesCaseInsensitiveNameAndExtension() {
        val result = ScanEngine().scan(source, ScanRequest(Preset.CUSTOM, "GITHUB", ".TXT"))
        assertEquals("r", result.findings.single().id)
    }
    @Test fun rejectsEmptyCustomRequest() {
        try { ScanRequest(Preset.CUSTOM); fail("must reject unconstrained custom scan") } catch (_: IllegalArgumentException) { }
    }
    @Test fun limitReturnsPartialNotComplete() {
        val result = ScanEngine(ScanLimits(maxEntries = 1)).scan(source, ScanRequest(Preset.ALL_FILES))
        assertEquals(Status.PARTIAL, result.status); assertTrue("ENTRY_LIMIT" in result.flags)
    }
    @Test fun cancelledDoesNotVisit() {
        val result = ScanEngine().scan(source, ScanRequest(Preset.ALL_FILES), { true })
        assertEquals(Status.CANCELLED, result.status); assertEquals(0, result.progress.visited)
    }
    @Test fun stopsOnProviderFailure() {
        val result = ScanEngine().scan(Fixture(mapOf("root" to listOf(Entry("d", "folder", true))), "d"), ScanRequest(Preset.ALL_FILES))
        assertEquals(Status.PARTIAL, result.status); assertTrue("SOURCE_READ_ERROR" in result.flags)
    }
    @Test fun resultDisplayLimitNotMisrepresentedAsScanLimit() {
        val result = ScanEngine(ScanLimits(maxResults = 1)).scan(source, ScanRequest(Preset.ALL_FILES))
        assertEquals(Status.COMPLETE, result.status); assertEquals(3, result.progress.matched); assertEquals(2, result.omittedResults)
    }
    @Test fun cyclicDirectoryDoesNotLoop() {
        val cyclic = Fixture(mapOf("root" to listOf(Entry("root", "loop", true))))
        val result = ScanEngine().scan(cyclic, ScanRequest(Preset.ALL_FILES))
        assertEquals(Status.PARTIAL, result.status); assertTrue("DIRECTORY_ALIAS" in result.flags)
    }
}
