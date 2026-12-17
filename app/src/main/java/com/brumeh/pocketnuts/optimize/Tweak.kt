package com.brumeh.pocketnuts.optimize

/**
 * One reversible system change. A tweak knows how to read its current value (one line), whether
 * that value means "applied", how to apply it, and how to undo it back to the value it had before
 * the first apply (the snapshot). Without a snapshot, undo falls back to the stock default.
 *
 * Read commands may use `$I` (packages installed for user 0), `$U` (also those uninstalled for the
 * user) and `$D` (disabled packages), which the status script defines once.
 */
sealed interface Tweak {
    /** Unique and stable: used as the snapshot key. */
    val key: String

    /** Package the tweak acts on; when not installed for user 0 the tweak does not apply. */
    val pkg: String? get() = null

    /** Android versions (SDK_INT) where the tweak exists; outside it the tweak does not apply. */
    val sdk: IntRange? get() = null

    fun readCmd(): String
    fun isApplied(value: String): Boolean

    /** The device reports a value that makes this tweak meaningless (left out of the status). */
    fun isNotApplicable(value: String): Boolean = false
    fun applyCmd(): String
    fun undoCmd(snapshot: String?): String
}

const val ABSENT = "__ABSENT__"

/** Shell single-quoting. */
fun sq(s: String): String = "'" + s.replace("'", "'\\''") + "'"

/** `settings get` prints the literal `null` for a missing key. */
data class SettingTweak(
    val namespace: String,
    val name: String,
    val value: String,
    override val sdk: IntRange? = null,
    override val pkg: String? = null,
    /** Written back on undo when the key was missing; null deletes it. */
    val unsetValue: String? = null,
) : Tweak {
    override val key = "setting:$namespace:$name"
    override fun readCmd() = "settings get $namespace $name"
    override fun isApplied(value: String) = value == this.value
    override fun applyCmd() = "settings put $namespace $name ${sq(value)}"
    override fun undoCmd(snapshot: String?) = when {
        snapshot != null && snapshot != "null" -> "settings put $namespace $name ${sq(snapshot)}"
        unsetValue != null -> "settings put $namespace $name ${sq(unsetValue)}"
        else -> "settings delete $namespace $name"
    }
}

/**
 * AyaWindow looks for this setting each time it starts, about 20 s after a boot. While it is missing, as it
 * is stock, it resets the user's equalizer (switch and bands) and starts the effect; with it there, at 0, it
 * keeps both (Pocket ACE, Pocket Micro Classic). The equalizer's own settings are never written here.
 */
object AyaEqualizerTweak : Tweak {
    /**
     * AyaWindow versions that do that: seen on 1.5.58 and 1.5.66, which have the same equalizer code. Older ones
     * have none (1.5.26), newer ones are not offered the fix until tested.
     */
    private val VERSIONS = (58..66).map { "1.5.$it" }

    private val setting = SettingTweak("system", "ayaneo/setting/equalizer_enabled", "0")
    override val key = setting.key

    /** Absent, so not listed, only with the setting missing too: once on, an AyaWindow update cannot hide its undo. */
    override fun readCmd() = "v=\$(${setting.readCmd()}); if [ \"\$v\" != null ] || " +
        // The first one: an updated app also lists the version in the system image.
        "dumpsys package com.ayaneo.gamewindow | grep -m1 versionName= | grep -qxE ' *versionName=(${VERSIONS.joinToString("|") { it.replace(".", "\\.") }})'; " +
        "then echo \"\$v\"; else echo $ABSENT; fi"
    override fun isApplied(value: String) = setting.isApplied(value)
    override fun applyCmd() = setting.applyCmd()
    override fun undoCmd(snapshot: String?) = setting.undoCmd(snapshot)
}

/** `device_config get` prints `null` for a missing flag. */
data class DeviceConfigTweak(
    val namespace: String,
    val name: String,
    val value: String,
    override val sdk: IntRange? = null,
) : Tweak {
    override val key = "device_config:$namespace:$name"
    override fun readCmd() = "device_config get $namespace $name"
    override fun isApplied(value: String) = value == this.value
    override fun applyCmd() = "device_config put $namespace $name ${sq(value)}"
    override fun undoCmd(snapshot: String?) =
        if (snapshot == null || snapshot == "null") "device_config delete $namespace $name"
        else "device_config put $namespace $name ${sq(snapshot)}"
}

/** Runtime property: lost on reboot, so these items are re-applied at boot. */
data class PropTweak(val name: String, val value: String) : Tweak {
    override val key = "prop:$name"
    override fun readCmd() = "getprop $name"
    override fun isApplied(value: String) = value == this.value
    override fun applyCmd() = "setprop $name ${sq(value)}"
    override fun undoCmd(snapshot: String?) = "setprop $name ${sq(snapshot.orEmpty())}"
}

data class AppOpTweak(override val pkg: String, val op: String, val mode: String) : Tweak {
    override val key = "appop:$pkg:$op"
    override fun readCmd() = "cmd appops get $pkg $op 2>&1 | head -1"
    override fun isApplied(value: String) = parseMode(value) == mode
    override fun applyCmd() = "cmd appops set $pkg $op $mode"
    override fun undoCmd(snapshot: String?) =
        "cmd appops set $pkg $op ${snapshot?.let(::parseMode)?.takeIf { it in MODES } ?: "default"}"

    companion object {
        private val MODES = setOf("allow", "ignore", "deny", "default", "foreground")

        /** `RUN_IN_BACKGROUND: ignore; time=+1d ago` → `ignore`; `No operations.` → `default`. */
        fun parseMode(line: String): String? {
            val l = line.trim()
            if (l.startsWith("No operations")) return "default"
            val i = l.indexOf(": ")
            if (i < 0) return null
            // "Error: No UID for …" also has ": ", so only accept real modes.
            return l.substring(i + 2).substringBefore(';').trim().takeIf { it in MODES }
        }
    }
}

data class StandbyBucketTweak(override val pkg: String, val bucket: String = "restricted") : Tweak {
    override val key = "bucket:$pkg"
    override fun readCmd() = "am get-standby-bucket $pkg 2>&1 | head -1"
    override fun isApplied(value: String) = value.trim() == BUCKETS[bucket]

    /** "exempt" (5): the ROM exempts the app and ignores set-standby-bucket (GMS on the KPA). */
    override fun isNotApplicable(value: String) = value.trim() == BUCKETS["exempt"]
    override fun applyCmd() = "am set-standby-bucket $pkg $bucket"
    override fun undoCmd(snapshot: String?): String {
        val name = BUCKETS.entries.firstOrNull { it.value == snapshot?.trim() }?.key
            ?.takeIf { it != "exempt" && it != "never" } ?: "active"
        return "am set-standby-bucket $pkg $name"
    }

    companion object {
        /** Names accepted by `am set-standby-bucket` and the numbers `get-standby-bucket` prints. */
        val BUCKETS = mapOf(
            "exempt" to "5",
            "active" to "10",
            "working_set" to "20",
            "frequent" to "30",
            "rare" to "40",
            "restricted" to "45",
            "never" to "50",
        )
    }
}

/**
 * Makes [overlay] the only enabled overlay of its category (e.g. the navigation bar mode),
 * reinstalling it for user 0 first if a debloat removed it. Undo enables [undoOverlay] the same
 * way.
 *
 * Restoring an overlay package with install-existing brings it back disabled (seen on the KPA),
 * hence the explicit `enable-exclusive`.
 */
data class OverlayTweak(val overlay: String, val undoOverlay: String?) : Tweak {
    override val key = "overlay:$overlay"
    override fun readCmd() = "cmd overlay list | grep -c -E '^ *\\[x\\] ${overlay.replace(".", "\\.")}\$'"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() =
        "cmd package install-existing --user 0 $overlay >/dev/null 2>&1; " +
            "cmd overlay enable-exclusive --category $overlay"

    override fun undoCmd(snapshot: String?): String = when {
        undoOverlay != null ->
            "cmd package install-existing --user 0 $undoOverlay >/dev/null 2>&1; " +
                "cmd overlay enable-exclusive --category $undoOverlay"
        else -> "cmd overlay disable $overlay"
    }
}

/**
 * Developer option "Disable HW overlays" = SurfaceFlinger transaction 1008: reduces ghosting on
 * the Pocket Air Mini. Lost on reboot.
 *
 * Read without privileges: `dumpsys SurfaceFlinger` prints "h/w composer disabled" while the
 * option is on and "h/w composer enabled" otherwise (checked toggling it on the PAM; the per-layer
 * composition types did not change). Writing needs a permission the PAM denies to uid shell
 * ("Operation not permitted"), so the item falls back to a guided manual step.
 */
object DisableHwOverlaysTweak : Tweak {
    override val key = "sf:disable_hw_overlays"
    override fun readCmd() = "dumpsys SurfaceFlinger | grep -c 'h/w composer disabled'"

    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() = call(1)
    override fun undoCmd(snapshot: String?) = call(0)

    /** `service call` exits 0 even when refused, so the reply is checked. */
    private fun call(on: Int) =
        "r=\$(service call SurfaceFlinger 1008 i32 $on 2>&1); echo \"\$r\"; " +
            "case \"\$r\" in *Error*|*denied*) false;; esac"
}

/**
 * Pocket S2 Vsync fix. With vsync off, emulators stop at 0 FPS after a few minutes while
 * SurfaceFlinger reports no active layer (`layerHistory={… active=0}`). Blinking the notification
 * shade wakes them; SurfaceFlinger's own debug codes (1004, 1005, 1008) did not (S2, Android 14).
 * A root loop in the background, so it works with
 * clock control off; after a kick that changes nothing (a paused game) it waits for frames first.
 */
object VsyncKickTweak : Tweak {
    private const val SCRIPT = "/data/local/tmp/pocketnuts_vsync.sh"
    private const val PID = "/data/local/tmp/pocketnuts_vsync.pid"
    private const val EMULATORS = "dolphin|sx2|vita3k|azahar|rpcsx"

    private val loop = """
        echo ${'$'}${'$'} > $PID
        idle=0; kicked=0
        while :; do
          sleep 2
          if ! dumpsys activity activities | grep topResumedActivity | grep -qiE '$EMULATORS'; then idle=0; kicked=0; continue; fi
          if dumpsys SurfaceFlinger | grep -m1 -q 'layerHistory={size=[0-9]*, active=0}'; then idle=${'$'}((idle+1)); else idle=0; kicked=0; fi
          if [ ${'$'}idle -ge 2 ] && [ ${'$'}kicked = 0 ]; then
            cmd statusbar expand-notifications; sleep 0.2; cmd statusbar collapse
            idle=0; kicked=1
          fi
        done
    """.trimIndent()

    override val key = "vsync_kick"

    /** Running = the pid file points at our script (a stale pid may belong to another process). */
    private const val RUNNING = "p=\$(cat $PID 2>/dev/null); [ -n \"\$p\" ] && grep -q pocketnuts_vsync /proc/\$p/cmdline 2>/dev/null"

    override fun readCmd() = "$RUNNING && echo 1 || echo 0"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() =
        "${undoCmd(null)}\ncat > $SCRIPT <<'EOF'\n$loop\nEOF\nnohup sh $SCRIPT >/dev/null 2>&1 &"

    override fun undoCmd(snapshot: String?) = "$RUNNING && kill \$p; rm -f $SCRIPT $PID"
}

/**
 * Keeps the built-in controller connected for the first minutes of sleep (Pocket Micro / Micro
 * Classic). The ODM PhoneWindowManager cuts the USB host at screen off when the "Gamepad mode"
 * setting `yt_usb_switch_status` is 1, and the controller re-enumerates about 1.5 s after wake.
 * Writing the setting 0 then 1 makes its observer turn the host back on while the screen stays
 * off. Asleep with the controller kept, the Micro Classic drew about 128 mA instead of about 20,
 * so after [KEEP_S] the loop writes 0 (host off), and on wake writes 1 again.
 *
 * The loop waits on `screen_toggled` in the events log, so it costs nothing while idle. It only
 * acts when the setting is 1 at screen off (0 is the user's USB-C mode), and a marker file records
 * its own 0 so that undo and a restart give the controller back.
 */
object ControllerSleepTweak : Tweak {
    private const val SCRIPT = "/data/local/tmp/pocketnuts_ctrl.sh"
    private const val PID = "/data/local/tmp/pocketnuts_ctrl.pid"
    private const val DROPPED = "/data/local/tmp/pocketnuts_ctrl.dropped"
    private const val KEY = "yt_usb_switch_status"

    // shortcut: read -t and sleep stop while suspended, so the drop lands up to a few minutes late
    // (the device wakes every 2-4 min); an AlarmManager wake-up in the app would make it exact.
    const val KEEP_S = 600

    private const val RESTORE = "[ -e $DROPPED ] && settings put system $KEY 1; rm -f $DROPPED"

    private val loop = """
        echo ${'$'}${'$'} > $PID
        $RESTORE
        kept=0; since=0
        logcat -b events -v brief -T 1 -s screen_toggled:I 2>/dev/null | while :; do
          read -t 60 -r line; rc=${'$'}?
          if [ ${'$'}rc = 0 ]; then
            case "${'$'}line" in
              *': 0')
                sleep 1
                if dumpsys power | grep -qE 'mWakefulness=(Asleep|Dozing)' && [ "${'$'}(settings get system $KEY)" = 1 ]; then
                  settings put system $KEY 0; sleep 1; settings put system $KEY 1
                  kept=1; since=${'$'}(date +%s)
                fi ;;
              *': 1') kept=0; $RESTORE ;;
            esac
          elif [ ${'$'}rc -le 128 ]; then
            $RESTORE; exit
          fi
          if [ ${'$'}kept = 1 ] && [ ${'$'}((${'$'}(date +%s) - since)) -ge $KEEP_S ]; then
            touch $DROPPED; settings put system $KEY 0; kept=0
          fi
        done
    """.trimIndent()

    override val key = "controller_sleep"

    private const val RUNNING = "p=\$(cat $PID 2>/dev/null); [ -n \"\$p\" ] && grep -q pocketnuts_ctrl /proc/\$p/cmdline 2>/dev/null"

    /** `na` when the firmware has no Gamepad mode setting. */
    override fun readCmd() =
        "if [ \"\$(settings get system $KEY)\" = null ]; then echo na; elif $RUNNING; then echo 1; else echo 0; fi"

    override fun isApplied(value: String) = value.trim() == "1"
    override fun isNotApplicable(value: String) = value.trim() == "na"

    /** setsid: the loop leads its own process group, so undo stops logcat and the reader too. */
    override fun applyCmd() =
        "${undoCmd(null)}\ncat > $SCRIPT <<'EOF'\n$loop\nEOF\nsetsid nohup sh $SCRIPT >/dev/null 2>&1 </dev/null &"

    override fun undoCmd(snapshot: String?) = "$RUNNING && kill -- -\$p; rm -f $SCRIPT $PID; $RESTORE"
}

/**
 * Uninstalls a package for user 0, for the vendor apps marked persistent: Android starts their process
 * at boot even when they are disabled (Pocket S: uceShimService as `.dataservices`, PasrManager as
 * `.pasr`), while one uninstalled for the user does not start at all. Read against `$U` (packages on the
 * device, also those uninstalled for the user), so the item stays listed once applied. Undo puts back
 * only what was installed before the first apply, so it never brings back an app Debloat removed.
 */
data class UninstallAppTweak(val app: String) : Tweak {
    override val key = "uninstall:$app"
    override fun readCmd() =
        "if echo \"\$U\" | grep -qx package:$app; then echo \"\$I\" | grep -cx package:$app; else echo $ABSENT; fi"
    override fun isApplied(value: String) = value.trim() == "0"
    // -k keeps the app's data, as Debloat does.
    override fun applyCmd() = "pm uninstall -k --user 0 $app"
    override fun undoCmd(snapshot: String?) =
        if (snapshot?.trim() == "1") "cmd package install-existing $app >/dev/null; pm enable --user 0 $app" else "true"
}

/** `pm disable-user`; undo re-enables. */
data class DisableAppTweak(override val pkg: String) : Tweak {
    override val key = "disable:$pkg"
    override fun readCmd() = "echo \"\$D\" | grep -cx package:$pkg"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() = "pm disable-user --user 0 $pkg"
    override fun undoCmd(snapshot: String?) = "pm enable --user 0 $pkg"
}
