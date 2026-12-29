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

/**
 * Shell test: the loop [script] runs, as its pid file [pidFile] says (a stale pid may belong to another
 * process). Leaves the pid in `$p`. cmdline separates the arguments with NULs, and toybox 0.8.6
 * (Android 13) `grep -F` stops at the first one, so each argument goes on its own line first.
 * Through `cat`: a process that exits while its cmdline is read makes the read fail (ESRCH), and
 * toybox `tr` reading that file itself retries it forever at full CPU; `cat` stops, `tr` sees EOF.
 */
internal fun loopRuns(script: String, pidFile: String, proc: String = "/proc") =
    "p=\$(cat $pidFile 2>/dev/null); [ -n \"\$p\" ] && cat $proc/\$p/cmdline 2>/dev/null | tr '\\0' '\\n' | grep -qxF $script"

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
 * the Pocket Air Mini and the Pocket S mini. Lost on reboot.
 *
 * Read without privileges: `dumpsys SurfaceFlinger` prints "h/w composer disabled" while the
 * option is on and "h/w composer enabled" otherwise (checked toggling it on the PAM; the per-layer
 * composition types did not change). Writing needs a permission uid shell does not have
 * ("Operation not permitted"): through root (xsu on the S mini) it applies, and is re-applied at
 * boot; with Shizuku only (PAM) the item falls back to a guided manual step.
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
 * Adreno's EGL driver (`eglSubDriverAndroid.so`) reads `vendor.debug.egl.swapinterval` when an app
 * starts: 0 stops OpenGL apps waiting for vsync on each frame. With [DisableHwOverlaysTweak] it gave
 * the least ghosting on the Pocket S mini. Not applicable without root (shell cannot set vendor.debug.*)
 * or where the driver does not read it. Unset by default: undo sets it back to empty.
 */
object EglSwapIntervalTweak : Tweak {
    private const val PROP = "vendor.debug.egl.swapinterval"
    private const val DRIVER = "/vendor/lib64/egl/eglSubDriverAndroid.so"
    private const val NA = "na"
    private val prop = PropTweak(PROP, "0")
    override val key = prop.key
    override fun readCmd() = "if [ \"\$(id -u)\" = 0 ] && grep -q $PROP $DRIVER 2>/dev/null; then getprop $PROP; else echo $NA; fi"
    override fun isApplied(value: String) = prop.isApplied(value)
    override fun isNotApplicable(value: String) = value.trim() == NA
    override fun applyCmd() = prop.applyCmd()
    override fun undoCmd(snapshot: String?) = prop.undoCmd(snapshot)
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

    private val running = loopRuns(SCRIPT, PID)

    override fun readCmd() = "$running && echo 1 || echo 0"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() =
        "${undoCmd(null)}\ncat > $SCRIPT <<'EOF'\n$loop\nEOF\nnohup sh $SCRIPT >/dev/null 2>&1 &"

    override fun undoCmd(snapshot: String?) = "$running && kill \$p; rm -f $SCRIPT $PID"
}

/**
 * Keeps the built-in controller connected for the first [KEEP_S] of sleep, so a short pause does not
 * end with it reconnecting. After that it goes off as usual: kept on, sleep drains several times more.
 *
 * A background loop waits on `screen_toggled` in the events log, so it costs nothing while idle. What
 * cuts the controller differs per model: each subclass gives the shell functions the loop calls.
 */
sealed class ControllerSleepLoop(final override val key: String, name: String) : Tweak {
    protected val script = "/data/local/tmp/$name.sh"
    protected val pid = "/data/local/tmp/$name.pid"
    private val running = loopRuns(script, pid)

    /** Seconds between looks at the clock while the controller is kept; counts only time awake. */
    protected abstract val tickS: String

    /**
     * Defines `slept` (keep the controller, set `kept` and `since`), `tick`, `drop` (time is up) and
     * `woke`. Runs before the loop.
     */
    protected abstract val functions: String

    /** Leaves everything as the system had it. Also runs without the script, after a dead loop. */
    protected abstract val restore: String

    /** Prints `na` or nothing. */
    protected abstract val notApplicable: String

    protected open val start get() = "setsid nohup sh $script >/dev/null 2>&1 </dev/null &"

    /** True: the loop also calls `requested` on `power_sleep_requested`, 0.3–0.4 s before the panel goes off. */
    protected open val early = false

    private val loop by lazy {
        val tags = if (early) "screen_toggled:I power_sleep_requested:I" else "screen_toggled:I"
        val requested = if (early) "\n              *power_sleep_requested*) requested ;;" else ""
        """
        $restore
        kept=0; since=0
        logcat -b events -v brief -T 1 -s $tags 2>/dev/null | while :; do
          if [ ${'$'}kept = 1 ]; then t=$tickS; else t=60; fi
          read -t ${'$'}t -r line; rc=${'$'}?
          if [ ${'$'}rc = 0 ]; then
            case "${'$'}line" in$requested
              *': 0') slept ;;
              *': 1') kept=0; woke ;;
            esac
          elif [ ${'$'}rc -le 128 ]; then
            $restore; exit
          fi
          [ ${'$'}kept = 1 ] || continue
          tick
          if [ ${'$'}((${'$'}{EPOCHREALTIME%.*} - since)) -ge $KEEP_S ]; then drop; kept=0; fi
        done
        """.trimIndent()
    }

    override fun readCmd() = "n=\$($notApplicable); if [ -n \"\$n\" ]; then echo na; elif $running; then echo 1; else echo 0; fi"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun isNotApplicable(value: String) = value.trim() == "na"

    /** setsid: the loop leads its own process group, so undo stops logcat and the reader too. */
    override fun applyCmd() = launch("$undo\ncat > $script <<'EOF'\necho \$\$ > $pid\n$functions\n$loop\nEOF\n$start")

    override fun undoCmd(snapshot: String?) = launch(undo)

    private val undo get() = "$running && kill -- -\$p; rm -f $script $pid; $restore"

    /** How apply and undo reach the shell. */
    protected open fun launch(commands: String) = commands

    companion object {
        // shortcut: read -t and sleep stop while suspended, so the drop waits for the device to wake on
        // its own, up to about 10 minutes late; an AlarmManager wake-up in the app would make it exact.
        const val KEEP_S = 600
    }
}

/**
 * Pocket Micro / Micro Classic. The ODM PhoneWindowManager cuts the USB host at screen off when the
 * "Gamepad mode" setting `yt_usb_switch_status` is 1, and the controller re-enumerates about 1.5 s
 * after wake. Writing the setting 0 then 1 makes its observer turn the host back on while the screen
 * stays off. Asleep with the controller kept, the Micro Classic drew about 128 mA instead of about 20.
 *
 * It only acts when the setting is 1 at screen off (0 is the user's USB-C mode), and a marker file
 * records its own 0 so that undo and a restart give the controller back.
 */
object ControllerSleepTweak : ControllerSleepLoop("controller_sleep", "pocketnuts_ctrl") {
    private const val DROPPED = "/data/local/tmp/pocketnuts_ctrl.dropped"
    private const val KEY = "yt_usb_switch_status"

    // ytsu gives euid 0 without capabilities, which cannot create or delete files in /data/local/tmp; a plain sh goes back to uid shell, which can.
    // TMPDIR, set inside it: a heredoc needs a temporary file, and there it would go to /data/local, closed to shell.
    override fun launch(commands: String) = "sh -c ${sq("TMPDIR=/data/local/tmp\n$commands")}"

    override val tickS = "60"
    override val restore = "[ -e $DROPPED ] && settings put system $KEY 1; rm -f $DROPPED"

    /** The firmware has no Gamepad mode setting. */
    override val notApplicable = "[ \"\$(settings get system $KEY)\" != null ] || echo na"

    override val functions = """
        slept() {
          sleep 1
          if dumpsys power | grep -qE 'mWakefulness=(Asleep|Dozing)' && [ "${'$'}(settings get system $KEY)" = 1 ]; then
            settings put system $KEY 0; sleep 1; settings put system $KEY 1
            kept=1; since=${'$'}{EPOCHREALTIME%.*}
          fi
        }
        tick() { :; }
        drop() { touch $DROPPED; settings put system $KEY 0; }
        woke() { $restore; }
    """.trimIndent()
}

/**
 * Pocket S2 Pro / Konkr Pocket FIT. The kernel's battery charger driver lowers the controller's 5 V pin
 * (`usb-handle-en5v`) when the panel goes off and raises it when the panel comes back, and has no
 * switch for it. Root can raise the pin again through sysfs; the driver keeps writing it, so once the
 * pin is given back (unexported) everything is stock again.
 *
 * A wrong pin could feed something else, so no number is written here: [resolve] finds it in the device
 * tree and accepts it only when every part agrees. It must also read 1 with the screen on, and it is
 * raised only after the driver itself lowered it.
 */
object ControllerPinTweak : ControllerSleepLoop("controller_sleep_pin", "pocketnuts_ctrl5v") {
    private const val DT = "/sys/firmware/devicetree/base"
    private const val GPIO = "/sys/class/gpio"

    /** "pin boot_id", plus "raised" once we wrote to it. A pin from another boot is not ours. */
    private const val HELD = "/data/local/tmp/pocketnuts_ctrl5v.held"
    private const val BOOT = "\$(cat /proc/sys/kernel/random/boot_id)"
    private const val ASLEEP = "dumpsys power | grep -qE 'mWakefulness=(Asleep|Dozing)'"

    /**
     * Defines `pin`, which prints the sysfs number or fails. The battery charger node's "default" and
     * "sleep" states must each list one `handle-en5v` node, high in the first and low in the second, for
     * the same single pin; its controller must be exactly one gpiochip (same device tree node).
     */
    internal fun resolve(dt: String = DT, gpio: String = GPIO) = """
        pin() (
          words() { od -An -v -tx4 "${'$'}1" | tr -s ' \n' ' '; }
          pins() { set -- "${'$'}1"/*/"${'$'}2"; [ ${'$'}# = 1 ] && [ -e "${'$'}1" ] && tr '\0' ' ' < "${'$'}{1%/*}/pins"; }
          b=${'$'}(find $dt/soc -maxdepth 2 -type d -name 'qcom,battery_charger')
          [ -d "${'$'}b" ] && [ "${'$'}(tr '\0' ' ' < "${'$'}b/pinctrl-names")" = 'default sleep ' ] || exit 1
          on=; off=
          for d in $dt/soc/pinctrl@*/*handle-en5v*; do
            h=${'$'}(words "${'$'}d/phandle"); [ -n "${'$'}h" ] || exit 1
            case "${'$'}(words "${'$'}b/pinctrl-0")" in (*"${'$'}h"*) [ -z "${'$'}on" ] || exit 1; on=${'$'}d ;; esac
            case "${'$'}(words "${'$'}b/pinctrl-1")" in (*"${'$'}h"*) [ -z "${'$'}off" ] || exit 1; off=${'$'}d ;; esac
          done
          [ -n "${'$'}on" ] && [ -n "${'$'}off" ] && [ "${'$'}{on%/*}" = "${'$'}{off%/*}" ] || exit 1
          n=${'$'}(pins "${'$'}on" output-high)
          [ "${'$'}n" = "${'$'}(pins "${'$'}off" output-low)" ] || exit 1
          case "${'$'}n" in (gpio*' ') n=${'$'}{n#gpio}; n=${'$'}{n% } ;; (*) exit 1 ;; esac
          case "${'$'}n" in (''|*[!0-9]*) exit 1 ;; esac
          h=${'$'}(words "${'$'}{on%/*}/phandle"); [ -n "${'$'}h" ] || exit 1
          c=
          for g in $gpio/gpiochip*; do
            [ "${'$'}(words "${'$'}g/device/of_node/phandle")" = "${'$'}h" ] || continue
            [ -z "${'$'}c" ] || exit 1; c=${'$'}g
          done
          [ -n "${'$'}c" ] || exit 1
          base=${'$'}(cat "${'$'}c/base")
          [ "${'$'}c" = "$gpio/gpiochip${'$'}base" ] && [ "${'$'}n" -lt "${'$'}(cat "${'$'}c/ngpio")" ] || exit 1
          echo ${'$'}((base + n))
        ) 2>/dev/null
    """.trimIndent()

    // Asleep, the S2 Pro wakes about every 10 minutes for half a second: a look has to fit in that. The
    // loop uses only shell builtins between looks, so this costs next to nothing.
    override val tickS = "0.2"

    /**
     * Writes only if we did before: low while asleep, high while awake, as the driver has it. Awake is
     * read again after the low, so a wake-up in between cannot leave the controller off.
     */
    override val restore = "n=; read -r n b w 2>/dev/null < $HELD; if [ -n \"\$n\" ] && [ \"\$b\" = \"$BOOT\" ] && [ -e $GPIO/gpio\$n ]; then " +
        "if [ -n \"\$w\" ]; then $ASLEEP && echo 0 > $GPIO/gpio\$n/value; $ASLEEP || echo 1 > $GPIO/gpio\$n/value; fi; " +
        "echo \$n > $GPIO/unexport; fi; rm -f $HELD"

    /** Not root, no pin that passes every check, or somebody else holds it. */
    override val notApplicable = resolve() + "\nn=\$(pin); " +
        "[ \"\$(id -u)\" = 0 ] && [ -n \"\$n\" ] && { [ ! -e $GPIO/gpio\$n ] || [ -e $HELD ]; } || echo na"

    /** A pin that does not read as expected starts nothing, and the switch says it failed. */
    override val start get() = "if sh $script check; then ${super.start} else rm -f $script $pid; false; fi"

    // The driver lowers the pin ~0.4 s after the sleep request; raised within a few ms the controller
    // stays (16 of 20 sleeps on the S2 Pro), from ~100 ms on it always restarts.
    override val early = true

    override val functions = resolve() + "\n" + """
        N=${'$'}(pin) || exit 1
        V=$GPIO/gpio${'$'}N/value
        give() { $restore; }
        reads() { v=; read -r v < ${'$'}V; [ "${'$'}v" = ${'$'}1 ]; }
        take() {
          [ ! -e $GPIO/gpio${'$'}N ] || return 1
          echo "${'$'}N $BOOT" > $HELD
          echo ${'$'}N > $GPIO/export
          [ "${'$'}(cat $GPIO/gpio${'$'}N/direction)" = out ] || { give; return 1; }
        }
        # The pin must be high with the screen on. Just after a wake the driver may still be raising it.
        check() {
          take || return 1
          i=0; until reads 1 || [ ${'$'}i = 30 ]; do sleep 0.1; i=${'$'}((i+1)); done
          reads 1; r=${'$'}?
          give; return ${'$'}r
        }
        # Sleep requested: polls without a pause for up to 2 s and raises the pin the moment the driver
        # lowers it. The pin first, the marker after: every millisecond counts here.
        requested() {
          [ ${'$'}ok = 1 ] && [ ${'$'}kept = 0 ] && take || return
          soon=1; raised=0; end=${'$'}((${'$'}{EPOCHREALTIME%.*} + 2))
          while [ ${'$'}{EPOCHREALTIME%.*} -lt ${'$'}end ]; do
            if reads 0; then echo 1 > ${'$'}V; echo "${'$'}N $BOOT raised" > $HELD; raised=1; break; fi
          done
          # Sleep called off before the panel went off: nothing to keep.
          [ ${'$'}raised = 1 ] || $ASLEEP || { give; soon=0; }
        }
        # The fallback when the early raise did not happen: wait for the driver's low, then tick raises.
        slept() {
          [ ${'$'}ok = 1 ] || return
          if [ ${'$'}soon = 1 ]; then soon=0; else take || return; raised=0; fi
          [ ${'$'}raised = 1 ] || { i=0; until reads 0 || [ ${'$'}i = 100 ]; do sleep 0.05; i=${'$'}((i+1)); done; }
          kept=1; since=${'$'}{EPOCHREALTIME%.*}
        }
        # Again on every look: the panel lighting up for a notification makes the driver cut it once more.
        tick() { if reads 0; then echo "${'$'}N $BOOT raised" > $HELD; echo 1 > ${'$'}V; raised=1; fi; }
        # Still held after this, so that a wake-up at the same moment is put right by woke. A pin the
        # driver never cut (always-on display) is left alone.
        drop() { if [ ${'$'}raised = 1 ] && $ASLEEP; then echo 0 > ${'$'}V; fi; }
        woke() { give; soon=0; raised=0; [ ${'$'}ok = 1 ] || { check && ok=1 || kill -- -${'$'}${'$'}; }; }
        if [ "${'$'}1" = check ]; then $ASLEEP || check; exit; fi
        give
        soon=0; raised=0
        ok=0; $ASLEEP || { check || exit; ok=1; }
    """.trimIndent()
}

/**
 * Uninstalls a package for user 0, for the vendor apps marked persistent: Android starts their process
 * at boot even when they are disabled (Pocket S: uceShimService as `.dataservices`, PasrManager as
 * `.pasr`), while one uninstalled for the user does not start at all. Read against `$U` (packages on the
 * device, also those uninstalled for the user), so the item stays listed once applied. Undo puts back
 * only what was installed before the first apply, so it never brings back an app Debloat removed.
 *
 * Not for an app whose app-range shared uid has another member still installed: Qualcomm's CNE shares
 * `com.qualcomm.qti.qtidataservices` and its process with the persistent cacert server, which kept
 * running CNE code after the uninstall; Settings then failed to look up CNE's package and the process
 * crashed in a loop until Android offered a factory reset (Pocket S mini). There the item is not
 * applicable while installed, and undo puts it back whoever removed it.
 * shortcut: the system shared uids (android.uid.phone: uceShimService, imsrcs, dpmserviceapp) are left
 * out, as those run in processes of their own and stayed uninstalled without a crash on the Pocket S,
 * S2 Pro, DMG and Vert; check the process instead if one of them ever shows the same crash.
 */
data class UninstallAppTweak(val app: String) : Tweak {
    override val key = "uninstall:$app"
    override fun readCmd() =
        "if echo \"\$U\" | grep -qx package:$app; then n=\$(echo \"\$I\" | grep -cx package:$app); " +
            "if [ \"\$n\" = 1 ] && ${shared("\$UU", "\$I")}; then echo $SHARED; else echo \$n; fi; else echo $ABSENT; fi"
    override fun isApplied(value: String) = value.trim() == "0"
    override fun isNotApplicable(value: String) = value.trim() == SHARED
    // -k keeps the app's data, as Debloat does. An app already gone for the user makes pm fail, but it is what was asked
    // for: done when the list, whole enough to have Android itself, is without it.
    override fun applyCmd() = "pm uninstall -k --user 0 $app || { l=\$(pm list packages --user 0) && " +
        "echo \"\$l\" | grep -qx package:android && ! echo \"\$l\" | grep -qx package:$app; }"
    override fun undoCmd(snapshot: String?) =
        if (snapshot?.trim() == "1") RESTORE.replace("@", app)
        else "I=\$(pm list packages --user 0); UU=\$(pm list packages -U -u --user 0); " +
            "if ${shared("\$UU", "\$I")}; then ${RESTORE.replace("@", app)}; fi"

    /**
     * Shell test: another package of [app]'s shared uid, an app uid, is installed. [all]: `pm list
     * packages -U -u --user 0`; [installed]: `pm list packages --user 0`.
     */
    private fun shared(all: String, installed: String) =
        "{ u=\$(echo \"$all\" | grep \"^package:$app uid:\" | sed 's/.* uid://'); [ \"\${u:-0}\" -ge 10000 ] && " +
            "echo \"$all\" | grep \" uid:\$u\\\$\" | sed 's/ uid:.*//' | grep -vx package:$app | " +
            "while read -r m; do echo \"$installed\" | grep -qx \"\$m\" && echo y; done | grep -q y; }"

    companion object {
        /** Read value while it shares its uid with an installed package: never uninstall it then. */
        const val SHARED = "shared"
        private const val RESTORE = "cmd package install-existing @ >/dev/null; pm enable --user 0 @"
    }
}

/**
 * Qualcomm's CNE. Where it shares its app uid and the persistent `.qtidataservices` process with the
 * CA certificate server (`vendor.qti.hardware.cacert.server`: Pocket S, S2 Pro, S mini) both go, with
 * full root only, and never with a kill: a persistent process killed while one member is still installed
 * is restarted at once and crashes in a loop on the member that is gone (Rescue Party on a Pocket S). A
 * plain uninstall leaves the process alive but idle (CNE is disabled first, so its receivers do not run),
 * and the reboot the item asks for retires it. The package manager writes the change about 10 s later and
 * a reboot before that reverts it, so apply and undo wait until it is on disk.
 * The server's only client is the GNSS assistance download (XTRA). Another persistent member installed in
 * the uid: refused (`vendor.qti.iwlan` is a member but not persistent). Without root on the pair: refused
 * as [UninstallAppTweak] does. No such partner: that tweak.
 *
 * Read with root on the pair: `pair <cne installed> <server installed> <cne disabled>`, applied only when
 * both are uninstalled, so a half state left by an early reboot reads not applied and applying again
 * finishes it the same way. Undo always installs CNE back (CNE out with the server in is the crash case),
 * the server when it was installed at the first apply (or without a snapshot), then CNE's previous
 * enabled or disabled-user state.
 */
object QtiDataServicesTweak : Tweak {
    const val CNE = "com.qualcomm.qti.cne"
    const val CACERT = "vendor.qti.hardware.cacert.server"
    private const val RESTRICTIONS = "/data/system/users/0/package-restrictions.xml"
    private val alone = UninstallAppTweak(CNE)
    override val key = alone.key

    /** uid 0 with capabilities: ytsu's euid 0 alone cannot read the restrictions file. */
    internal const val ROOT = "{ [ \"$(id -u)\" = 0 ] && ! grep -q '^CapEff:[[:space:]]*0*$' /proc/self/status; }"

    /** Shell test: the server is on the device with CNE's uid, left in `uk`. [all]: `pm list packages -U -u --user 0`. */
    private fun pair(all: String) =
        "{ uc=${'$'}(echo \"$all\" | grep \"^package:$CNE uid:\" | sed 's/.* uid://'); " +
            "uk=${'$'}(echo \"$all\" | grep \"^package:$CACERT uid:\" | sed 's/.* uid://'); [ -n \"${'$'}uk\" ] && [ \"${'$'}uc\" = \"${'$'}uk\" ]; }"

    /** Shell test, after [pair]: another member of the uid is installed and persistent. */
    private fun otherPersistent(all: String, installed: String) =
        "{ echo \"$all\" | grep \" uid:${'$'}uk${'$'}\" | sed 's/ uid:.*//' | grep -vx -e package:$CNE -e package:$CACERT | " +
            "while read -r m; do echo \"$installed\" | grep -qx \"${'$'}m\" && " +
            "dumpsys package ${'$'}{m#package:} | grep -q '^ *flags=.* PERSISTENT' && echo y; done | grep -q y; }"

    /**
     * Waits until user 0's restrictions file lists [gone] of the two as uninstalled (`inst="false"`) and,
     * when [cneDisabled] is set, CNE in that state, up to 20 s; without root it cannot read the file and
     * waits 15 s. `install-existing` writes at once, an enabled state about 10 s later.
     */
    private fun written(gone: String, cneDisabled: Boolean? = null): String {
        val cne = when (cneDisabled) {
            true -> " && echo \"${'$'}r\" | grep 'name=\"$CNE\"' | grep -q 'enabled=\"3\"'"
            false -> " && ! echo \"${'$'}r\" | grep 'name=\"$CNE\"' | grep -q 'enabled=\"[23]\"'"
            null -> ""
        }
        return "if $ROOT; then i=0; until [ ${'$'}i = 20 ] || { r=${'$'}({ abx2xml $RESTRICTIONS - 2>/dev/null || cat $RESTRICTIONS; } | " +
            "grep -E '<pkg name=\"($CNE|$CACERT)\"'); [ \"${'$'}(echo \"${'$'}r\" | grep -c 'inst=\"false\"')\" = $gone ]$cne; }; " +
            "do sleep 1; i=${'$'}((i+1)); done; [ ${'$'}i != 20 ]; else sleep 15; fi"
    }

    override fun readCmd() =
        "if echo \"${'$'}U\" | grep -qx package:$CNE && ${pair("${'$'}UU")}; then " +
            "c=${'$'}(echo \"${'$'}I\" | grep -cx package:$CNE); k=${'$'}(echo \"${'$'}I\" | grep -cx package:$CACERT); " +
            "d=${'$'}(echo \"${'$'}D\" | grep -cx package:$CNE); " +
            "if $ROOT && ! ${otherPersistent("${'$'}UU", "${'$'}I")}; then echo \"pair ${'$'}c ${'$'}k ${'$'}d\"; " +
            "elif [ \"${'$'}c\" = 1 ]; then echo ${UninstallAppTweak.SHARED}; else echo 0; fi; " +
            "else ${alone.readCmd()}; fi"

    override fun isApplied(value: String) = value.trim().let { it == "0" || it.startsWith("pair 0 0") }

    /** One of the two removed and not the other: a reboot now can crash-loop the device. */
    fun halfGone(value: String?): Boolean =
        value?.trim()?.split(' ')?.takeIf { it.firstOrNull() == "pair" && it.size >= 3 }?.let { (it[1] == "0") != (it[2] == "0") } == true
    override fun isNotApplicable(value: String) = alone.isNotApplicable(value)

    // A subshell: `exit` must not end a backend's own shell. No kill anywhere: see above.
    override fun applyCmd() =
        "UU=${'$'}(pm list packages -U -u --user 0); I=${'$'}(pm list packages --user 0); if ${pair("${'$'}UU")}; then ( " +
            "$ROOT || exit 1; ${otherPersistent("${'$'}UU", "${'$'}I")} && exit 1; " +
            "pm disable-user --user 0 $CNE >/dev/null 2>&1; pm uninstall -k --user 0 $CACERT >/dev/null 2>&1; " +
            "pm uninstall -k --user 0 $CNE >/dev/null 2>&1; ${written("2")} ); " +
            "else ${alone.applyCmd()}; fi"

    override fun undoCmd(snapshot: String?): String {
        val was = snapshot?.trim()?.split(' ')?.takeIf { it.firstOrNull() == "pair" }
        val server = was?.getOrNull(2) != "0"
        val disabled = was?.getOrNull(3) == "1"
        return "UU=${'$'}(pm list packages -U -u --user 0); if ${pair("${'$'}UU")}; then ( " +
            (if (server) "cmd package install-existing $CACERT >/dev/null; " else "") +
            "cmd package install-existing $CNE >/dev/null; " +
            (if (disabled) "pm disable-user" else "pm enable") + " --user 0 $CNE >/dev/null; " +
            "${written(if (server) "0" else "1", disabled)} ); else ${alone.undoCmd(snapshot)}; fi"
    }
}

/** `pm disable-user`; undo re-enables. */
data class DisableAppTweak(override val pkg: String) : Tweak {
    override val key = "disable:$pkg"
    override fun readCmd() = "echo \"\$D\" | grep -cx package:$pkg"
    override fun isApplied(value: String) = value.trim() == "1"
    override fun applyCmd() = "pm disable-user --user 0 $pkg"
    override fun undoCmd(snapshot: String?) = "pm enable --user 0 $pkg"
}
