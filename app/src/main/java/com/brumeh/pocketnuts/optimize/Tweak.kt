package com.brumeh.pocketnuts.optimize

/**
 * One reversible system change. A tweak knows how to read its current value (one line), whether
 * that value means "applied", how to apply it, and how to undo it back to the value it had before
 * the first apply (the snapshot). Without a snapshot, undo falls back to the stock default.
 *
 * Read commands may use `$I` (packages installed for user 0) and `$D` (disabled packages), which
 * the status script defines once.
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
 * Developer option "Disable HW overlays" = SurfaceFlinger transaction 1008, the part of
 * screen_refresh_fix.sh that reduces ghosting on the Pocket Air Mini (confirmed by Bruno with
 * Arkista's Ring on NES). Lost on reboot.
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
 * shade wakes them; SurfaceFlinger's own debug codes (1004, 1005, 1008) did not (S2, Android 14,
 * 29/11/2026). Same kick as AutoKick (YesItsKira). A root loop in the background, so it works with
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

/** `pm disable-user`; undo re-enables. */
data class DisableAppTweak(override val pkg: String) : Tweak {
    override val key = "disable:$pkg"
    override fun readCmd() = "echo \"\$D\" | grep -cx package:$pkg"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() = "pm disable-user --user 0 $pkg"
    override fun undoCmd(snapshot: String?) = "pm enable --user 0 $pkg"
}
