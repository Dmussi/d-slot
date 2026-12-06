package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The production behavior must never remap hardware input or mask saved folders. */
class DSlotBuildBehaviorReleaseTest {
    @Test fun konKrSavesAndShareSavesRemainUnchanged() {
        val policy = DSlotBuildBehavior.storagePolicy(
            "com.dmussi.dslot", "content://saves", "content://states", true)
        assertEquals("content://saves", policy.savesRoot)
        assertEquals("content://states", policy.statesRoot)
        assertTrue(policy.shareGbaSaves)
        assertNull(DSlotBuildBehavior.externalFolderRestrictionMessage("com.dmussi.dslot"))
    }

    @Test fun releaseBuildContainsNoAlternateLabBehavior() {
        val policy = DSlotBuildBehavior.storagePolicy(
            "com.dmussi.dslot.lab", "content://saves", "content://states", true)
        assertEquals("content://saves", policy.savesRoot)
        assertEquals("content://states", policy.statesRoot)
        assertTrue(policy.shareGbaSaves)
        assertNull(DSlotBuildBehavior.externalFolderRestrictionMessage("com.dmussi.dslot.lab"))
        assertNull(DSlotBuildBehavior.emulatorButton(54))
    }
}
