package io.usbc.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class MetadataCatalogTest {
    private class Fixture(override val rootId: String = "root", override val sourceKey: String = "tree-A",
                          private val entries: List<Entry> = listOf(
                          Entry("a", "backup-codes.txt", false, 10),
                          Entry("b", "github-recovery-codes.txt", false, 20),
                          Entry("c", "README.MD", false, 30),
                          Entry("d", "backup.tar.gz", false, 40),
                          Entry("e", "café.txt", false, null))) : ReadOnlySource {
        var calls = 0
        override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
            calls++
            if (parentId == rootId) for (e in entries) if (!visit(e)) break
        }
    }
    private fun reject(action: () -> Unit) {
        try { action(); fail("must reject") } catch (_: IllegalArgumentException) { }
    }
    @Test fun requeryDifferentFilterWithoutProviderCalls() {
        val source = Fixture()
        val session = ScanEngine().newSession(source, ScanRequest(Preset.GITHUB_BACKUP))
        assertEquals(2, session.run(source).progress.matched)
        val calls = source.calls
        val page = session.catalog.query(CatalogQuery(ScanRequest(Preset.CUSTOM, extension = ".MD")))
        assertEquals("c", page.results.single().id)
        assertEquals(5, page.indexedFiles); assertTrue(page.completeCoverage)
        assertEquals(calls, source.calls)
    }
    @Test fun unicodeExactAndCompoundExtension() {
        val source = Fixture()
        val session = ScanEngine().newSession(source, ScanRequest(Preset.ALL_FILES))
        session.run(source)
        assertEquals("e", session.catalog.query(CatalogQuery(ScanRequest(Preset.CUSTOM, "CAFE\u0301.TXT"), true)).results.single().id)
        assertEquals("d", session.catalog.query(CatalogQuery(ScanRequest(Preset.CUSTOM, "backup", "tar.gz"))).results.single().id)
        assertEquals(2, session.catalog.query(CatalogQuery(ScanRequest(Preset.CUSTOM, "backup"))).total)
    }
    @Test fun rankingPaginationAndStableResultCount() {
        val source = Fixture()
        val session = ScanEngine().newSession(source, ScanRequest(Preset.ALL_FILES)); session.run(source)
        val q = CatalogQuery(ScanRequest(Preset.GITHUB_BACKUP), limit = 1)
        val first = session.catalog.query(q); assertEquals("b", first.results.single().id)
        assertEquals(2, first.total); assertEquals(1, first.nextOffset)
        val second = session.catalog.query(q.copy(offset = first.nextOffset!!))
        assertEquals("a", second.results.single().id); assertNull(second.nextOffset)
        assertEquals(2, second.total)
    }
    @Test fun budgetExcludesButNeverClaimsComplete() {
        val catalog = MetadataCatalog("tree-A", "root", maxFiles = 1)
        catalog.add("a", "file.txt", "file.txt", 1)
        catalog.add("a", "file.txt", "file.txt", 1)
        catalog.add("b", "other.txt", "other.txt", 1)
        catalog.updateCoverage(ScanResult(Status.COMPLETE, ScanProgress(2,1,2,0), emptyList(), emptySet()))
        val page = catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES)))
        assertEquals(1, page.total); assertEquals(1, page.excluded)
        assertFalse(page.completeCoverage); assertTrue("CATALOG_BUDGET" in page.coverageFlags)
    }
    @Test fun partialCatalogCheckpointPreservesAllSeenFilesOnResume() {
        val source = Fixture()
        val session = ScanEngine(ScanLimits(maxNewEntriesPerPass = 2)).newSession(source, ScanRequest(Preset.GITHUB_BACKUP))
        assertTrue(session.run(source).canResume)
        assertFalse(session.catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES))).completeCoverage)
        val bytes = ByteArrayOutputStream().also(session::writeCheckpoint).toByteArray()
        val restored = ScanSession.restoreCheckpoint(source, ByteArrayInputStream(bytes))
        assertEquals(2, restored.catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES))).total)
        var result = restored.run(source)
        repeat(4) { if (result.canResume) result = restored.run(source) }
        assertEquals(Status.COMPLETE, result.status)
        val page = restored.catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES)))
        assertEquals(5, page.total); assertTrue(page.completeCoverage)
        assertTrue("RESUMED_NON_SNAPSHOT" in page.coverageFlags)
    }
    @Test fun legacyCheckpointRestoresProgressButMarksCatalogPartial() {
        val source = Fixture()
        val session = ScanEngine(ScanLimits(maxNewEntriesPerPass = 2)).newSession(source, ScanRequest(Preset.ALL_FILES))
        session.run(source)
        val v2 = ByteArrayOutputStream().also(session::writeCheckpoint).toByteArray()
        val nested = ByteArrayOutputStream().also(session.catalog::writeTo).toByteArray()
        val v1 = v2.copyOf(v2.size - nested.size).also { it[7] = 1 }
        val restored = ScanSession.restoreCheckpoint(source, ByteArrayInputStream(v1))
        var result = restored.run(source)
        repeat(4) { if (result.canResume) result = restored.run(source) }
        assertEquals(Status.COMPLETE, result.status)
        val page = restored.catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES)))
        assertEquals(3, page.total); assertFalse(page.completeCoverage)
        assertTrue("PRE_V2_CHECKPOINT" in page.coverageFlags)
    }
    @Test fun standaloneRoundtripValidatesScopeAndRejectsTrailingData() {
        val source = Fixture()
        val session = ScanEngine().newSession(source, ScanRequest(Preset.ALL_FILES)); session.run(source)
        val data = ByteArrayOutputStream().also(session.catalog::writeTo).toByteArray()
        val calls = source.calls
        val read = MetadataCatalog.readFrom(source, ByteArrayInputStream(data))
        assertEquals(session.catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES))), read.query(CatalogQuery(ScanRequest(Preset.ALL_FILES))))
        assertEquals(calls, source.calls)
        reject { MetadataCatalog.readFrom(Fixture(sourceKey = "tree-B"), ByteArrayInputStream(data)) }
        reject { MetadataCatalog.readFrom(source, ByteArrayInputStream(data + byteArrayOf(1))) }
    }
    @Test fun characterBudgetAndTruncationAreVisible() {
        val catalog = MetadataCatalog("tree-A", "root", maxChars = 8)
        catalog.add("a", "abcdef.txt", "abcdef.txt", 1)
        val page = catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES)))
        assertEquals(0, page.total); assertEquals(1, page.excluded); assertFalse(page.completeCoverage)
        val source = Fixture(entries = listOf(Entry("a", "a".repeat(513), false)))
        val session = ScanEngine().newSession(source, ScanRequest(Preset.ALL_FILES)); session.run(source)
        assertTrue("METADATA_TRUNCATED" in session.catalog.query(CatalogQuery(ScanRequest(Preset.ALL_FILES))).coverageFlags)
    }
    @Test fun syntheticHundredThousandRecordsWithExactQuery() {
        val catalog = MetadataCatalog("tree-A", "root")
        repeat(100_000) { catalog.add("id$it", "f$it.txt", "f$it.txt", null) }
        val q = CatalogQuery(ScanRequest(Preset.CUSTOM, "f99999.txt"), true)
        val page = catalog.query(q)
        assertEquals(100_000, page.indexedFiles); assertEquals("id99999", page.results.single().id)
        assertEquals(100_000, catalog.query(CatalogQuery(ScanRequest(Preset.CUSTOM, extension="txt"),offset=99950)).total)
    }
}
