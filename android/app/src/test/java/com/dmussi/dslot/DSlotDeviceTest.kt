package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Test

class DSlotDeviceTest {
    @Test
    fun aModelThatReadsAsANameStandsAlone() {
        // The Retroid Pocket Classic's maker is reported as Moorechip.
        assertEquals("Retroid Pocket Classic",
            DSlotDevice.displayName("Moorechip", "Retroid Pocket Classic"))
    }

    @Test
    fun aBareModelCodeGetsItsMaker() {
        assertEquals("Anbernic RG405M", DSlotDevice.displayName("Anbernic", "RG405M"))
        assertEquals("AYN Thor", DSlotDevice.displayName("AYN", "Thor"))
    }

    @Test
    fun theMakerIsNeverRepeatedOrInvented() {
        assertEquals("AYANEO Pocket Micro", DSlotDevice.displayName("AYANEO", "AYANEO Pocket Micro"))
        assertEquals("RG405M", DSlotDevice.displayName("", "RG405M"))
        assertEquals("Anbernic", DSlotDevice.displayName("Anbernic", ""))
    }
}
