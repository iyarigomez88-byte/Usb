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

    @Test fun pausesAndResumesAcrossFolderBoundaries() {
        val session = ScanEngine(ScanLimits(maxNewEntriesPerPass = 1)).newSession(source, ScanRequest(Preset.ALL_FILES))
        var state = session.run(source)
        assertEquals(Status.PAUSED, state.status); assertTrue(state.canResume)
        repeat(8) { if (state.canResume) state = session.run(source) }
        assertEquals(Status.COMPLETE, state.status)
        assertEquals(4, state.progress.visited); assertEquals(3, state.progress.matched)
        assertEquals(2, state.progress.directories); assertTrue(state.progress.duplicates > 0)
        assertTrue(state.resumed); assertFalse(state.canResume)
    }
    @Test fun reconnectRetriesInterruptedFolderWithoutDoubleCounting() {
        val broken = Fixture(mapOf("root" to listOf(Entry("d", "backup", true), Entry("x", "readme.md", false))), "d")
        val session = ScanEngine().newSession(broken, ScanRequest(Preset.ALL_FILES))
        val before = session.run(broken)
        assertTrue(before.canResume); assertEquals(Status.PARTIAL, before.status)
        assertEquals(1, before.progress.matched)
        val after = session.run(source)
        assertEquals(Status.COMPLETE, after.status); assertEquals(3, after.progress.matched)
        assertTrue(after.flags.isEmpty()); assertFalse(after.canResume)
    }
    @Test fun providerLoadingDoesNotPretendScanIsComplete() {
        val loading = object : ReadOnlySource {
            override val rootId = "root"
            override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
                visit(Entry("x", "readme.md", false)); throw SourceStillLoading()
            }
        }
        val session = ScanEngine().newSession(loading, ScanRequest(Preset.ALL_FILES))
        val partial = session.run(loading)
        assertTrue("SOURCE_LOADING" in partial.flags); assertTrue(partial.canResume)
        val full = session.run(source)
        assertEquals(Status.COMPLETE, full.status); assertEquals(3, full.progress.matched)
    }
    @Test fun cancellationInsideFolderCanResume() {
        var stop = false
        val original = object : ReadOnlySource {
            override val rootId = "root"
            override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
                visit(Entry("x", "readme.md", false))
                stop = true
                visit(Entry("d", "backup", true))
            }
        }
        val session = ScanEngine().newSession(original, ScanRequest(Preset.ALL_FILES))
        val cancelled = session.run(original, { stop })
        assertEquals(Status.CANCELLED, cancelled.status); assertTrue(cancelled.canResume)
        assertEquals(1, cancelled.progress.matched)
        val full = session.run(source)
        assertEquals(Status.COMPLETE, full.status); assertEquals(3, full.progress.matched)
    }
    @Test fun resumeRejectsDifferentSourceEvenWithSameRootId() {
        val other = object : ReadOnlySource {
            override val rootId = "root"
            override val sourceKey = "different-authorized-tree"
            override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) { fail("must not query") }
        }
        val session = ScanEngine().newSession(source, ScanRequest(Preset.ALL_FILES))
        try { session.run(other); fail("must reject changed scope") } catch (_: IllegalArgumentException) { }
    }
    @Test fun exactRecoveryFilenameDisplacesEarlierGenericCandidate() {
        val fixture = Fixture(mapOf("root" to listOf(Entry("guess", "backup-codes.txt", false),
            Entry("actual", "github-recovery-codes.txt", false))))
        val result = ScanEngine(ScanLimits(maxResults = 1)).scan(fixture, ScanRequest(Preset.GITHUB_BACKUP))
        assertEquals(2, result.progress.matched); assertEquals("actual", result.findings.single().id)
    }
    @Test fun invalidMetadataAndTypeConflictAreNotSilentlyAccepted() {
        val fixture = Fixture(mapOf("root" to listOf(Entry("", "file.txt", false), Entry("a", "", false),
            Entry("same", "file.txt", false), Entry("same", "folder", true))))
        val result = ScanEngine().scan(fixture, ScanRequest(Preset.ALL_FILES))
        assertEquals(Status.PARTIAL, result.status)
        assertTrue("INVALID_METADATA" in result.flags); assertTrue("ID_TYPE_CONFLICT" in result.flags)
        assertEquals(1, result.progress.matched)
    }
    @Test fun rowReplayBudgetTerminatesWithoutInfiniteLoop() {
        val fixture = Fixture(mapOf("root" to List(20) { Entry("same", "file.txt", false) }))
        val session = ScanEngine(ScanLimits(maxRowsPerPass = 4)).newSession(fixture, ScanRequest(Preset.ALL_FILES))
        assertTrue(session.run(fixture).canResume)
        val result = session.run(fixture)
        assertFalse(result.canResume); assertTrue("REPLAY_LIMIT" in result.flags)
        assertEquals(Status.PARTIAL, result.status)
    }
    @Test fun identityBudgetFailsClosed() {
        val result = ScanEngine(ScanLimits(maxIdentityChars = 5)).scan(source, ScanRequest(Preset.ALL_FILES))
        assertEquals(Status.PARTIAL, result.status); assertTrue("IDENTITY_BUDGET" in result.flags)
        assertFalse(result.canResume)
    }
    @Test fun rejectsDotOnlyExtension() {
        try { ScanRequest(Preset.CUSTOM, "", "..."); fail("must reject empty normalized extension") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun syntheticHundredThousandEntriesCompleteInBoundedPasses() {
        val stream = object : ReadOnlySource {
            override val rootId = "root"
            override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
                for (i in 0 until 100_000) if (!visit(Entry("id-$i", "file-$i.txt", false))) break
            }
        }
        val session = ScanEngine().newSession(stream, ScanRequest(Preset.ALL_FILES))
        var result = session.run(stream)
        repeat(6) { if (result.canResume) result = session.run(stream) }
        assertEquals(Status.COMPLETE, result.status); assertEquals(100_000, result.progress.visited)
        assertEquals(100_000, result.progress.matched); assertEquals(200, result.findings.size)
        assertEquals(99_800, result.omittedResults); assertFalse(result.canResume)
    }

    @Test fun checkpointRoundTripRecoversAfterNewSession() {
        val session = ScanEngine(ScanLimits(maxNewEntriesPerPass = 1)).newSession(source, ScanRequest(Preset.ALL_FILES))
        val before = session.run(source); assertTrue(before.canResume)
        val bytes = java.io.ByteArrayOutputStream().also { session.writeCheckpoint(it) }.toByteArray()
        val restored = ScanSession.restoreCheckpoint(source, bytes.inputStream())
        var result = restored.run(source)
        repeat(8) { if (result.canResume) result = restored.run(source) }
        assertEquals(Status.COMPLETE, result.status)
        assertEquals(4, result.progress.visited); assertEquals(3, result.progress.matched)
        assertTrue(result.resumed)
    }
    @Test fun checkpointPreservesRankAndOriginalFilter() {
        val fixture = Fixture(mapOf("root" to listOf(Entry("gen", "backup-codes.txt", false),
            Entry("exact", "github-recovery-codes.txt", false), Entry("other", "file.txt", false))))
        val session = ScanEngine(ScanLimits(maxResults = 1, maxNewEntriesPerPass = 1)).newSession(fixture, ScanRequest(Preset.GITHUB_BACKUP))
        session.run(fixture)
        val bytes = java.io.ByteArrayOutputStream().also { session.writeCheckpoint(it) }.toByteArray()
        val recovered = ScanSession.restoreCheckpoint(fixture, bytes.inputStream())
        var result = recovered.run(fixture)
        if (result.canResume) result = recovered.run(fixture)
        assertEquals(Status.COMPLETE, result.status)
        assertEquals(2, result.progress.matched)
        assertEquals("exact", result.findings.single().id)
    }
    @Test fun checkpointRejectsWrongSourceAndTrailingData() {
        val session = ScanEngine(ScanLimits(maxNewEntriesPerPass = 1)).newSession(source, ScanRequest(Preset.ALL_FILES))
        session.run(source)
        val bytes = java.io.ByteArrayOutputStream().also { session.writeCheckpoint(it) }.toByteArray()
        val other = object : ReadOnlySource {
            override val rootId = "root"
            override val sourceKey = "different-tree"
            override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) { fail("must not list") }
        }
        try { ScanSession.restoreCheckpoint(other, bytes.inputStream()); fail("wrong scope") } catch (_: IllegalArgumentException) { }
        try { ScanSession.restoreCheckpoint(source, (bytes + byteArrayOf(0)).inputStream()); fail("trailing data") } catch (_: IllegalArgumentException) { }
    }
    @Test fun checkpointRejectsTruncationAndBadVersion() {
        val session = ScanEngine(ScanLimits(maxNewEntriesPerPass = 1)).newSession(source, ScanRequest(Preset.ALL_FILES))
        session.run(source)
        val bytes = java.io.ByteArrayOutputStream().also { session.writeCheckpoint(it) }.toByteArray()
        try { ScanSession.restoreCheckpoint(source, bytes.copyOf(bytes.size - 1).inputStream()); fail("truncated") } catch (_: IOException) { }
        bytes[7] = 99
        try { ScanSession.restoreCheckpoint(source, bytes.inputStream()); fail("bad version") } catch (_: IllegalArgumentException) { }
    }
    @Test fun completedSessionCannotBeCheckpointed() {
        val session = ScanEngine().newSession(source, ScanRequest(Preset.ALL_FILES))
        session.run(source)
        try { session.writeCheckpoint(java.io.ByteArrayOutputStream()); fail("terminal checkpoint") } catch (_: IllegalArgumentException) { }
    }
    @Test fun checkpointResumesLargeSyntheticCorpusWithoutRecounting() {
        val stream = object : ReadOnlySource {
            override val rootId = "root"
            override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
                for (i in 0 until 100_000) if (!visit(Entry("doc-$i", "fixture-$i.txt", false))) break
            }
        }
        val session = ScanEngine().newSession(stream, ScanRequest(Preset.ALL_FILES))
        assertTrue(session.run(stream).canResume)
        val data = java.io.ByteArrayOutputStream().also { session.writeCheckpoint(it) }.toByteArray()
        val restored = ScanSession.restoreCheckpoint(stream, data.inputStream())
        var result = restored.run(stream)
        repeat(6) { if (result.canResume) result = restored.run(stream) }
        assertEquals(Status.COMPLETE, result.status); assertEquals(100_000, result.progress.matched)
        assertEquals(200, result.findings.size)
    }
}
