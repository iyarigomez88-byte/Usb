package io.usbc.core

import org.junit.Assert.*
import org.junit.Test

class ReadOnlyPolicyTest {
    private val authority = ReadOnlyPolicy.STORAGE_AUTHORITY
    private val root = "ABCD-1234:backups"
    private val removable = ReadOnlyPolicy.Volume("ABCD-1234", true, false, false, true)
    private val read = ReadOnlyPolicy.Grant(true, false)
    private fun permits(rootId: String = root, volumes: List<ReadOnlyPolicy.Volume> = listOf(removable),
                        grants: List<ReadOnlyPolicy.Grant> = listOf(read, read, read),
                        provider: String? = authority, system: Boolean = true) =
        ReadOnlyPolicy.permits(provider, system, rootId, volumes, grants)

    @Test fun verifiedReadOnlyRemovableVolumeAllowed() { assertTrue(permits()); assertTrue(permits(rootId = "abcd-1234:")) }
    @Test fun unexpectedWriteOnAnyUriBlocks() {
        assertFalse(permits(grants = listOf(read, ReadOnlyPolicy.Grant(true, true), read)))
    }
    @Test fun missingReadOrMissingEvidenceBlocks() {
        assertFalse(permits(grants = listOf(read, ReadOnlyPolicy.Grant(false, false))))
        assertFalse(permits(grants = emptyList()))
        assertFalse(permits(grants = listOf(read)))
    }
    @Test fun internalAndCloudSourcesBlocked() {
        assertFalse(permits(rootId = "primary:Documents"))
        assertFalse(permits(rootId = "home:"))
        assertFalse(permits(provider = "example.cloud"))
        assertFalse(permits(system = false))
    }
    @Test fun unknownOrAmbiguousVolumesBlocked() {
        assertFalse(permits(volumes = emptyList()))
        assertFalse(permits(volumes = listOf(removable, removable)))
        assertFalse(permits(volumes = listOf(removable.copy(uuid = "OTHER"))))
    }
    @Test fun detachedOrInternalVolumesBlocked() {
        assertFalse(permits(volumes = listOf(removable.copy(mounted = false))))
        assertFalse(permits(volumes = listOf(removable.copy(removable = false))))
        assertFalse(permits(volumes = listOf(removable.copy(primary = true))))
        assertFalse(permits(volumes = listOf(removable.copy(emulated = true))))
    }
    @Test fun exactTreeAndDescendantsOnly() {
        assertTrue(ReadOnlyPolicy.within(root, root))
        assertTrue(ReadOnlyPolicy.within(root, "ABCD-1234:backups/sub/file.txt"))
        assertFalse(ReadOnlyPolicy.within(root, "ABCD-1234:backups-other/file.txt"))
        assertFalse(ReadOnlyPolicy.within(root, "DCBA-4321:backups/file.txt"))
    }
    @Test fun traversalAndMalformedIdsRejected() {
        for (id in listOf("ABCD-1234:backups/../secret", "ABCD-1234:backups//file",
            "ABCD-1234:backups/./file", "ABCD-1234:/backups", "ABCD-1234:backups/",
            "ABCD-1234:backups\\file", "missing-separator", "ABCD-1234:backups/\u0000")) {
            assertFalse("Rejected: $id", ReadOnlyPolicy.within(root, id))
        }
    }
}
