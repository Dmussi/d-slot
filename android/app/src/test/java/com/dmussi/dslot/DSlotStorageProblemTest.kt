package com.dmussi.dslot

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class DSlotStorageProblemTest {
    @Test fun errorsAreSpecificOnlyWhenSupported() {
        assertEquals("SD CARD READ-ONLY", DSlotStorageProblem.message(listOf("EROFS")))
        assertEquals("SD CARD READ-ONLY", DSlotStorageProblem.message(listOf("Failed to mkdir"), true))
        assertEquals("FOLDER ACCESS DENIED", DSlotStorageProblem.message(listOf("SecurityException: denied")))
        assertEquals("NOT ENOUGH SPACE", DSlotStorageProblem.message(listOf("ENOSPC")))
        assertEquals("COPY FAILED", DSlotStorageProblem.message(listOf("Failed to mkdir")))
        assertEquals("COPY FAILED", DSlotStorageProblem.message(listOf("EIO")))
        assertEquals("SD CARD READ-ONLY", DSlotStorageProblem.message(listOf(
            DSlotStorageProblem.describe(IOException("provider", IOException("EROFS"))))))
    }

    @Test fun backingMountCanBeReadOnlyWhileFuseIsWritable() {
        val uuid = "6AFD-80FF"
        assertTrue(DSlotStorageProblem.readOnlyMount(
            "28 1 179:25 / /mnt/media_rw/$uuid ro,nosuid - exfat /dev/block/mmcblk1p1 ro,errors=remount-ro", uuid))
        assertFalse(DSlotStorageProblem.readOnlyMount(
            "29 1 0:44 / /storage/$uuid rw,nosuid - fuse /dev/fuse rw", uuid))
        assertFalse(DSlotStorageProblem.readOnlyMount(
            "28 1 179:25 / /mnt/media_rw/$uuid rw,nosuid - exfat /dev/block/mmcblk1p1 rw,errors=remount-ro", uuid))
        assertFalse(DSlotStorageProblem.readOnlyMount(
            "28 1 179:25 / /mnt/media_rw/OTHER ro - exfat /dev/block/mmcblk1p1 ro", uuid))
    }
}
