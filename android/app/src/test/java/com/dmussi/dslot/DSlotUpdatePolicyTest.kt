package com.dmussi.dslot

import org.junit.Assert.*
import org.junit.Test

class DSlotUpdatePolicyTest {
    private val day = DSlotUpdatePolicy.DAY_MS
    @Test fun automaticChecksRunOnlyAfter24Hours() {
        assertFalse(DSlotUpdatePolicy.due(day, 1, 0))
        assertTrue(DSlotUpdatePolicy.due(day + 1, 1, 0))
        assertFalse(DSlotUpdatePolicy.due(day + 1, 1, day))
        assertTrue(DSlotUpdatePolicy.due(day + DSlotUpdatePolicy.RETRY_MS + 1, 1, day))
        assertTrue(DSlotUpdatePolicy.due(day, 0, 0))
    }

    @Test fun onlyPublishedStableIsEligibleForStableInstallations() {
        assertTrue(DSlotUpdatePolicy.eligible("1.1.0", "1.2.0", false))
        assertFalse(DSlotUpdatePolicy.eligible("1.1.0", "1.2.0-beta2", true))
        assertFalse(DSlotUpdatePolicy.eligible("1.1.0", "1.2.0-beta2", false))
        assertFalse(DSlotUpdatePolicy.eligible("1.2.0", "1.2.0-beta3", true))
    }

    @Test fun betaCanUpdateToAnotherBetaOrNewStable() {
        assertTrue(DSlotUpdatePolicy.eligible("1.2.0-beta2", "1.2.0-beta3", true))
        assertTrue(DSlotUpdatePolicy.eligible("1.2.0-beta2", "1.2.0", false))
        assertFalse(DSlotUpdatePolicy.eligible("1.2.0-beta2", "1.1.0", false))
        assertFalse(DSlotUpdatePolicy.newer("1.2.0-beta1", "1.2.0-beta2"))
        assertTrue(DSlotUpdatePolicy.newer("1.2.0-beta10", "1.2.0-beta2"))
        assertFalse(DSlotUpdatePolicy.newer("1.2.0-beta2", "1.2.0-beta10"))
    }

    @Test fun invalidOrForgedVersionCannotBeAnUpgrade() {
        assertFalse(DSlotUpdatePolicy.newer("beta-latest", "1.1.0"))
        assertFalse(DSlotUpdatePolicy.newer("1.2.0-extra", "1.2.0"))
        assertFalse(DSlotUpdatePolicy.newer("1.1.0", "1.1.0"))
        assertFalse(DSlotUpdatePolicy.newer("konkr-v1.1.0", "1.2.0-beta2"))
    }

    @Test fun installedStableGreaterThanOlderRelease() {
        assertTrue(DSlotUpdatePolicy.newer("konkr-v1.2.0", "1.1.0"))
        assertTrue(DSlotUpdatePolicy.newer("1.3.0", "1.2.99"))
    }

    @Test fun dSlotUpdatesOnlyFromItsOwnReleases() {
        assertTrue(DSlotUpdatePolicy.releasePage("https://github.com/Dmussi/d-slot/releases/tag/v3.2.2-dslot.40"))
        assertTrue(DSlotUpdatePolicy.releasePage("https://github.com/Dmussi/slot-for-android/releases/tag/v3.2.2-dslot.40"))
        assertFalse(DSlotUpdatePolicy.releasePage("https://github.com/Baggio94/slot-for-android/releases/tag/v1.3.6"))
        assertFalse(DSlotUpdatePolicy.releasePage("https://github.com/Dmussi/slot-for-androidx/releases/tag/v1.3.6"))
        assertTrue(DSlotUpdatePolicy.assetPath("/Dmussi/slot-for-android/releases/download/v3.2.2-dslot.40/a.apk"))
        assertFalse(DSlotUpdatePolicy.assetPath("/Baggio94/slot-for-android/releases/download/v1.3.6/a.apk"))
        assertFalse(DSlotUpdatePolicy.assetPath("/Dmussi/slot-for-android/archive/v1.3.6.zip"))
    }

    @Test fun eachBuildIsNewerThanTheLast() {
        assertTrue(DSlotUpdatePolicy.newer("v3.2.2-dslot.41", "3.2.2-dslot.40"))
        assertTrue(DSlotUpdatePolicy.newer("v3.2.2-dslot.100", "3.2.2-dslot.99"))
        assertTrue(DSlotUpdatePolicy.eligible("3.2.2-dslot.40", "3.2.2-dslot.41", prerelease = false))
    }

    @Test fun oldAndNewTagsNameTheirVersion() {
        assertEquals("1.3.5", DSlotUpdatePolicy.tagVersion("konkr-v1.3.5"))
        assertEquals("1.3.6", DSlotUpdatePolicy.tagVersion("v1.3.6"))
        assertEquals("1.3.6-beta2", DSlotUpdatePolicy.tagVersion("v1.3.6-beta2"))
        assertNull(DSlotUpdatePolicy.tagVersion("1.3.6"))
        assertNull(DSlotUpdatePolicy.tagVersion("konkr-1.3.6"))
        assertNull(DSlotUpdatePolicy.tagVersion("other-v1.3.6"))
    }

    @Test fun newApkNameIsPreferredOverTheOldOne() {
        assertEquals(2, DSlotUpdatePolicy.apkRank("D-Slot-1.3.6-arm64.apk", "1.3.6"))
        assertEquals(0, DSlotUpdatePolicy.apkRank("slot-for-android-1.3.6-arm64.apk", "1.3.6"))
        assertEquals(0, DSlotUpdatePolicy.apkRank("D-Slot-1.3.5-arm64.apk", "1.3.6"))
        assertEquals(0, DSlotUpdatePolicy.apkRank("SHA256SUMS.txt", "1.3.6"))
    }

    @Test fun releaseNotesReadAsPlainLinesNewestFirst() {
        assertEquals("• Guide: saved per game\n• Fix x",
            DSlotUpdatePolicy.plainNotes("## What's new\n\n- Guide: **saved** per game\r\n- Fix `x`\n"))
        assertEquals("D-Slot 3.2.2-dslot.22\n• Newest\n\nD-Slot 3.2.2-dslot.20\n• Older",
            DSlotUpdatePolicy.changelog(listOf("3.2.2-dslot.20" to "- Older", "3.2.2-dslot.22" to "- Newest")))
        assertTrue(DSlotUpdatePolicy.changelog(List(20) { "3.2.2-dslot.$it" to "- " + "x".repeat(900) }).length < 6100)
    }
}
