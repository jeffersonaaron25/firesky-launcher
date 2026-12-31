package com.firesky.launcher

import android.content.Context
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The only public fields are a random phone id, sequence number and random IV.
 * A reply is bound to the exact request IV, as well as its direction and phone. */
internal object PhoneWire {
    private val rng = SecureRandom()
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun decode(value: String): ByteArray = Base64.getUrlDecoder().decode(value)
    fun random(bytes: Int) = encode(ByteArray(bytes).also(rng::nextBytes))

    private fun cipher(mode: Int, id: String, key: String, n: Long, direction: String, iv: String): Cipher {
        val nonce = decode(iv)
        require(nonce.size == 12 && encode(nonce) == iv)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(decode(key), "AES"), GCMParameterSpec(128, nonce))
            updateAAD("firesky.1|$id|$n|$direction".toByteArray())
        }
    }

    fun seal(id: String, key: String, n: Long, direction: String, body: JSONObject): JSONObject {
        val iv = random(12)
        val encrypted = cipher(Cipher.ENCRYPT_MODE, id, key, n, direction, iv).doFinal(body.toString().toByteArray())
        return JSONObject().put("id", id).put("n", n).put("iv", iv).put("box", encode(encrypted))
    }

    fun open(id: String, key: String, n: Long, frame: JSONObject): JSONObject {
        val cipher = cipher(Cipher.DECRYPT_MODE, id, key, n, "request", frame.getString("iv"))
        return JSONObject(String(cipher.doFinal(decode(frame.getString("box"))), Charsets.UTF_8))
    }
}

internal class PairedPhone(val id: String, val name: String)
internal class PhoneRequest(val id: String, val body: JSONObject, val reply: (JSONObject) -> JSONObject)

/** Only the currently displayed invitation lives in memory. A paired phone's high-water
 * mark and 64-bit window are committed before dispatch, in the same private record as
 * its key. Tabs allocate numbers in IndexedDB, but may reach the TV out of order. */
internal class PhoneVault(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("paired-phones", Context.MODE_PRIVATE)
    private var invitation: String? = null
    private val revoked = mutableSetOf<String>()

    @Synchronized fun devices() = prefs.all.mapNotNull { (id, value) ->
        if (id in revoked) null else PairedPhone(id, JSONObject(value as String).getString("name"))
    }.sortedBy { it.id }

    @Synchronized fun invite(): String {
        val code = PhoneWire.random(16) + "." + PhoneWire.random(32)
        invitation = code
        return code
    }

    @Synchronized fun closeCode() { invitation = null }
    @Synchronized fun allowed(id: String) = id !in revoked && prefs.contains(id)
    @Synchronized fun remove(id: String) {
        revoked.add(id)
        prefs.edit().remove(id).commit()
    }

    @Synchronized fun receive(text: String): PhoneRequest? = runCatching {
        val frame = JSONObject(text)
        val id = frame.getString("id")
        val n = frame.getLong("n")
        if (n !in 1..9_007_199_254_740_991L || id in revoked) return null
        val record = prefs.getString(id, null)?.let(::JSONObject)
        val key = record?.getString("key") ?: invitation?.takeIf { it.substringBefore('.') == id }
            ?.substringAfter('.') ?: return null
        val body = PhoneWire.open(id, key, n, frame)
        if ((record == null) != (body.getString("op") == "pair")) return null
        val high = record?.getLong("high") ?: 0L
        val used = record?.getLong("used") ?: 0L
        val shift = n - high
        if (shift <= -64 || (shift <= 0 && used and (1L shl -shift.toInt()) != 0L)) return null
        val mask = when {
            shift >= 64 -> 1L
            shift > 0 -> (used shl shift.toInt()) or 1L
            else -> used or (1L shl -shift.toInt())
        }
        val name = body.optString("name").takeIf { it in listOf("iPhone", "iPad", "Android") } ?: "Phone"
        val saved = record ?: JSONObject().put("name", name).put("key", key)
        saved.put("high", maxOf(n, high)).put("used", mask)
        if (!prefs.edit().putString(id, saved.toString()).commit()) {
            remove(id)
            return null
        }
        if (record == null) closeCode()
        val direction = "reply|" + frame.getString("iv")
        PhoneRequest(id, body) { PhoneWire.seal(id, key, n, direction, it) }
    }.getOrNull()
}
