package com.firesky.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

internal typealias PhoneAction = suspend (JSONObject, () -> Boolean) -> JSONObject

/** Owned by the accessibility service. The settings panel only borrows the invitation. */
internal object Phones {
    var hub by mutableStateOf<PhoneHub?>(null)
    fun start(ctx: Context, action: PhoneAction) {
        stop()
        hub = PhoneHub(ctx, action = action).also { it.start() }
    }
    fun stop() {
        hub?.stop()
        hub = null
    }
}

private fun homeAddress(): InetAddress? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("eth")) }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
}.getOrNull()

internal class PhoneHub(
    private val ctx: Context,
    private val address: () -> InetAddress? = ::homeAddress,
    private val fixedPort: Int = 48116,
    private val action: PhoneAction,
) {
    private val vault = PhoneVault(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val checkAddress = Runnable { refresh() }
    @Volatile private var server: PhoneServer? = null
    @Volatile private var stopped = false
    val port get() = server?.port ?: 0
    val devices get() = vault.devices()
    var paired by mutableStateOf(devices)
        private set
    var code by mutableStateOf<String?>(null)
        private set
    var connected by mutableStateOf<String?>(null)
        private set
    var index by mutableIntStateOf(0)
    private var panel = false
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val searches = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    fun start() = refresh()

    fun show() {
        panel = true
        index = 0
        connected = null
        closeCode()
        refresh()
    }

    fun hide() {
        panel = false
        closeCode()
        refresh()
    }

    fun remove(id: String) {
        vault.remove(id)
        paired = devices
        index = 0
        if (connected != null) connected = null
        refresh()
    }

    private fun closeCode() {
        vault.closeCode()
        code = null
    }

    private fun refresh() {
        main.removeCallbacks(checkAddress)
        val wanted = !stopped && (panel || devices.isNotEmpty())
        val ip = if (wanted) address() else null
        if (ip == null || server?.address != ip) {
            closeCode()
            server?.stop()
            server = null
        }
        if (!wanted) return
        if (ip != null && server == null) {
            server = runCatching { PhoneServer(ctx, ip, fixedPort, ::exchange).also { it.start() } }.getOrNull()
        }
        if (panel && code == null && connected == null) server?.let {
            code = "http://${it.host}/#" + vault.invite()
        }
        main.postDelayed(checkAddress, 10_000)
    }

    fun stop() {
        stopped = true
        hide()
        work.cancel()
    }

    /**
     * Someone typing sends a search every few letters, and only the last one matters. Each tab's
     * newest search takes the place of the one before, which answers at once and does no more work.
     * Left to finish, on a TV they'd use up the connections, and the page would say it can't reach it.
     */
    private fun run(request: PhoneRequest, allowed: () -> Boolean): JSONObject {
        val answer = CompletableDeferred<JSONObject>()
        val job = work.launch {
            answer.complete(runCatching { withTimeout(18_000) { action(request.body, allowed) } }
                .getOrElse { JSONObject().put("error", "Couldn’t complete that request. Try again.") })
        }
        answer.invokeOnCompletion { if (it != null) job.cancel() }
        val tab = (request.id + request.body.optString("tab").take(24)).takeIf { request.body.getString("op") == "search" }
        if (tab != null) searches.put(tab, answer)?.cancel()
        return try {
            runBlocking { withTimeout(20_000) { answer.await() } }
        } catch (_: Exception) {
            JSONObject().put("stale", true)
        } finally {
            if (tab != null) searches.remove(tab, answer)
        }
    }

    private fun exchange(text: String): String? {
        val request = vault.receive(text) ?: return null
        val allowed = { !stopped && vault.allowed(request.id) }
        val result = when (request.body.getString("op")) {
            "pair" -> {
                val used = code
                main.post {
                    if (!stopped) {
                        paired = devices
                        if (panel && used == code && used?.substringAfter('#')?.substringBefore('.') == request.id) {
                            code = null
                            connected = paired.firstOrNull { it.id == request.id }?.name
                        }
                    }
                }
                JSONObject().put("ok", true)
            }
            else -> if (ctx.getSystemService(PowerManager::class.java)?.isInteractive == false) {
                JSONObject().put("asleep", true)
            } else if (request.body.getString("op") == "hello") {
                JSONObject().put("ok", true)
            } else run(request, allowed)
        }
        if (!allowed()) return null
        return request.reply(result).toString()
    }
}
