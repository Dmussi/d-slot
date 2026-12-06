package com.dmussi.dslot

import android.os.Build
import android.view.KeyEvent

/**
 * Development-only behavior for the Android ARM64 emulator on Mac and the
 * side-by-side multiplayer QA install. Not packaged in the release APK.
 */
internal object DSlotBuildBehavior {
    fun verboseEmulationInput(): Boolean = true
    private val isAndroidEmulator by lazy {
        val fingerprint = Build.FINGERPRINT.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        fingerprint.startsWith("generic") || fingerprint.contains("sdk_gphone") ||
            hardware.contains("ranchu") || hardware.contains("goldfish")
    }

    fun emulatorButton(key: Int): Int? {
        if (!isAndroidEmulator) return null
        return when (key) {
            KeyEvent.KEYCODE_Z -> KeyEvent.KEYCODE_BUTTON_A
            KeyEvent.KEYCODE_X -> KeyEvent.KEYCODE_BUTTON_B
            KeyEvent.KEYCODE_A -> KeyEvent.KEYCODE_BUTTON_X
            KeyEvent.KEYCODE_S -> KeyEvent.KEYCODE_BUTTON_Y
            KeyEvent.KEYCODE_Q -> KeyEvent.KEYCODE_BUTTON_L1
            KeyEvent.KEYCODE_E -> KeyEvent.KEYCODE_BUTTON_R1
            KeyEvent.KEYCODE_1 -> KeyEvent.KEYCODE_BUTTON_L2
            KeyEvent.KEYCODE_2 -> KeyEvent.KEYCODE_BUTTON_R2
            KeyEvent.KEYCODE_SPACE -> KeyEvent.KEYCODE_BUTTON_SELECT
            KeyEvent.KEYCODE_ENTER -> KeyEvent.KEYCODE_BUTTON_START
            KeyEvent.KEYCODE_TAB -> KeyEvent.KEYCODE_BUTTON_MODE
            else -> null // Arrow keys are already Android D-pad events.
        }
    }

    private fun isolatedLab(packageName: String): Boolean =
        packageName == "com.dmussi.dslot.lab" || packageName == "com.dmussi.dslot.diag"

    fun storagePolicy(
        packageName: String,
        savesRoot: String?,
        statesRoot: String?,
        shareGbaSaves: Boolean
    ): DSlotStorageSelection =
        if (isolatedLab(packageName)) DSlotStorageSelection(null, null, false)
        else DSlotStorageSelection(savesRoot, statesRoot, shareGbaSaves)

    fun externalFolderRestrictionMessage(packageName: String): String? =
        if (isolatedLab(packageName))
            "Emulation Lab: external saves/states disabled to protect Slot data."
        else null
}
