package com.firesky.launcher

import android.os.Looper
import android.os.PowerManager
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneLinkTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val vault = PhoneVault(ctx)
    private val address = InetAddress.getByName("127.0.0.1")
    private val hub = PhoneHub(ctx, { address }, 0) { _, _ -> JSONObject().put("ok", true) }

    private fun frame(code: String, seq: Long, op: String = "pair"): String {
        val (id, key) = code.split('.')
        val msg = JSONObject().put("op", op).put("name", "iPhone")
        return PhoneWire.seal(id, key, seq, "request", msg).toString()
    }

    @Test fun onlyTheCurrentInvitationCanPairOnceAndRemovalIsImmediate() {
        val old = vault.invite()
        vault.closeCode()
        assertNull(vault.receive(frame(old, 1)))
        val code = vault.invite()
        assertEquals(32, PhoneWire.decode(code.substringAfter('.')).size)
        assertNull(vault.receive(frame(old, 2)))
        val request = vault.receive(frame(code, 1))!!
        assertEquals("iPhone", vault.devices().single().name)
        assertNull(vault.receive(frame(code, 2)))
        assertNotNull(vault.receive(frame(code, 2, "hello")))
        vault.remove(request.id)
        assertFalse(vault.allowed(request.id))
        assertNull(PhoneVault(ctx).receive(frame(code, 3, "hello")))
    }

    @Test fun changesWrongKeyDirectionAndReplaysFailEvenAfterRestartButTwoTabsCanOverlap() {
        val code = vault.invite()
        val id = code.substringBefore('.')
        val key = code.substringAfter('.')
        val wrong = id + "." + PhoneWire.random(32)
        assertNull(vault.receive(frame(wrong, 1)))
        assertNull(vault.receive(JSONObject(frame(code, 1)).put("n", 2).toString()))
        assertNull(vault.receive(PhoneWire.seal(id, key, 1, "response", JSONObject().put("op", "pair")).toString()))
        assertNotNull(vault.receive(frame(code, 1)))
        val next = frame(code, 3, "hello")
        assertNotNull(vault.receive(next))
        assertNull(vault.receive(next))
        val again = PhoneVault(ctx)
        assertNull(again.receive(next))
        assertNotNull(again.receive(frame(code, 2, "hello")))
        assertNull(again.receive(frame(code, 2, "hello")))
        assertNotNull(again.receive(frame(code, 100, "hello")))
        assertNull(again.receive(frame(code, 3, "hello")))
    }

    private fun ask(hub: PhoneHub, code: String, seq: Long, op: String): JSONObject {
        val (id, key) = code.split('.')
        val host = "127.0.0.1:" + hub.port
        val body = frame(code, seq, op)
        val reply = Socket(address, hub.port).use {
            it.soTimeout = 2500
            it.getOutputStream().write("POST /api HTTP/1.1\r\nHost: $host\r\nOrigin: http://$host\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
            it.getInputStream().bufferedReader().readText()
        }
        shadowOf(Looper.getMainLooper()).idle()
        if (!reply.startsWith("HTTP/1.1 200")) return JSONObject().put("refused", true)
        val sealed = JSONObject(reply.substringAfter("\r\n\r\n"))
        val iv = JSONObject(body).getString("iv")
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(PhoneWire.decode(key), "AES"),
                javax.crypto.spec.GCMParameterSpec(128, PhoneWire.decode(sealed.getString("iv"))))
            updateAAD("firesky.1|$id|$seq|reply|$iv".toByteArray())
        }
        return JSONObject(String(cipher.doFinal(PhoneWire.decode(sealed.getString("box")))))
    }

    @Test fun aPhoneIsInUseWhileItsPageSaysSoAndOnlyAWakeReachesASleepingTv() {
        var wakes = 0
        val acted = mutableListOf<String>()
        val hub = PhoneHub(ctx, { address }, 0, { wakes++; true }) { b, _ -> acted += b.getString("op"); JSONObject().put("ok", true) }
        val power = shadowOf(ctx.getSystemService(PowerManager::class.java))
        val main = shadowOf(Looper.getMainLooper())
        try {
            hub.show()
            val code = hub.code!!.substringAfter('#')
            ask(hub, code, 1, "pair")
            ask(hub, code, 2, "hello")
            assertEquals("iPhone", hub.using)
            main.idleFor(20, TimeUnit.SECONDS)
            ask(hub, code, 3, "hello")
            main.idleFor(20, TimeUnit.SECONDS)
            assertEquals("iPhone", hub.using)
            main.idleFor(11, TimeUnit.SECONDS)
            assertNull(hub.using)
            assertEquals(1, hub.paired.size)
            // Asleep: asking doesn't wake it, and it isn't in use. Only asking it to wake does.
            power.setIsInteractive(false)
            assertTrue(ask(hub, code, 4, "hello").getBoolean("asleep"))
            assertTrue(ask(hub, code, 5, "open").getBoolean("asleep"))
            assertEquals(0, wakes)
            assertTrue(acted.isEmpty())
            assertNull(hub.using)
            assertTrue(ask(hub, code, 6, "wake").getBoolean("ok"))
            assertEquals(1, wakes)
            power.setIsInteractive(true)
            ask(hub, code, 7, "hello")
            assertEquals("iPhone", hub.using)
            hub.remove(hub.paired.single().id)
            assertNull(hub.using)
            hub.show()
            assertTrue(ask(hub, code, 8, "wake").has("refused"))
            assertEquals(1, wakes)
        } finally { hub.stop(); power.setIsInteractive(true) }
    }

    @Test fun wakingTurnsTheScreenOnWithoutKeepingItOn() {
        val power = shadowOf(ctx.getSystemService(PowerManager::class.java))
        assertTrue(wakeTv(ctx))
        assertNull(org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock())
        power.setIsInteractive(false)
        try {
            assertTrue(wakeTv(ctx))
            val lock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
            assertTrue(lock.isHeld)
            shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS)
            assertFalse(lock.isHeld)
        } finally { power.setIsInteractive(true) }
    }

    private fun send(request: String): String = Socket(address, hub.port).use {
        it.soTimeout = 2500
        it.getOutputStream().write(request.toByteArray())
        it.getInputStream().bufferedReader().readText()
    }

    @Test fun onlyAnOpenCodeOrAPairListensAndTheHttpBoundaryIsStrict() {
        hub.start()
        assertEquals(0, hub.port)
        try {
            hub.show()
            val host = "127.0.0.1:" + hub.port
            val request = "GET / HTTP/1.1\r\nHost: $host\r\n\r\n"
            val page = send(request)
            assertTrue(page.startsWith("HTTP/1.1 200"))
            assertTrue(page.contains("Content-Security-Policy: default-src 'none'"))
            assertFalse(page.contains("Access-Control-"))
            assertFalse(page.contains(hub.code!!.substringAfter('#')))
            assertTrue(send(request.replace(host, "foreign")).startsWith("HTTP/1.1 403"))
            fun post(origin: String, len: Int) = send("POST /api HTTP/1.1\r\nHost: $host\r\nOrigin: $origin\r\nContent-Length: $len\r\n\r\n")
            assertTrue(post("http://different", 10).startsWith("HTTP/1.1 403"))
            assertTrue(post("http://$host", 9000).startsWith("HTTP/1.1 413"))
            repeat(12) {
                val bad = "POST /api HTTP/1.1\r\nHost: $host\r\nOrigin: http://$host\r\nContent-Length: 2\r\n\r\n{}"
                assertTrue(send(bad).startsWith("HTTP/1.1 403"))
            }
            assertTrue(post("http://$host", 2).startsWith("HTTP/1.1 429"))
            hub.hide()
            assertEquals(0, hub.port)
        } finally { hub.stop() }
    }

    @Test fun connectionsAreBoundedAndReleasedOnClose() {
        hub.show()
        val sockets = List(PhoneServer.LIMIT) { Socket(address, hub.port) }
        try {
            Socket(address, hub.port).use {
                it.soTimeout = 2000
                assertEquals(-1, it.getInputStream().read())
            }
        } finally {
            hub.hide()
            sockets.forEach { it.close() }
            hub.stop()
        }
    }

    @Test fun aNewSearchTakesThePlaceOfTheOneBeforeButNotOfAnotherTabs() {
        val done = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val slow = PhoneHub(ctx, { address }, 0) { body, _ ->
            val value = body.optString("value")
            if (value != "last") kotlinx.coroutines.delay(1500)
            done += value
            JSONObject().put("items", value)
        }
        slow.show()
        try {
            val (id, key) = slow.code!!.substringAfter('#').split('.')
            val host = "127.0.0.1:" + slow.port
            var n = 0L
            fun ask(op: String, value: String = "", tab: String = "a"): JSONObject {
                val seq = synchronized(this) { ++n }
                val sealed = PhoneWire.seal(id, key, seq, "request", JSONObject().put("op", op).put("value", value).put("tab", tab)).toString()
                val reply = Socket(address, slow.port).use {
                    it.soTimeout = 6000
                    it.getOutputStream().write("POST /api HTTP/1.1\r\nHost: $host\r\nOrigin: http://$host\r\nContent-Length: ${sealed.length}\r\n\r\n$sealed".toByteArray())
                    it.getInputStream().bufferedReader().readText()
                }
                assertTrue(reply.lines().first(), reply.startsWith("HTTP/1.1 200"))
                return JSONObject(reply.substringAfter("\r\n\r\n"))
            }
            ask("pair")
            // More letters than there are connections, each before the one before it is answered.
            val typing = List(PhoneServer.LIMIT * 2) { i -> kotlin.concurrent.thread { ask("search", "letter $i") }.also { Thread.sleep(60) } }
            val other = kotlin.concurrent.thread { ask("search", "other", tab = "b") }
            Thread.sleep(60)
            ask("search", "last")
            typing.forEach { it.join() }
            other.join()
            assertEquals(listOf("last", "other"), done.toList())
        } finally { slow.stop() }
    }

    @Test fun actualBrowserCodeAndKotlinCanExchangeSealedMessages() {
        hub.show()
        try {
            val process = ProcessBuilder("node", "../tools/test-phone-wire.cjs").redirectErrorStream(true).start()
            process.outputStream.bufferedWriter().use { it.write(hub.code!!) }
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            hub.hide()
            assertTrue(hub.port > 0)
            hub.remove(hub.devices.single().id)
            assertEquals(0, hub.port)
        } finally { hub.stop() }
    }
}
