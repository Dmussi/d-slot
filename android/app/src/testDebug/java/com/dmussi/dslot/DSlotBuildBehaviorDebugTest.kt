package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** These assertions apply only to the test/debug APK, never production. */
class DSlotBuildBehaviorDebugTest {
    @Test fun ordinaryInstallKeepsSharedStorage() {
        val policy = DSlotBuildBehavior.storagePolicy(
            "com.dmussi.dslot", "content://saves", "content://states", true)
        assertEquals("content://saves", policy.savesRoot)
        assertEquals("content://states", policy.statesRoot)
        assertTrue(policy.shareGbaSaves)
        assertNull(DSlotBuildBehavior.externalFolderRestrictionMessage("com.dmussi.dslot"))
    }

    @Test fun emulationLabIsStorageIsolatedFromVerifiedAndBetaSlot() {
        val policy = DSlotBuildBehavior.storagePolicy(
            "com.dmussi.dslot.diag", "content://saves", "content://states", true)
        assertNull(policy.savesRoot)
        assertNull(policy.statesRoot)
        assertFalse(policy.shareGbaSaves)
        assertNotNull(
            DSlotBuildBehavior.externalFolderRestrictionMessage("com.dmussi.dslot.diag"))
    }

    @Test fun multiplayerQaInstallIsAlwaysStorageIsolated() {
        val policy = DSlotBuildBehavior.storagePolicy(
            "com.dmussi.dslot.lab", "content://saves", "content://states", true)
        assertNull(policy.savesRoot)
        assertNull(policy.statesRoot)
        assertFalse(policy.shareGbaSaves)
        assertNotNull(DSlotBuildBehavior.externalFolderRestrictionMessage("com.dmussi.dslot.lab"))
    }
}
