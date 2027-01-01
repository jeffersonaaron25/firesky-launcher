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

/**
 * Turns the screen on, as a press on the remote would. FireSky sees it as any other wake and comes up.
 * The lock is only held long enough to do that: after it, the TV sleeps by its own rules again.
 */
@Suppress("DEPRECATION") // The only kind of lock that can turn a screen on.
internal fun wakeTv(ctx: Context): Boolean = runCatching {
    val power = ctx.getSystemService(PowerManager::class.java)
    if (!power.isInteractive) power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "FireSky:phone").acquire(3_000)
    true
}.getOrDefault(false)

/** Two missed hellos from an open page, and it's been closed. */
private const val QUIET_MS = 30_000L

internal class PhoneHub(
    private val ctx: Context,
    private val address: () -> InetAddress? = ::homeAddress,
    private val fixedPort: Int = 48116,
    private val wake: () -> Boolean = { wakeTv(ctx) },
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
    /** The phone with FireSky's page open now, by name. A page that's on screen is heard from every 15 seconds. */
    var using by mutableStateOf<String?>(null)
        private set
    private var usingId: String? = null
    private val quiet = Runnable { using = null; usingId = null }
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
        if (usingId == id) { main.removeCallbacks(quiet); quiet.run() }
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
        main.removeCallbacks(quiet)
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

    private fun heard(id: String) {
        main.post {
            val name = paired.firstOrNull { it.id == id }?.name
            if (stopped || name == null) return@post
            usingId = id
            using = name
            main.removeCallbacks(quiet)
            main.postDelayed(quiet, QUIET_MS)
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
            "wake" -> if (allowed() && wake()) JSONObject().put("ok", true)
                else JSONObject().put("error", "Couldn’t wake your TV. Turn it on with the remote.")
            else -> if (ctx.getSystemService(PowerManager::class.java)?.isInteractive == false) {
                JSONObject().put("asleep", true)
            } else {
                heard(request.id)
                if (request.body.getString("op") == "hello") JSONObject().put("ok", true) else run(request, allowed)
            }
        }
        if (!allowed()) return null
        return request.reply(result).toString()
    }
}
