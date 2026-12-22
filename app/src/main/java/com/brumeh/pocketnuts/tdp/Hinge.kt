package com.brumeh.pocketnuts.tdp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.brumeh.pocketnuts.BuildConfig
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.R

/**
 * The API for Pocket Hinge, the Pocket DS app that owns the bottom screen. Pure, so it can be
 * checked without a device; [HingeProvider] only checks the caller and converts.
 *
 * Columns are only ever added, never renamed or repurposed; the first one is [API]. Null = no data.
 * Units: `watts`, `power_limit_w` W; temperatures °C; clocks MHz; `fps`, `low1` frames per second;
 * `ts` epoch ms of the sample; `age_ms` ms since it. `limit`: what the overlay marks, "system" (the
 * system's mode or heat holds the game back), "reach" (the FPS target is out of reach) or "".
 */
object HingeApi {
    const val API = 1

    /** Pocket Hinge's packages; the debug one is signed with the same development key as Nuts' debug build. */
    val PACKAGES = listOf("com.brumeh.pockethinge", "com.brumeh.pockethinge.debug")

    /** The keys `call("set")` takes: the same as [Automation]'s, without the token. */
    val SET_KEYS = setOf("control", "overlay", "profile", "fps", "mode", "fan")

    fun mode(style: AutoStyle) = when (style) {
        AutoStyle.CONSERVATIVE -> "smooth"
        AutoStyle.MODERATE -> "balanced"
        AutoStyle.AGGRESSIVE -> "aggressive"
    }

    /** `{"0":1800,"4":2400}`: cpufreq policy id → MHz; the ids differ between models. */
    private fun json(m: Map<Int, Int>) = m.entries.sortedBy { it.key }.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }

    /**
     * The `/live` row. [alive]: Nuts' service runs; [now] epoch ms; [refreshHeldHz]: the screen rate
     * Pocket Nuts holds, from disk (null none, 0 held at an unknown rate).
     */
    fun live(r: TdpRuntime, s: TdpSettings, alive: Boolean, now: Long, versionCode: Int, refreshHeldHz: Int? = null): List<Pair<String, Any?>> {
        val t = r.live
        val caps = s.capsFor(r.activeProfile)
        val at = r.at.takeIf { it > 0 }
        fun flag(b: Boolean) = if (b) 1 else 0
        return listOf(
            "api" to API,
            "nuts_version_code" to versionCode,
            "ts" to at,
            "age_ms" to at?.let { now - it },
            "running" to flag(alive),
            "game" to r.foreground,
            "profile" to (r.activeProfile ?: ""),
            "overlay" to s.overlayFor(r.activeProfile).name.lowercase(),
            "control" to flag(s.enabled),
            "auto_on" to flag(r.autoFps != null),
            "fps_target" to (caps.autoFps ?: 0),
            "mode" to mode(caps.autoStyle),
            "action" to r.autoAction?.name?.lowercase(),
            "power_limit_w" to r.powerLimit,
            "fps" to r.fps,
            "low1" to r.low1,
            "late" to r.late,
            "watts" to t?.watts,
            "temp_max" to listOfNotNull(t?.cpuTemp, t?.gpuTemp, t?.skinTemp).maxOrNull(),
            "cpu_temp" to t?.cpuTemp,
            "gpu_temp" to t?.gpuTemp,
            "skin_temp" to t?.skinTemp,
            "fan_rpm" to t?.fanRpm,
            "fan" to caps.fan.name.lowercase(),
            "hot" to t?.let { flag(it.hot) },
            "gpu_mhz" to t?.gpuMhz,
            "gpu_cap_mhz" to t?.gpuCapMhz,
            "gpu_busy" to t?.gpuBusy,
            "cpu_mhz_json" to t?.let { json(it.cpuMhz) },
            "cpu_cap_mhz_json" to t?.let { json(it.cpuCapMhz) },
            "limit" to when (ReadoutModel.warn(r)) {
                OvWarn.SYSTEM -> "system"
                OvWarn.REACH -> "reach"
                null -> ""
            },
            // Appended: columns are read by name, older ones keep their place. While set, Hinge neither sets nor undoes the rate.
            "refresh_held_hz" to refreshHeldHz,
        )
    }

    val PROFILE_COLUMNS = listOf("key", "label", "fps_target", "mode", "fan")

    /** The `/profiles` rows: the default first (key ""), then each game; [label] names a key. */
    fun profiles(s: TdpSettings, label: (String) -> String): List<List<Any?>> =
        (listOf("" to s.default) + s.games.toList().sortedBy { it.first }).map { (key, c) ->
            listOf(key, label(key), c.autoFps ?: 0, mode(c.autoStyle), c.fan.name.lowercase())
        }

    data class Reply(val ok: Boolean, val error: String? = null)

    const val OVERLAY_NOT_ALLOWED = "overlay_not_allowed"

    /**
     * `call("set")`: [extras] as sent. Unlike the broadcast, a value that does not parse is an error
     * and nothing is applied, so Hinge never believes a change it did not make.
     */
    fun command(extras: Map<String, String?>): Pair<AutomationCommand?, String?> {
        extras.keys.firstOrNull { it !in SET_KEYS }?.let { return null to "unknown key: $it" }
        if (extras.isEmpty()) return null to "nothing to set"
        val c = Automation.parse(extras::get)
        val parsed = mapOf("control" to c.control, "overlay" to c.overlay, "profile" to c.profile, "fps" to c.fps, "mode" to c.style, "fan" to c.fan)
        extras.keys.firstOrNull { parsed[it] == null }?.let { return null to "bad value for $it: ${extras[it]}" }
        // A profile only says which one fps, mode or fan change: alone it would change nothing.
        if (extras.keys == setOf("profile")) return null to "profile needs fps, mode or fan"
        return c to null
    }

    /**
     * What the provider's `call()` does. [enforce] throws a SecurityException when the caller lacks the
     * permission: the framework checks it for `query()` but not for `call()`, so it runs first, always,
     * even before the caller's [extras] are read. An overlay other than off needs Android's "display
     * over other apps" ([overlayAllowed]): without it nothing would draw, so the whole set is refused
     * with `overlay_not_allowed` and nothing applied.
     */
    fun call(
        method: String,
        extras: () -> Map<String, String?>,
        enforce: () -> Unit,
        apply: (AutomationCommand) -> Unit,
        watch: () -> Unit,
        overlayAllowed: () -> Boolean = { false },
    ): Reply {
        enforce()
        // Anything else that fails is an answer to the caller, not a crash on a binder thread.
        return try {
            when (method) {
                "set" -> command(extras()).let { (c, error) ->
                    when {
                        c == null -> Reply(false, error)
                        c.overlay != null && c.overlay != OverlayMode.OFF && !overlayAllowed() -> Reply(false, OVERLAY_NOT_ALLOWED)
                        else -> Reply(true).also { apply(c) }
                    }
                }
                "watch" -> Reply(true).also { watch() }
                else -> Reply(false, "unknown method: $method")
            }
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            Reply(false, "failed: ${e.javaClass.simpleName}")
        }
    }

    fun installed(pm: PackageManager) = PACKAGES.any { runCatching { pm.getPackageInfo(it, 0) }.isSuccess }
}

/** Hinge shows Nuts' numbers: while it asks, the 2 s loop keeps measuring, like the DS live screen. */
class HingeWatch {
    @Volatile private var until = 0L

    fun watch(now: Long) {
        until = now + TTL_MS
    }

    fun active(now: Long) = now < until

    companion object {
        /** Hinge asks about every 5 s while its live view is on screen. */
        const val TTL_MS = 15_000L

        /** The process's one watch, read by [TdpService]; elapsed-realtime ms. */
        val shared = HingeWatch()

        fun active() = shared.active(SystemClock.elapsedRealtime())
    }
}

/**
 * `content://<package>.hinge/live` and `/profiles`, and `call("set" | "watch")`, for apps holding
 * `<package>.permission.HINGE` (signature|knownSigner: only Pocket Hinge's certificate). See [HingeApi].
 */
class HingeProvider : ContentProvider() {
    private val permission get() = context!!.packageName + ".permission.HINGE"

    private fun enforce() = context!!.enforceCallingPermission(permission, "Pocket Hinge only")

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        enforce()
        return try {
            rows(uri)
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "query failed", e)
            null
        }
    }

    private fun rows(uri: Uri): Cursor? {
        val app = context!!.applicationContext as PocketNutsApp
        val s = app.tdp.settings.value
        return when (uri.lastPathSegment) {
            "live" -> {
                val row = HingeApi.live(app.tdp.runtime.value, s, TdpService.alive, System.currentTimeMillis(), BuildConfig.VERSION_CODE, app.tdp.refreshHeldHz())
                MatrixCursor(row.map { it.first }.toTypedArray(), 1).apply { addRow(row.map { it.second }) }
            }
            "profiles" -> {
                val default = app.getString(R.string.tdp_default)
                val titles = app.tdp.pcGames.value
                MatrixCursor(HingeApi.PROFILE_COLUMNS.toTypedArray()).apply {
                    HingeApi.profiles(s) { key -> if (key.isEmpty()) default else PcGames.label(app.packageManager, key, titles) }.forEach(::addRow)
                }
            }
            else -> null
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context!!
        val sent = { extras?.keySet().orEmpty().associateWith { extras?.get(it)?.toString() } }
        val reply = HingeApi.call(method, sent, ::enforce, apply = { Automation.run(ctx, it) }, watch = {
            HingeWatch.shared.watch(SystemClock.elapsedRealtime())
            if (!TdpService.alive) runCatching { TdpService.start(ctx) }.onFailure { Log.w(TAG, "service not started from the background", it) }
        }, overlayAllowed = { android.provider.Settings.canDrawOverlays(ctx) })
        return Bundle().apply {
            putBoolean("ok", reply.ok)
            reply.error?.let { putString("error", it) }
            putInt("api", HingeApi.API)
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    private companion object {
        const val TAG = "PocketNutsHinge"
    }
}

/** Opens Pocket Hinge, if installed, on the top screen (display 0), where its own screens are. */
fun openHinge(context: Context) {
    val pm = context.packageManager
    val top = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(0).toBundle()
    HingeApi.PACKAGES.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }?.let { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), top) }
}
