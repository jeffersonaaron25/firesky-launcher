package com.firesky.launcher

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import kotlin.concurrent.thread

/** What Fire TV has allowed FireSky, and whether it's working. Everything is fine until it has been looked at. */
data class TvCheck(
    val home: Boolean = true,
    /** The permission to read the TV's log, and whether the log really says anything. Newer Fire TVs can allow the first alone. */
    val logAllowed: Boolean = true, val log: Boolean = true,
    val usage: Boolean = true, val playback: Boolean = true, val typing: Boolean = true,
    val updates: Boolean = true, val online: Boolean = true,
    /** FireSky may put its own Home button service back. */
    val repair: Boolean = false,
    val name: String = "",
) {
    /** Without the service, the log and typing have nothing to work with: that's one thing to put right, not three. */
    val toFix get() = listOf(home, usage, playback, updates, online).count { !it } + if (!home) 0 else listOf(logAllowed, typing).count { !it }
    val limited get() = home && logAllowed && !log

    companion object {
        fun of(c: Context): TvCheck {
            fun allowed(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            val home = Repair.working(c)
            return TvCheck(
                home = home,
                logAllowed = allowed(Manifest.permission.READ_LOGS),
                log = !home || HomeKey.hears,
                usage = Usage.granted(c),
                playback = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().contains("${c.packageName}/"),
                typing = !home || HomeKey.fills,
                updates = !BuildConfig.RELEASE || c.packageManager.canRequestPackageInstalls(),
                online = online(c),
                repair = Repair.allowed(c),
                name = "${Build.MODEL} · ${system()}",
            )
        }

        private fun online(c: Context): Boolean = runCatching {
            val m = c.getSystemService(ConnectivityManager::class.java)
            m.getNetworkCapabilities(m.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(true)

        /** "Fire OS 7.7.1.8 (PS7718/5826)" is what the TV calls itself. The build number in brackets is left out. */
        private fun system(): String = runCatching {
            @Suppress("PrivateApi")
            val name = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.build.version.name") as String
            name.substringBefore(" (").ifBlank { null }
        }.getOrNull() ?: "Android ${Build.VERSION.RELEASE}"
    }
}

/**
 * Puts FireSky's own Home button service back in Fire TV's list, where setup first put it. Fire TV
 * has no switch for this, so it needs a permission that setup gives once. Without it, a computer
 * has to do it again. Only FireSky's own entry is ever added or taken out.
 */
internal object Repair {
    private const val LIST = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    private const val GAP_MS = 700L

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun list(c: Context) = Settings.Secure.getString(c.contentResolver, LIST).orEmpty()

    /** [now] with this app's service in it once, at the end, or not at all. Everyone else's stay as they are. */
    internal fun with(now: String, mine: ComponentName, on: Boolean): String =
        (now.split(':').filter { it.isNotBlank() && it != "null" && ComponentName.unflattenFromString(it)?.packageName != mine.packageName } +
            listOfNotNull(mine.flattenToShortString().takeIf { on })).joinToString(":")

    fun working(c: Context) = list(c).split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }

    private fun put(c: Context, on: Boolean): Boolean = runCatching {
        Settings.Secure.putString(c.contentResolver, LIST, with(list(c), ComponentName(c, HomeKey::class.java), on)) &&
            (!on || Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1))
    }.getOrDefault(false)

    private fun notes(c: Context) = c.getSharedPreferences("repair", Context.MODE_PRIVATE)

    fun home(c: Context): Boolean = allowed(c) && put(c, true).also { if (it) notes(c).edit().remove("out").apply() }

    /**
     * After an update Fire TV goes on with the access the service started with, until the TV restarts.
     * Leaving the list and joining it again does the same in a second. Once for each version, and it's
     * written down first, so that being stopped halfway can't cost you the Home button.
     */
    fun rejoin(c: Context) {
        val app = c.applicationContext
        val p = notes(app)
        if (!allowed(app) || p.getInt("rejoined", 0) == BuildConfig.VERSION_CODE) return
        p.edit().putInt("rejoined", BuildConfig.VERSION_CODE).putBoolean("out", true).commit()
        HomeKey.note("taking up this version's access")
        thread(name = "rejoin") {
            put(app, false)
            Thread.sleep(GAP_MS)
            home(app)
        }
    }

    /** FireSky was stopped between leaving the list and joining it again. */
    fun finish(c: Context) { if (notes(c).getBoolean("out", false)) home(c) }

    /** What the service needs to be able to do, beyond what an older version asked for. */
    fun upToDate(info: AccessibilityServiceInfo?) =
        ((info?.capabilities ?: 0) and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
}

private const val COMPUTER = "Needs a computer once"

/** Check this TV: what FireSky needs, in plain words. OK puts right what can be put right from here. */
internal fun checkRows(s: HomeState, act: Actions): List<SettingRow> {
    val t = s.tv
    val guide = { s.guide = true }
    fun row(label: String, good: Boolean, on: String, off: String, hint: String, fix: (() -> Unit)?) =
        SettingRow(label, if (good) on else off, hint, mark = if (good) Mark.GOOD else Mark.LOOK, run = fix.takeIf { !good })
    return listOf(
        row(
            "Home button", t.home, "Opens FireSky", if (t.repair) "Press OK to restore it" else COMPUTER,
            when {
                t.home -> "Home and waking the TV come here."
                t.repair -> "Fire TV has stopped sending the Home button here. FireSky can put that back."
                else -> "Fire TV has stopped sending the Home button here. Running the setup again from a computer puts it back."
            },
            if (t.repair) act::repairHome else guide,
        ),
        if (t.limited) SettingRow(
            "Fast Home and consoles", "Limited on this TV",
            "This TV keeps its log to itself. Home still works, but Amazon's screen may show for a moment, a console that wakes the TV can be harder to spot, and Netflix's own Continue list is missing.",
            mark = Mark.LIMITED,
        ) else row(
            "Fast Home and consoles", t.logAllowed, "Working", COMPUTER,
            "FireSky reads the TV's log to come back at once, to leave a console on screen when it wakes the TV, and for Netflix's Continue list.", guide,
        ),
        row("Familiar apps", t.usage, "Working", COMPUTER, "Which apps you open, and when, so the one you usually want is first.", guide),
        row("Continue and music", t.playback, "Working", COMPUTER, "What's playing or paused, for Continue, the pause clock and music.", guide),
        if (t.home) row(
            "Typing from your phone", t.typing, "Working", "Restart the TV once",
            if (t.typing) "Fills the search box in apps that have a standard one." else "FireSky was updated, and Fire TV gives it the new access after a restart. Hold OK and Play/Pause together for five seconds to restart.", null,
        ) else SettingRow("Typing from your phone", "Needs the Home button", "This comes back with the Home button.", mark = Mark.LIMITED),
        row(
            "Updates", t.updates, "Can be installed", "Press OK to allow", "Fire TV asks once whether FireSky may install its own updates.",
        ) { act.system(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) },
        row(
            "Internet", t.online, "Connected", "Offline · OK for Network",
            if (t.online) "For the weather, suggestions and updates." else "Your apps, inputs, saved titles and the sky all work without it. The weather and suggestions wait.",
        ) { act.system(Settings.ACTION_WIFI_SETTINGS) },
        SettingRow("This TV", t.name, "FireSky ${BuildConfig.VERSION_NAME}. Mention both if you report a problem."),
    )
}
