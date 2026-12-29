package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.provider.Settings
import android.util.Base64
import androidx.core.content.edit
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import com.brumeh.pocketnuts.device.PresetSpec
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * CPU caps without root on the Pocket Air Mini and Konkr Pocket Advance. Their root service
 * (`custom_function` in system_server) only answers system apps, but AYANEO Home applies the current
 * mode of its file in `/sdcard/.aya` through it each time Home starts. So: write the caps into the
 * current mode, restart Home in the background (about 0.6 s, the game stays in front), and as soon as
 * the clocks show Home read it, put the user's own values back in the file. Nothing of ours stays in
 * the file, so a reboot or an uninstall leaves the user's mode as it was.
 *
 * Home is never restarted while it is in front (launcher, AYANEO Settings, AYASpace): the change waits.
 */
class AyaModeClocks(context: Context, private val shell: ShellManager, private val watchdog: Watchdog) {
    private val prefs = context.getSharedPreferences("aya_mode_clocks", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    /** Whether an earlier version restarted Home here: read before this one writes anything (see [repairButtonOnce]). */
    private val restartedBefore = restartedHome(prefs.all)

    /** One Home restart or repair at a time: no repair while caps change. They edit the accessibility list: hold it to do so too. */
    val lock = kotlinx.coroutines.sync.Mutex()

    /** cpu id → kHz Home was last made to apply; empty = the user's own mode. Reset by a reboot. */
    var applied: Map<Int, Int>
        get() = prefs.getString(KEY_APPLIED, null)
            ?.takeIf { prefs.getInt(KEY_BOOT, -1) == bootCount() }
            ?.let(AyaMode::decodeCaps)
            ?: emptyMap()
        private set(v) = prefs.edit {
            putString(KEY_APPLIED, AyaMode.encodeCaps(v))
            putInt(KEY_BOOT, bootCount())
        }

    private fun bootCount(): Int = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0)

    /**
     * Makes Home apply [caps] (cpu id → kHz; empty = the user's mode). Returns false when nothing was
     * done this time (Home in front, or the file could not be read) so the next cycle tries again.
     */
    suspend fun apply(caps: Map<Int, Int>, homeInFront: Boolean): Boolean = lock.withLock {
        // Our values left in the file by a process killed mid-change: back to the user's before anything reads it.
        if (!undoLocked { homeInFront }) return@withLock false
        // The pref outlives the process, and a watchdog may have handed the clocks back since (crash,
        // force-stop, update), or a Home start may have applied the user's values after ours: caps equal to
        // it count only if the clocks show them, checked every cycle until SETTLE_MS after the last restart.
        val again = capCheck.force(caps, applied, now()) { readMaxFreqs(caps.keys) }
        val ok = applyLocked(caps, homeInFront, force = again)
        capCheck.done(ok, now())
        syncWatchdog()
        ok
    }

    /** The app builds this in its onCreate: the process's start, near enough. */
    private val capCheck = CapCheck(now())

    private fun now() = android.os.SystemClock.elapsedRealtime()

    /** cpu → scaling_max_freq now, for the cpus listed; missing ones left out. */
    private suspend fun readMaxFreqs(cpus: Set<Int>): Map<Int, Int> {
        val files = cpus.joinToString(" ") { "/sys/devices/system/cpu/cpu$it/cpufreq/scaling_max_freq" }
        val r = runCatching { shell.exec(Privilege.SHELL, "grep -H . $files 2>/dev/null; true") }.getOrNull() ?: return emptyMap()
        return r.output.lineSequence().mapNotNull { line ->
            val cpu = Regex("""/cpu(\d+)/cpufreq/scaling_max_freq:(\d+)""").find(line) ?: return@mapNotNull null
            cpu.groupValues[1].toInt() to cpu.groupValues[2].toInt()
        }.toMap()
    }

    private suspend fun applyLocked(caps: Map<Int, Int>, homeInFront: Boolean, force: Boolean = false): Boolean {
        if (caps == applied && !force) return true
        if (homeInFront) return false
        if (caps.isEmpty()) {
            if (!restartHome(RESTART_HOME)) return false
            applied = emptyMap()
            return true
        }
        val (path, text) = read() ?: return false
        val edit = AyaMode.withCaps(text, caps) ?: return false
        // What undoes the write, noted before it: here for the next start, and on the device (the file as it
        // was) for the restart script, its trap and the watchdog, which run on if this process is killed.
        prefs.edit(commit = true) { putString(KEY_UNDO, Undo(edit.mode, caps, edit.original, edit.wrote).encode()) }
        syncWatchdog()
        if (!shell.exec(Privilege.SHELL, noteAndWrite(path, edit.text)).ok) return false
        // Home reads the file while it starts: wait until the clocks show it, then put the file back.
        // Worst case: ~10-15 s for the accessibility checks when everything goes wrong, ~1 s for the force-stop
        // and start, then 8 s of sleeps (plus the clock reads) for the clocks: under 30 s.
        restartHome(capsRestart(AyaMode.clockCheck(edit.wrote), readable = AyaMode.clocksReadable(edit.wrote)), timeoutMs = 30_000)
        applied = caps
        capCheck.wrote(caps)
        // Where Home rewrote the file so the copy no longer matches: the user's values put back one by one.
        undoLocked { true }
        return true
    }

    /**
     * Finishes an undo [apply] noted and did not get to (killed after the write): the user's values back
     * where the file still holds ours ([AyaMode.restore]), read again, and if Home already applied ours
     * while they are not what is wanted ([applied]), Home started again once (not while [homeInFront]).
     * True when no note is left; false keeps it for the next chance (no access, unreadable file, Home in
     * front) and holds up any apply until then.
     */
    private suspend fun undoLocked(homeInFront: suspend () -> Boolean): Boolean {
        val note = Undo.decode(prefs.getString(KEY_UNDO, null)) ?: return true
        val edit = note.edit()
        // The device copy first: it also mends a file left empty by a kill during its own put-back.
        runCatching { shell.exec(Privilege.SHELL, UNDO) }
        val file = read()
        when (val step = undoStep(file?.second, edit)) {
            Undo.Step.KEEP -> return false
            Undo.Step.CLEAN -> {}
            else -> if (!write(file!!.first, step.back!!) || undoStep(read()?.second, edit) != Undo.Step.CLEAN) return false
        }
        if (note.caps != applied && homeHolds(edit, readMaxFreqs(edit.wrote.keys))) {
            if (homeInFront() || !restartHome(RELEASE)) return false
            applied = emptyMap()
        }
        prefs.edit(commit = true) { remove(KEY_UNDO) }
        runCatching { shell.exec(Privilege.SHELL, "rm -rf $NOTE_DIR") }
        syncWatchdog()
        return true
    }

    /** A note left by a killed process: finished at the start, with any access and with Clock control off too. */
    private suspend fun recover() {
        if (prefs.getString(KEY_UNDO, null) == null) return
        watchdog.settle()
        lock.withLock { undoLocked { homeInFrontNow() } }
    }

    /** Unknown counts as in front: Home is then restarted later, never over it. */
    private suspend fun homeInFrontNow(): Boolean =
        runCatching { shell.exec(Privilege.SHELL, "dumpsys activity activities 2>/dev/null | grep ResumedActivity | head -3") }.getOrNull()
            ?.takeIf { it.ok && "ResumedActivity" in it.output }?.let { "$HOME/" in it.output } ?: true

    /** The watchdog's part: put the file back if it still holds ours, then Home started again reads the user's mode. */
    private suspend fun syncWatchdog() {
        runCatching { watchdog.set("aya_mode", Privilege.SHELL, releaseScript()) }
    }

    /**
     * [script] (a Home restart) with Home's accessibility entries noted first: the script puts them back
     * itself, even when stopped by a signal, but not when killed with this process; then the next start
     * does ([resumeRestart]). A note left by an earlier restart that did not finish is kept.
     */
    private suspend fun restartHome(script: String, timeoutMs: Long = com.brumeh.pocketnuts.shell.PrivilegedShell.DEFAULT_TIMEOUT_MS): Boolean {
        val home = homeEntries(runCatching { Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull())
        // A note an earlier restart left: its entries go back with this one too (the list may already lack
        // them), and only resumeRestart clears it.
        val pending = homeEntries(prefs.getString(KEY_RESTARTING, null))
        val noted = (pending + home).distinct()
        if (noted.isNotEmpty()) prefs.edit(commit = true) { putString(KEY_RESTARTING, noted.joinToString(":")) }
        val ok = shell.exec(Privilege.SHELL, "NOTED='${pending.joinToString(":")}'\n$script", timeoutMs).ok
        capCheck.restarted(now())
        if (ok && pending.isEmpty() && home.isNotEmpty()) prefs.edit { remove(KEY_RESTARTING) }
        return ok
    }

    /**
     * Home's entries a restart took out and did not get to put back (the process was killed then): back in.
     * Done once they still hold past [SETTLE_MS]: Android's own removal for that restart's force-stop can
     * come after the first put-back.
     */
    private suspend fun resumeRestart() {
        val pending = homeEntries(prefs.getString(KEY_RESTARTING, null)).ifEmpty { return }
        val run: suspend () -> Boolean = {
            lock.withLock { runCatching { shell.exec(Privilege.SHELL, putBack(pending)) }.getOrNull() }?.let { it.ok && repaired(it.output, pending) } == true
        }
        if (repairSettled(run) { kotlinx.coroutines.delay(SETTLE_MS) }) prefs.edit { remove(KEY_RESTARTING) }
    }

    /**
     * Versions up to 0.9.12 restarted Home without putting its accessibility service back, so the
     * AYANEO/Konkr button stopped, and neither Home nor a reboot turns it on again. Once per install,
     * if an earlier version restarted Home here ([restartedBefore]), the button's service goes back into
     * the list where Home has it and it is missing, other entries kept. Marked done only once both
     * settings, read again, show it listed (or Home has no such service), so a user who turns it off
     * afterwards keeps it off; with no shell yet it is tried again at the next chance.
     */
    suspend fun repairButtonOnce() {
        // The app start and Home's refresh can both ask: one at a time.
        if (!repairing.compareAndSet(false, true)) return
        try {
            resumeRestart()
            recover()
            val step = repairStep(
                done = prefs.getBoolean(KEY_REPAIRED, false),
                restartedBefore = restartedBefore,
                // Only asked when the repair may run: a fresh install is marked done without any access.
                hasShell = { shell.status.value.hasShell || runCatching { shell.refresh().hasShell }.getOrDefault(false) },
            )
            val done = when (step) {
                Repair.SKIP, Repair.WAIT -> false
                Repair.MARK_DONE -> true
                // Each run under the caps lock, the wait between them outside it: a cap change is not held up.
                Repair.RUN -> repairSettled({ lock.withLock { runRepair() } }, { kotlinx.coroutines.delay(SETTLE_MS) })
            }
            if (done) prefs.edit { putBoolean(KEY_REPAIRED, true) }
        } finally {
            repairing.set(false)
        }
    }

    private val repairing = java.util.concurrent.atomic.AtomicBoolean()

    private suspend fun runRepair(): Boolean =
        runCatching { shell.exec(Privilege.SHELL, REPAIR_BUTTON) }.getOrNull()?.takeIf { it.ok }?.let { repaired(it.output) } == true

    /** For the watchdog: self-contained (the app is gone then). */
    private fun releaseScript(): String? =
        RELEASE.takeIf { applied.isNotEmpty() || prefs.getString(KEY_UNDO, null) != null }

    private suspend fun read(): Pair<String, String>? {
        val r = shell.exec(Privilege.SHELL, "f=\$(ls -t $DIR/aya_performance_mode_v*.config 2>/dev/null | head -1); [ -n \"\$f\" ] && echo \"\$f\" && cat \"\$f\"")
        if (!r.ok) return null
        val path = r.output.substringBefore('\n').trim()
        val body = r.output.substringAfter('\n', "")
        return (path to body).takeIf { path.startsWith(DIR) && body.isNotBlank() }
    }

    /** Through base64, so the JSON never meets shell quoting; `>` keeps the file's owner. */
    private suspend fun write(path: String, text: String): Boolean {
        val b64 = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)
        return shell.exec(Privilege.SHELL, "echo $b64 | base64 -d > '$path'").ok
    }

    companion object {
        const val HOME = "com.ayaneo.home"
        private const val DIR = "/sdcard/.aya"
        /** A component name as the list holds it, safe inside single quotes. */
        private val SAFE = Regex("""[\w.$/]+""")

        /** Shell functions for Home's accessibility entries `h` (enabled before: `e`), checked against `dumpsys accessibility`. */
        private val A11Y = """
            cur() { c=${'$'}(settings get secure enabled_accessibility_services 2>/dev/null); [ "${'$'}c" = null ] && c=; echo "${'$'}c"; }
            # Whether dumpsys accessibility's "<${'$'}1> services:{...}" line holds entry ${'$'}2: 0 yes, 1 no, 2 no such line (dump not readable).
            inl() { l=${'$'}(echo "${'$'}D" | grep "${'$'}1 services:" | head -1); [ -n "${'$'}l" ] || return 2; case "${'$'}l" in *[./]"${'$'}{2##*.}"[},]*) return 0 ;; esac; return 1; }
            without() { o=; for y in ${'$'}(cur | tr ':' ' '); do k=1; for x in ${'$'}h; do [ "${'$'}y" = "${'$'}x" ] && k=0; done; [ ${'$'}k = 1 ] && o=${'$'}{o:+${'$'}o:}${'$'}y; done; echo "${'$'}o"; }
            # Out of the list, then up to ~1 s until Android has read that (it unbinds in the same step).
            drop() { settings put secure enabled_accessibility_services "${'$'}(without)"; i=0; while [ ${'$'}i -lt 5 ]; do D=${'$'}(dumpsys accessibility 2>/dev/null | grep ' services:'); n=0; for x in ${'$'}h; do inl Enabled "${'$'}x" && n=1; done; [ ${'$'}n = 0 ] && return 0; sleep 0.2; i=${'$'}((i+1)); done; }
            put_back() { c=${'$'}(cur); m=0; for x in ${'$'}h; do case ":${'$'}c:" in *":${'$'}x:"*) ;; *) c=${'$'}{c:+${'$'}c:}${'$'}x; m=1 ;; esac; done; [ ${'$'}m = 1 ] || return 0; settings put secure enabled_accessibility_services "${'$'}c"; [ "${'$'}e" = 1 ] && settings put secure accessibility_enabled 1; true; }
            # Listed, read by Android, neither binding nor crashed (so bound); without a readable dump, listed is enough.
            fine() { c=${'$'}(cur); D=${'$'}(dumpsys accessibility 2>/dev/null | grep ' services:'); for x in ${'$'}h; do case ":${'$'}c:" in *":${'$'}x:"*) ;; *) return 1 ;; esac; inl Enabled "${'$'}x"; [ ${'$'}? = 1 ] && return 1; inl Binding "${'$'}x" && return 1; inl Crashed "${'$'}x" && return 1; done; return 0; }
            settle() { i=0; while [ ${'$'}i -lt 5 ]; do sleep 0.25; fine && return 0; i=${'$'}((i+1)); done; return 1; }
            # A crashed service is not bound again by being listed: taking it out and adding it again clears the mark.
            restore() { put_back; settle && return 0; drop; put_back; settle; }
        """.trimIndent()

        /**
         * Home stopped and started again through an exported service, not the launcher, so nothing comes
         * to the front. A force-stop kills Home with its accessibility service (AYANEO's, which handles the
         * AYANEO/Konkr button) bound: Android removes it from the list, and on Android 11 also marks it
         * crashed, and a crashed service is not bound again just by being listed. So Home's entries are
         * taken out first (Android unbinds them), Home is restarted, and once Android's own removal has come
         * they go back into whatever the list holds then, accessibility on again if it was: our own service
         * and other apps' stay, and if Home's was off before nothing is turned on. Then checked listed and
         * bound (not binding, not crashed), else taken out and added once more; without a readable dump,
         * listed is enough. Stopped by a signal in between, they are put back first. A subshell: the
         * trap and `exit` stay in it.
         */
        val RESTART_HOME = "(\n$A11Y\n" + """
              e=${'$'}(settings get secure accessibility_enabled 2>/dev/null)
              # NOTED: entries an earlier restart of this app took out and may not have put back.
              h=${'$'}( (cur; echo "${'$'}{NOTED:-}") | tr ':' '\n' | grep '^$HOME/' | sort -u)
              [ -n "${'$'}{NOTED:-}" ] && e=1
              if [ -n "${'$'}h" ]; then
                trap 'put_back; exit 1' HUP INT TERM
                drop
              fi
              am force-stop $HOME
              am startservice -n $HOME/com.ayaneo.gamewindow.service.NotificationService >/dev/null 2>&1
              if [ -n "${'$'}h" ]; then
                # Android drops the package's entries when the force-stop broadcast comes (seen 0.4-0.9 s): back after it.
                sleep 1
                restore
                trap - HUP INT TERM
              fi
        """.trimIndent() + "\n)\ntrue"
        /** AYANEO's accessibility service: the AYANEO/Konkr button and the side panel. */
        const val BUTTON = "$HOME/com.ayaneo.gamewindow.service.WindowKeyEventService"

        /**
         * [entries] (Home's) back into the list where missing, accessibility on, checked bound (not crashed)
         * with one take-out-and-add; then both settings read again (`repaired_list=`, `repaired_enabled=`).
         * [check] runs first and may end it. A subshell: `exit` ends only it.
         */
        fun putBack(entries: List<String>, check: String = ""): String = listOf(
            "(", check, A11Y,
            "h='${entries.filter { SAFE.matches(it) }.joinToString("\n")}'; e=1",
            "restore",
            "echo \"repaired_list=\$(settings get secure enabled_accessibility_services 2>/dev/null)\"",
            "echo \"repaired_enabled=\$(settings get secure accessibility_enabled 2>/dev/null)\"",
            ")",
        ).filter { it.isNotEmpty() }.joinToString("\n")

        /** [BUTTON] back ([putBack]), or `repaired=absent` when Home has no such service. */
        val REPAIR_BUTTON = putBack(
            listOf(BUTTON),
            "dumpsys package $HOME 2>/dev/null | grep -q '${BUTTON.substringAfter('/')}' || { echo repaired=absent; exit 0; }",
        )

        /** Home's entries in an `enabled_accessibility_services` value. */
        fun homeEntries(list: String?): List<String> = list.orEmpty().split(':').filter { it.startsWith("$HOME/") && SAFE.matches(it) }

        /**
         * [caps] still in force as [applied] says: the same caps, and every capped cpu's limit now ([current],
         * cpu → kHz) at or under its cap (a lower limit from the user's own mode or heat counts as held).
         * A cpu that could not be read is not known to hold.
         */
        fun stillApplied(caps: Map<Int, Int>, applied: Map<Int, Int>, current: Map<Int, Int>): Boolean =
            caps == applied && caps.all { (cpu, cap) -> current[cpu]?.let { it <= cap } == true }

        /**
         * One cycle of [apply]'s check: whether to write [caps] again (equal to [applied], but the clocks
         * read by [current] do not show them), and whether the check may stop: only once the process is
         * [SETTLE_MS] old, since an earlier process's watchdog looks every 2 s and may release the cap
         * after a first cycle found it in force. [current] is read only while the check runs.
         */
        inline fun recheck(
            checked: Boolean, caps: Map<Int, Int>, applied: Map<Int, Int>, ageMs: Long,
            trustUnread: Boolean = false, current: () -> Map<Int, Int>,
        ): Pair<Boolean, Boolean> {
            val again = !checked && caps == applied && caps.isNotEmpty() && current().let { now ->
                // [trustUnread]: a cpu whose limit cannot be read (0660 system on some models) holds unless shown above it.
                !stillApplied(caps, applied, now) && !(trustUnread && caps.none { (cpu, cap) -> now[cpu]?.let { it > cap } == true })
            }
            return again to (checked || ageMs >= SETTLE_MS)
        }

        /**
         * [recheck] across restarts: the window starts again with every Home restart, so a cap lost late (a
         * Home start that applied the user's values after ours) is seen; one forced write per change, so a
         * cap that never takes does not restart Home over and over. Times: ms since boot.
         */
        class CapCheck(startedAt: Long) {
            private var checked = false
            private var settleFrom = startedAt
            private var retried: Map<Int, Int>? = null
            private var forcing: Map<Int, Int>? = null
            private var made: Map<Int, Int>? = null

            /**
             * Whether to write [caps] again this cycle. Clocks that cannot be read prove nothing: trusted for caps
             * this process wrote ([wrote]), but caps known only from the pref (a watchdog may have released
             * them) get the one write.
             */
            suspend fun force(caps: Map<Int, Int>, applied: Map<Int, Int>, now: Long, current: suspend () -> Map<Int, Int>): Boolean {
                if (caps != applied) retried = null
                val stale = recheck(checked, caps, applied, now - settleFrom, trustUnread = made == caps) { current() }.first
                return (stale && retried != caps).also { forcing = caps.takeIf { _ -> it } }
            }

            fun restarted(now: Long) {
                settleFrom = now
                checked = false
            }

            /** This process wrote [caps] into the file and restarted Home. */
            fun wrote(caps: Map<Int, Int>) {
                made = caps
            }

            /** The retry counts only once its write happened: Home in front or a failed write asks again next cycle. */
            fun done(ok: Boolean, now: Long) {
                if (ok) forcing?.let { retried = it }
                forcing = null
                if (ok && now - settleFrom >= SETTLE_MS) checked = true
            }
        }

        /** What [repairButtonOnce] does now. */
        enum class Repair { SKIP, MARK_DONE, WAIT, RUN }

        /**
         * Done already: nothing. No earlier restart: marked done at once, before any access and before this
         * version's own caps could write the evidence. Else run it when the shell answers, or wait.
         */
        inline fun repairStep(done: Boolean, restartedBefore: Boolean, hasShell: () -> Boolean): Repair = when {
            done -> Repair.SKIP
            !restartedBefore -> Repair.MARK_DONE
            hasShell() -> Repair.RUN
            else -> Repair.WAIT
        }

        /**
         * The repair counts once it holds past [settle]: right after an in-app update from an older version
         * with a cap held, that version's watchdog (outside the app, looking every 2 s for the old process)
         * still restarts Home the old way and drops the entry again. [run] adds it back if missing and says
         * whether it is listed; a cap change between the two runs keeps whatever is listed, the second run
         * adds what is not.
         */
        suspend fun repairSettled(run: suspend () -> Boolean, settle: suspend () -> Unit): Boolean {
            if (!run()) return false
            settle()
            return run()
        }

        /** Past the old watchdog's 2 s look and its restart of Home. */
        const val SETTLE_MS = 8_000L

        /** An earlier version restarted Home: the "applied" pref exists (since 0.9.0, written only after a restart, never removed). */
        fun restartedHome(prefs: Map<String, *>) = KEY_APPLIED in prefs

        /** [putBack]'s output: [entries] listed again (or, for the button, nothing to repair on this firmware). */
        fun repaired(output: String, entries: List<String> = listOf(BUTTON)): Boolean =
            "repaired=absent" in output ||
                output.lineSequence().firstOrNull { it.startsWith("repaired_list=") }?.removePrefix("repaired_list=")?.split(':')?.containsAll(entries) == true
        private const val KEY_REPAIRED = "button_repaired"
        private const val KEY_RESTARTING = "home_restarting"
        private const val KEY_UNDO = "undo"

        /** Where the file as it was before our write is kept on the device, with what we wrote and its path. */
        const val NOTE_DIR = "/data/local/tmp/pocketnuts_aya"

        /** `undo`: the file back as it was if it is still exactly what we wrote, or empty (`U` overrides [NOTE_DIR]). */
        val UNDO_FN = "undo() { u=\${U:-$NOTE_DIR}; f=\$(cat \"\$u/path\" 2>/dev/null); [ -n \"\$f\" ] && { [ ! -s \"\$f\" ] || cmp -s \"\$u/ours\" \"\$f\"; } && cp \"\$u/orig\" \"\$f\"; true; }"
        val UNDO = "(\n$UNDO_FN\nundo\n)"

        /** The watchdog's release, and a restart with no caps wanted: the file put back first, then Home started. */
        val RELEASE get() = "$UNDO\n$RESTART_HOME"

        /** A restart with our values in the file: Home started, [wait] for the clocks, the file back (also on a signal). */
        fun capsRestart(check: String, holdS: String = HOLD_S, readable: String = "true") = listOf(
            "(", UNDO_FN, "trap 'undo; exit 1' HUP INT TERM",
            // Clocks already at our values (the caps before were the same), or not readable: they cannot show
            // that Home read the file, so it stays ours a fixed time after Home started; otherwise up to ~8 s
            // until they do.
            "pre=0; { $check; } && pre=1; { $readable; } || pre=1",
            RESTART_HOME,
            "if [ \$pre = 1 ]; then sleep $holdS; else for i in \$(seq 1 40); do { $check; } && break; sleep 0.2; done; fi",
            "undo", ")", "true",
        ).joinToString("\n")

        /**
         * How long our file stays after Home started when the clocks cannot tell: Home's start to the cap in
         * the clocks measured up to 5.4 s (loaded CPU), so 8 s. The clock wait allows the same.
         */
        const val HOLD_S = "8"

        /**
         * The file copied as it is, what we write noted beside it, then written. `cp` onto the existing file
         * (and in `undo`): truncated and written by one process, the file is empty only for an instant (left
         * empty, Home replaces it with its default), and owner, mode and inode stay.
         */
        fun noteAndWrite(path: String, text: String): String {
            val b64 = java.util.Base64.getEncoder().encodeToString(text.toByteArray())
            return "u=\${U:-$NOTE_DIR}; f='$path'; mkdir -p \"\$u\" && cp \"\$f\" \"\$u/orig\" && echo $b64 | base64 -d > \"\$u/ours\" && echo \"\$f\" > \"\$u/path\" && cp \"\$u/ours\" \"\$f\""
        }

        /** What undoing [edit] takes, given the file's text now (null: not readable). Never a write on a file that does not parse. */
        fun undoStep(text: String?, edit: AyaMode.Edit): Undo.Step = when (text?.let { AyaMode.leftover(it, edit) }) {
            null -> Undo.Step.KEEP
            false -> Undo.Step.CLEAN
            true -> AyaMode.restore(text, edit)?.let { Undo.Step.write(it) } ?: Undo.Step.KEEP
        }

        /** Home may hold our values: a capped cpu's limit reads what we wrote (below the user's value), or cannot be read. */
        fun homeHolds(edit: AyaMode.Edit, clocks: Map<Int, Int>): Boolean =
            edit.wrote.any { (cpu, f) -> f < (edit.original[cpu] ?: f) && (clocks[cpu] ?: f) == f }
        private const val KEY_APPLIED = "applied"
        private const val KEY_BOOT = "boot"
    }
}

/** An [AyaModeClocks.apply] in progress, as noted before its write: enough to undo it. */
data class Undo(val mode: String, val caps: Map<Int, Int>, val original: Map<Int, Int>, val wrote: Map<Int, Int>) {
    fun edit() = AyaMode.Edit("", mode, original, wrote)
    fun encode() = listOf(mode, AyaMode.encodeCaps(caps), AyaMode.encodeCaps(original), AyaMode.encodeCaps(wrote)).joinToString(";")

    /** KEEP: try again later; CLEAN: nothing of ours left; else write [back]. */
    class Step private constructor(val back: String?) {
        companion object {
            val KEEP = Step(null)
            val CLEAN = Step(null)
            fun write(back: String) = Step(back)
        }
    }

    companion object {
        fun decode(s: String?): Undo? = s?.split(';')?.takeIf { it.size == 4 && it[0].isNotEmpty() }?.let {
            Undo(it[0], AyaMode.decodeCaps(it[1]), AyaMode.decodeCaps(it[2]), AyaMode.decodeCaps(it[3]))
        }
    }
}

/** AYANEO's mode file: `{currentMode, modeConfigurations{N: {cpuFrequencies[{cpuId, selectedFrequency}], …}}}`. */
object AyaMode {
    private val json = Json

    /** [wrote]: what the file holds now for each cpu; [original]: the user's values before. */
    data class Edit(val text: String, val mode: String, val original: Map<Int, Int>, val wrote: Map<Int, Int>)

    /** The current mode with each listed cpu lowered to its cap (never raised). Null if the file is not as expected. */
    fun withCaps(text: String, caps: Map<Int, Int>): Edit? = runCatching {
        val root = json.parseToJsonElement(text).jsonObject
        val mode = root.getValue("currentMode").jsonPrimitive.int.toString()
        val original = cpus(root, mode)
        val wrote = original.mapValues { (cpu, f) -> caps[cpu]?.let { minOf(it, f) } ?: f }
        Edit(json.encodeToString(JsonObject.serializer(), setCpus(root, mode, wrote)), mode, original, wrote)
    }.getOrNull()

    /** The user's values back where the file still holds ours (Home or the user may have saved since). */
    fun restore(text: String, edit: Edit): String? = runCatching {
        val root = json.parseToJsonElement(text).jsonObject
        val now = cpus(root, edit.mode)
        val back = now.mapValues { (cpu, f) -> if (f == edit.wrote[cpu]) edit.original[cpu] ?: f else f }
        if (back == now) null else json.encodeToString(JsonObject.serializer(), setCpus(root, edit.mode, back))
    }.getOrNull()

    /**
     * Whether [edit]'s mode still holds one of our values (one that differs from the user's): null when the
     * file does not parse, false when the mode is gone.
     */
    fun leftover(text: String, edit: Edit): Boolean? = runCatching {
        val root = json.parseToJsonElement(text).jsonObject
        val cfg = root.getValue("modeConfigurations").jsonObject[edit.mode]?.jsonObject ?: return@runCatching false
        cpus(cfg).any { (cpu, f) -> f == edit.wrote[cpu] && f != edit.original[cpu] }
    }.getOrNull()

    /** True when every capped cpu's limit can be read (0660 system on some models: not through Shizuku). */
    fun clocksReadable(wrote: Map<Int, Int>): String = wrote.keys.joinToString(" && ") { cpu ->
        "[ -n \"\$(cat /sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_max_freq 2>/dev/null)\" ]"
    }

    /** True when every capped cpu's limit reads what was written. */
    fun clockCheck(wrote: Map<Int, Int>): String = wrote.entries.joinToString(" && ") { (cpu, f) ->
        "[ \"\$(cat /sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_max_freq 2>/dev/null)\" = $f ]"
    }

    fun encodeCaps(caps: Map<Int, Int>) = caps.entries.joinToString(",") { "${it.key}:${it.value}" }

    fun decodeCaps(s: String): Map<Int, Int> = s.split(',').mapNotNull { e ->
        val (k, v) = e.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        (k.toIntOrNull() ?: return@mapNotNull null) to (v.toIntOrNull() ?: return@mapNotNull null)
    }.toMap()

    /** The newest of AYANEO's mode files, whatever its name on this firmware (`_v20260422.config`, `.config_v11.conf`, `_ar18.conf`). */
    // `true` at the end: no file is a successful read of nothing (not retried), unlike a failed call.
    const val READ_NEWEST = "f=\$(ls -t /sdcard/.aya/aya_performance_mode* 2>/dev/null | head -1); [ -n \"\$f\" ] && cat \"\$f\"; true"

    /**
     * AYANEO's Gaming mode: mode 3 of the file (0 power saving, 1 balanced, 4 max; 3 matched the
     * Gaming mode measured on the DMG). The GPU limit is written in Hz, kHz or MHz depending on the
     * model (MICRO 2: Hz, Konkr: kHz); null when the file has no mode 3.
     */
    fun gamingSpec(text: String): PresetSpec? = runCatching {
        val cfg = modeOf(json.parseToJsonElement(text).jsonObject, "3")
        val gpu = cfg["gpuFrequency"]?.jsonObject?.get("maxFrequency")?.jsonPrimitive?.longOrNull?.let { v ->
            when {
                v >= 10_000_000 -> v / 1_000_000
                v >= 10_000 -> v / 1_000
                else -> v
            }.toInt()
        }
        PresetSpec(cpus(cfg), gpu)
    }.getOrNull()

    /**
     * One line with the current mode's index in the newest mode file under [root]: `ayamode|<n>`,
     * `ayamode|unknown` (the AYANEO folder is there but no file could be read, or [root] itself cannot
     * be read yet, as right after boot before storage is mounted) or `ayamode|none` (storage readable,
     * no AYANEO folder). One `sed` reads the index, spaces around the colon allowed.
     */
    fun indexScript(root: String = "/sdcard"): String = """
f=${'$'}(ls -t $root/.aya/aya_performance_mode* 2>/dev/null | head -1)
if [ -n "${'$'}f" ]; then echo "ayamode|${'$'}(sed -n '/"currentMode"/{s/.*"currentMode"[[:space:]]*:[[:space:]]*\([0-9]*\).*/\1/p;q;}' "${'$'}f")"; stat -c 'ayatime|%y' "${'$'}f" 2>/dev/null || true
elif [ -d $root/.aya ]; then echo 'ayamode|unknown'
elif ls $root >/dev/null 2>&1; then echo 'ayamode|none'
else echo 'ayamode|unknown'; fi
""".trim()

    val INDEX_SCRIPT = indexScript()

    /** What [INDEX_SCRIPT] printed; null when its line is missing. */
    fun index(output: String): String? =
        output.lineSequence().firstOrNull { it.startsWith("ayamode|") }?.removePrefix("ayamode|")?.trim()

    /** When the mode file was last written, from [INDEX_SCRIPT]: the current mode's table can be edited without a mode change. */
    fun time(output: String): String? =
        output.lineSequence().firstOrNull { it.startsWith("ayatime|") }?.removePrefix("ayatime|")?.trim()

    const val NO_MODE_FILE = "none"

    /** The current mode's CPU limits, cpu → kHz; null if the file is not as expected. */
    fun currentCpus(text: String): Map<Int, Int>? = runCatching {
        val root = json.parseToJsonElement(text).jsonObject
        cpus(root, root.getValue("currentMode").jsonPrimitive.int.toString())
    }.getOrNull()

    private fun cpus(root: JsonObject, mode: String): Map<Int, Int> = cpus(modeOf(root, mode))

    private fun cpus(cfg: JsonObject): Map<Int, Int> =
        cfg.getValue("cpuFrequencies").jsonArray.associate { e ->
            val o = e.jsonObject
            o.getValue("cpuId").jsonPrimitive.int to o.getValue("selectedFrequency").jsonPrimitive.int
        }

    private fun modeOf(root: JsonObject, mode: String) = root.getValue("modeConfigurations").jsonObject.getValue(mode).jsonObject

    private fun setCpus(root: JsonObject, mode: String, values: Map<Int, Int>): JsonObject {
        val cfg = modeOf(root, mode)
        val list = JsonArray(
            cfg.getValue("cpuFrequencies").jsonArray.map { e ->
                val o = e.jsonObject
                val cpu = o["cpuId"]?.jsonPrimitive?.intOrNull
                val f = cpu?.let { values[it] }
                if (f == null) e else JsonObject(o + ("selectedFrequency" to JsonPrimitive(f)))
            },
        )
        val modes = root.getValue("modeConfigurations").jsonObject
        return JsonObject(root + ("modeConfigurations" to JsonObject(modes + (mode to JsonObject(cfg + ("cpuFrequencies" to list))))))
    }
}
