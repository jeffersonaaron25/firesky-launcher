package com.firesky.launcher

import android.content.Context
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * What is plugged into the TV. Fire OS keeps the HDMI-CEC service away from apps, but the standard
 * TV-input list names each CEC device ("PlayStation 5") with an id like HDMI200004, whose first
 * digit after HDMI is the port. Whether a PlayStation is on comes from the PS5 itself.
 */
object Hdmi {
    data class Dev(val name: String, val port: Int, val on: Boolean? = null) {
        val model = modelOf(name)
        val playStation = model != null || name.contains("PlayStation", ignoreCase = true)
    }

    /** A TV with no named sources can still use a manually assigned PlayStation port. */
    data class Inputs(val present: Boolean = false, val devices: List<Dev> = emptyList()) {
        fun tiles(): List<Dev> {
            if (!present) return emptyList()
            if (Prefs.ps5Off) return devices.filterNot { it.playStation }
            val port = Prefs.ps5Port
            if (port == 0 || devices.any { it.playStation || it.port == port }) return devices
            return devices + Dev("PlayStation 5", port)
        }
    }

    // The CEC physical address is followed by the device id. Logical address 5 is
    // the audio system, even if its user-assigned label gives nothing away.
    private val CEC_ID = Regex("""/HDMI([1-4])[0-9a-fA-F]{3}([0-9a-fA-F]{2})$""")
    private val PS = Regex("""(?i)\b(?:playstation(?:®|\(R\))?\s*|ps)([45])\b""")
    internal fun modelOf(name: String) = PS.find(name)?.let { "PS" + it.groupValues[1] }
    private val AUDIO = Regex("""(?i)sound[\s-]*bar|audio[\s-]*system|\breceiver\b|\bavr\b|home[\s-]*theat(?:er|re)""")
    private val PORT = Regex("""(?i)HDMI(?:[\s_-]*\d+)?(?:\s*\(?e?ARC\)?)?""")

    internal fun source(id: String, label: String?): Dev? {
        val match = CEC_ID.find(id) ?: return null
        val name = label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (match.groupValues[2] == "05" || AUDIO.containsMatchIn(name) || PORT.matches(name)) return null
        return Dev(name, match.groupValues[1].toInt())
    }

    private fun named(devices: List<Dev>) = devices.distinctBy { it.port }.sortedBy { it.port }

    /** Whether this is a TV with HDMI inputs of its own, rather than a stick in one. */
    fun present(ctx: Context) = runCatching {
        ctx.getSystemService(TvInputManager::class.java)?.tvInputList.orEmpty().any { it.type == TvInputInfo.TYPE_HDMI || CEC_ID.containsMatchIn(it.id) }
    }.getOrDefault(false)

    fun devices(ctx: Context): Inputs = runCatching {
        val inputs = ctx.getSystemService(TvInputManager::class.java)?.tvInputList.orEmpty()
        val video = named(inputs.mapNotNull { info ->
            if (!CEC_ID.containsMatchIn(info.id)) return@mapNotNull null
            source(info.id, runCatching { info.loadLabel(ctx)?.toString() }.getOrNull())
        })
        // CEC listing and connection status don't tell us whether the device is on.
        // The existing PlayStation probe can't distinguish two connected consoles.
        val ps = video.singleOrNull { it.playStation && !Prefs.ps5Off }
        Inputs(video.isNotEmpty() || inputs.any { it.type == TvInputInfo.TYPE_HDMI },
            video.map { if (it === ps) it.copy(on = Ps5.isOn(it.model)) else it })
    }.onFailure { Log.w("FireSkyHdmi", "input list failed", it) }.getOrDefault(Inputs())

    /** DUMP-only sample devices, through the same name and port filters. */
    internal fun preview(list: String) = Inputs(true, named(list.split(',').mapNotNull { entry ->
        val parts = entry.split(':')
        val port = parts.first().toIntOrNull()?.takeIf { it in 1..4 } ?: return@mapNotNull null
        val d = source("test/HDMI" + port + "00004", parts.getOrNull(1)?.replace('_', ' ')) ?: return@mapNotNull null
        d.copy(on = when (parts.getOrNull(2)) { "on" -> true; "standby" -> false; else -> null })
    }))
}

/**
 * Asks the PS5 over the network, using the discovery message Remote Play uses. It answers
 * "200 Ok" when on and "620 Server Standby" in rest mode. Remembers its address after the first find.
 */
object Ps5 {
    @Volatile private var addr: InetAddress? = null
    private val MSG = "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:00030010\n".toByteArray()

    internal fun power(reply: String, expected: String? = null): Boolean? {
        val host = reply.lineSequence().firstOrNull { it.startsWith("host-type:") }?.substringAfter(':')?.trim()
        if (host != "PS5" && host != "PS4") return null
        if (expected != null && host != expected) return null
        return when (reply.lineSequence().first().substringAfter("HTTP/1.1 ", "").substringBefore(' ')) {
            "200" -> true
            "620" -> false
            else -> null
        }
    }

    fun isOn(model: String?): Boolean? = runCatching {
        DatagramSocket().use { sock ->
            sock.broadcast = true
            sock.soTimeout = 700
            val targets = listOfNotNull(addr, InetAddress.getByName("255.255.255.255"))
            repeat(2) {
                for (t in targets) sock.send(DatagramPacket(MSG, MSG.size, t, 9302))
                val buf = ByteArray(1024)
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                    val text = String(buf, 0, pkt.length)
                    power(text, model)?.let {
                        addr = pkt.address
                        return@runCatching it
                    }
                } catch (_: SocketTimeoutException) { }
            }
            null
        }
    }.getOrNull()
}

/**
 * Switches inputs through Amazon's own input service. It is exported without a permission and does
 * the same switch as the Inputs menu, including parental-control checks. Its "inputType" uses
 * Amazon's numbering: HDMI 1-4 are 2, 3, 4 and 10.
 */
object Input {
    private val TYPE = mapOf(1 to 2, 2 to 3, 3 to 4, 4 to 10)

    fun switchTo(ctx: Context, port: Int): Boolean {
        val type = TYPE[port] ?: return false
        val i = android.content.Intent()
            .setClassName("com.amazon.tv.inputpreference.service", "com.amazon.tv.inputpreference.service.KaminoInputSwitchService")
            .putExtra("inputType", type)
        return runCatching { ctx.startService(i) != null }.getOrDefault(false)
    }
}
