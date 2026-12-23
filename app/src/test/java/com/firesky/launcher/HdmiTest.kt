package com.firesky.launcher

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HdmiTest {
    @Test fun namedCecVideoSourcesUseTheirPhysicalPort() {
        for ((i, name) in listOf("Xbox Series X", "Nintendo Switch", "Cable box", "Blu-ray").withIndex()) {
            val port = i + 1
            val d = Hdmi.source("tv/input/HDMI" + port + "00004", " $name ")!!
            assertEquals(name, d.name)
            assertEquals(port, d.port)
            assertNull(d.on)
        }
        assertEquals(3, Hdmi.source("tv/input/HDMI31000B", "Disc player")!!.port)
    }

    @Test fun audioDevicesAndUnnamedPortsStayOut() {
        for (name in listOf(null, "", "   ", "HDMI", "HDMI 2", "HDMI 2 (ARC)", "Soundbar", "Sound Bar 900", "AV Receiver", "AVR-X1700H", "Audio System")) {
            assertNull(name, Hdmi.source("input/HDMI200004", name))
        }
        assertNull(Hdmi.source("input/HDMI200005", "Living room"))
        assertNull(Hdmi.source("input/HW200004", "Xbox"))
        assertNull(Hdmi.source("input/HDMI500004", "Xbox"))
        assertNull(Hdmi.source("input/HDMI2", "Xbox"))
    }

    @Test fun noTvInputsAndNoHdmiServiceMeanNoTiles() {
        val inputs = Hdmi.devices(RuntimeEnvironment.getApplication())
        assertFalse(inputs.present)
        assertTrue(inputs.tiles().isEmpty())
    }

    @Test fun everySourceUsesTheExistingFireTvInputMapping() {
        val ctx = RuntimeEnvironment.getApplication()
        assertFalse(Input.switchTo(ctx, 0))
        for ((i, expected) in listOf(2, 3, 4, 10).withIndex()) {
            assertTrue(Input.switchTo(ctx, i + 1))
            val request = shadowOf(ctx).nextStartedService
            assertEquals("com.amazon.tv.inputpreference.service", request.component!!.packageName)
            assertEquals(expected, request.getIntExtra("inputType", -1))
        }
        assertFalse(Input.switchTo(ctx, 5))
    }

    @Test fun onlyAnExplicitConsoleReplyEstablishesPower() {
        assertEquals(true, Ps5.power("HTTP/1.1 200 Ok\nhost-type:PS5"))
        assertEquals(false, Ps5.power("HTTP/1.1 620 Server Standby\nhost-type:PS5"))
        assertNull(Ps5.power("HTTP/1.1 500 Error\nhost-type:PS5"))
        assertNull(Ps5.power("HTTP/1.1 200 Ok\nhost-type:TV"))
        assertNull(Ps5.power(""))
        assertNull(Ps5.power("HTTP/1.1 200 Ok\nhost-type:PS4", "PS5"))
        assertEquals("PS5", Hdmi.source("input/HDMI200004", "PlayStation5")!!.model)
        assertEquals("PS4", Hdmi.source("input/HDMI200004", "PS4 Pro")!!.model)
    }
}
