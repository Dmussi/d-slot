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

    /** The tab's buttons, in titled groups. */
    val SECTIONS: List<Pair<String, List<Command>>> = listOf(
        "SAVE STATES" to listOf(Command("Save state", "SAVE_STATE"), Command("Load state", "LOAD_STATE"),
            Command("Slot −", "STATE_SLOT_MINUS"), Command("Slot +", "STATE_SLOT_PLUS")),
        "PLAY" to listOf(Command("Pause", "PAUSE_TOGGLE"), Command("Fast forward", "FAST_FORWARD"),
            Command("Screenshot", "SCREENSHOT"), Command("RetroArch menu", "MENU_TOGGLE")),
        "PICTURE AND SOUND" to listOf(Command("Shader ‹", "SHADER_PREV"), Command("Shader ›", "SHADER_NEXT"),
            Command("Mute", "MUTE"), Command("Volume −", "VOLUME_DOWN"), Command("Volume +", "VOLUME_UP")),
        "GAME" to listOf(Command("Reset game", "RESET", confirm = true), Command("Quit game", "QUIT", confirm = true)),
    )

    // ------------------------------------------------------- auto fix ---
    //
    // Network Commands are a line of retroarch.cfg, which lives in
    // RetroArch's own folder where no other app may write. D-Slot instead
    // hands RetroArch a small config of its own that turns them on and then
    // includes the player's retroarch.cfg. RetroArch reads the topmost entry
    // of a key, so D-Slot's lines go first and the include last; whatever
    // RetroArch itself saves into this file while playing is kept.

    /** The file D-Slot keeps in the ROM folder. */
    const val CONFIG_NAME = "dslot-retroarch.cfg"
    private const val ENABLE = "network_cmd_enable = \"true\""
    private fun portLine() = "network_cmd_port = \"$PORT\""
    private fun includeLine(mainConfig: String) = "#include \"$mainConfig\""

    /** A fresh config for RetroArch's own retroarch.cfg at `mainConfig`. */
    fun configText(mainConfig: String): String = repairedConfig("", mainConfig)

    /** True when `text` already turns the commands on and includes
     *  `mainConfig` after every line of its own (RetroArch sorts the lines
     *  it saves, so D-Slot's two may be anywhere over the include). */
    fun configValid(text: String, mainConfig: String): Boolean {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val includes = lines.filter { it.startsWith("#include") }
        if (includes != listOf(includeLine(mainConfig)) || lines.last() != includes[0]) return false
        return lines.filter { keyOf(it) == "network_cmd_enable" } == listOf(ENABLE) &&
            lines.filter { keyOf(it) == "network_cmd_port" } == listOf(portLine())
    }

    /** `text` put right: D-Slot's two lines first, then every other setting
     *  RetroArch saved there, then the one include. */
    fun repairedConfig(text: String, mainConfig: String): String {
        val kept = text.lines().map { it.trim() }.filter {
            it.isNotEmpty() && !it.startsWith("#include") &&
                keyOf(it) != "network_cmd_enable" && keyOf(it) != "network_cmd_port"
        }
        return (listOf(ENABLE, portLine()) + kept + includeLine(mainConfig)).joinToString("\n") + "\n"
    }

    private fun keyOf(line: String): String = line.substringBefore('=', "").trim()

    /** This handheld, by its IPv4 address: RetroArch listens on IPv4 only,
     *  and Android's InetAddress.getLoopbackAddress() is the IPv6 one (::1),
     *  which never reaches it. */
    private val LOCAL: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun packet(text: String): DatagramPacket {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return DatagramPacket(bytes, bytes.size, LOCAL, PORT)
    }

    /** True when some app holds the command port (a RetroArch with
     *  Network Commands on): the port can't be taken while it is held.
     *  Only asked once RetroArch has failed to answer. */
    fun portHeld(): Boolean = try {
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = false
            socket.bind(java.net.InetSocketAddress(InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)), PORT))
        }
        false
    } catch (_: java.net.BindException) {
        true
    } catch (_: Exception) {
        false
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
