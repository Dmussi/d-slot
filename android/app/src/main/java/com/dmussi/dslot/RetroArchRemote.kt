package com.dmussi.dslot

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * RetroArch's Network Control Interface (Settings > Network > Network
 * Commands in RetroArch, UDP port 55355 on this handheld): the commands the
 * in-game Controls tab sends to the game playing on the other screen.
 * Network calls: never on the UI thread.
 */
internal object RetroArchRemote {
    const val PORT = 55355

    /** A button of the Controls tab: its label and RetroArch's command. */
    class Command(val label: String, val command: String, val confirm: Boolean = false)

    /** The tab's buttons, in rows. */
    val ROWS: List<List<Command>> = listOf(
        listOf(Command("Save state", "SAVE_STATE"), Command("Load state", "LOAD_STATE"),
            Command("Slot −", "STATE_SLOT_MINUS"), Command("Slot +", "STATE_SLOT_PLUS")),
        listOf(Command("Pause", "PAUSE_TOGGLE"), Command("Fast forward", "FAST_FORWARD"),
            Command("Screenshot", "SCREENSHOT"), Command("RetroArch menu", "MENU_TOGGLE")),
        listOf(Command("Shader ‹", "SHADER_PREV"), Command("Shader ›", "SHADER_NEXT"),
            Command("Mute", "MUTE"), Command("Vol −", "VOLUME_DOWN"), Command("Vol +", "VOLUME_UP")),
        listOf(Command("Reset game", "RESET", confirm = true), Command("Quit game", "QUIT", confirm = true)),
    )

    private fun packet(text: String): DatagramPacket {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return DatagramPacket(bytes, bytes.size, InetAddress.getLoopbackAddress(), PORT)
    }

    /** Sends one command; false when it could not even be sent. */
    fun send(command: String): Boolean = try {
        DatagramSocket().use { it.send(packet(command)) }
        true
    } catch (_: Exception) {
        false
    }

    /** RetroArch's version when it answers (Network Commands are on and a
     *  RetroArch is running), else null. */
    fun version(timeoutMs: Int = 600): String? = try {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            socket.send(packet("VERSION"))
            val buffer = ByteArray(256)
            val answer = DatagramPacket(buffer, buffer.size)
            socket.receive(answer)
            String(answer.data, 0, answer.length, Charsets.UTF_8).trim().ifBlank { null }
        }
    } catch (_: SocketTimeoutException) {
        null
    } catch (_: Exception) {
        null
    }
}
