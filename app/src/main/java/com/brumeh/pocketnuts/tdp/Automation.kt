package com.brumeh.pocketnuts.tdp

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.backup.SettingsBackup

/**
 * One change asked by another app (Tasker, a frontend such as ES-DE or Daijisho). Null fields are
 * left as they are. [profile] null = the default profile; a profile not there yet starts from it.
 */
data class AutomationCommand(
    val control: Boolean? = null,
    val overlay: OverlayMode? = null,
    val profile: String? = null,
    /** AutoTDP target; 0 turns AutoTDP off for the profile. */
    val fps: Int? = null,
    val style: AutoStyle? = null,
    val fan: FanMode? = null,
)

/**
 * Settings changes from other apps, through the broadcast [ACTION] or the activity of the same
 * action (frontends launch activities). Off until the user turns it on, and every command must
 * carry the token shown in the app: Android does not tell a receiver who sent a broadcast before
 * Android 14, so the token is what keeps any installed app from changing clocks.
 */
object Automation {
    const val ACTION = "com.brumeh.pocketnuts.action.SET"

    private const val TAG = "PocketNutsAuto"

    fun parse(get: (String) -> String?): AutomationCommand = AutomationCommand(
        control = get("control")?.toBooleanStrictOrNull(),
        overlay = get("overlay")?.let { v -> OverlayMode.entries.firstOrNull { it.name.equals(v, true) } },
        profile = get("profile")?.takeIf(SettingsBackup::isValidKey),
        fps = get("fps")?.toIntOrNull()?.takeIf { it == 0 || it in 20..240 },
        style = when (get("mode")?.lowercase()) {
            "smooth" -> AutoStyle.CONSERVATIVE
            "balanced" -> AutoStyle.MODERATE
            "aggressive" -> AutoStyle.AGGRESSIVE
            else -> null
        },
        fan = get("fan")?.let { v -> FanMode.entries.firstOrNull { it.name.equals(v, true) } },
    )

    fun apply(s: TdpSettings, c: AutomationCommand): TdpSettings {
        var next = s
        c.control?.let { next = next.copy(enabled = it) }
        c.overlay?.let { next = next.copy(overlay = it) }
        if (c.fps != null || c.style != null || c.fan != null) {
            val p = c.profile
            var caps = (if (p == null) next.default else next.games[p] ?: next.default)
            c.fps?.let { caps = caps.copy(autoFps = it.takeIf { f -> f > 0 }) }
            c.style?.let { caps = caps.copy(autoStyle = it) }
            c.fan?.let { caps = caps.copy(fan = it) }
            next = if (p == null) next.copy(default = caps) else next.copy(games = next.games + (p to caps))
        }
        return next
    }

    /** Checks the token, then [run]s the command. */
    fun handle(context: Context, extras: Bundle?) {
        val token = (context.applicationContext as PocketNutsApp).tdp.automationToken
        if (token == null || extras?.getString("token") != token) {
            Log.w(TAG, "ignored: automation off or wrong token")
            return
        }
        run(context, parse { key -> extras.get(key)?.toString() })
    }

    /** Applies [cmd] and starts or stops the service to match. The caller has checked who sent it. */
    fun run(context: Context, cmd: AutomationCommand) {
        val repo = (context.applicationContext as PocketNutsApp).tdp
        val before = repo.settings.value
        repo.update { apply(it, cmd) }
        val after = repo.settings.value
        Log.i(TAG, "applied $cmd")
        runCatching {
            when {
                after.serviceNeeded -> TdpService.start(context)
                before.serviceNeeded -> TdpService.stop(context)
            }
        }.onFailure { Log.w(TAG, "service not started from the background", it) }
    }
}

class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Automation.ACTION) Automation.handle(context, intent.extras)
    }
}

/** The same command for apps that can only launch an activity; it shows nothing and closes. */
class AutomationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Automation.ACTION) Automation.handle(this, intent.extras)
        finish()
    }
}
