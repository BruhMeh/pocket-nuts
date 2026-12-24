package com.brumeh.pocketnuts.device

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.brumeh.pocketnuts.BuildConfig
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder

/**
 * Builds the same report as device-report/collect_device_report.sh (shipped as an asset), so a
 * user of an unknown model can send what is needed to add a profile. Nothing personal is
 * collected: no serial, accounts, Wi-Fi networks or user-installed apps.
 */
class DeviceReport(
    private val context: Context,
    private val shell: ShellManager,
    private val devices: DeviceRepository,
    /** [chargeState] as it is now. */
    private val charge: suspend () -> String,
) {
    suspend fun generate(): String {
        // The status may predate a Shizuku start or permission grant.
        if (!shell.status.value.hasShell) shell.refresh()
        val full = runCatching { viaShell() }
        val state = runCatching { charge() }.getOrElse { "$CHARGE_HEADER\nnot read: ${it.message}" }
        // Crash messages can name the user's files and folders: hidden in what is shared, copied or linked.
        full.getOrNull()?.let { return withVersion(hidePaths("${it.trimEnd()}\n$state\n")) }
        // Says why, so a limited report from a device that has Shizuku can be told apart.
        val s = shell.status.value
        val why = if (!s.hasShell) "no Shizuku or root; Shizuku ${s.shizuku.name.lowercase()}"
        else "shell report failed: ${full.exceptionOrNull()?.message}"
        return withVersion(withContext(Dispatchers.Default) { limited(why) } + "$state\n")
    }

    /** The full report, through Shizuku or root. */
    private suspend fun viaShell(): String? {
        if (!shell.status.value.hasShell) return null
        val script = context.assets.open(SCRIPT_ASSET).bufferedReader().use { it.readText() }
            // Straight to stdout, no file: ytsu runs as euid 0 without capabilities, which cannot
            // create files in /data/local/tmp (shell:shell 0771), and /sdcard needs an unlocked device.
            .replace(" >> $SDCARD_OUT", "").replace(" > $SDCARD_OUT", "")
            .replace("echo \"Report saved to $SDCARD_OUT\"", "")
        val r = shell.exec(Privilege.SHELL, "$script\n${appLog(context.packageName)}", timeoutMs = 120_000)
        val text = r.output.substringAfter(HEADER, missingDelimiterValue = "")
        check(text.isNotBlank()) { "exit ${r.exitCode}, timed out ${r.timedOut}: ${r.output.take(200)}" }
        return HEADER + text
    }

    /** Without Shizuku or root: identity plus the system packages Android shows to apps. */
    private fun limited(why: String): String = buildString {
        appendLine("$HEADER (limited: $why)")
        appendLine("== identity ==")
        appendLine(devices.info.supportReport())
        appendLine("== system_packages ==")
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }
            .sorted()
            .forEach { appendLine(it) }
        appendLine("== end ==")
    }

    val fileName: String get() = "pocketnuts_report_" + devices.info.model.replace(Regex("[^A-Za-z0-9]+"), "_") + ".txt"

    /** The GitHub "Device report" form, or the "Bug report" one, for this model; see [issueLink]. */
    fun issueLink(report: String, bug: Boolean, copied: Boolean): IssueLink =
        issueLink("${devices.info.manufacturer} ${devices.info.model}", report, if (bug) BuildConfig.VERSION_NAME else null, copied)

    /** Writes the report to the cache and returns a share intent for it. */
    fun shareIntent(report: String): Intent {
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, fileName).apply { writeText(report) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        return Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Pocket Nuts device report: ${devices.info.model}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object {
        private const val ISSUE_FORM = "https://github.com/BruhMeh/pocket-nuts/issues/new?template="

        /**
         * Signed out, GitHub sends the link through its sign-in page, which drops (or fails on) links
         * past about 5000 characters; longer reports go through the clipboard instead.
         */
        const val MAX_ISSUE_URL = 4000

        /** A filled-in issue form; [leftOut]: the report's sections that are not in it. */
        data class IssueLink(val url: String, val leftOut: List<String>)

        /** Sections the link may carry, most useful first; package lists never (they alone pass the limit). */
        private val DEVICE_ORDER = listOf("identity", "system", "display", "cpu", "gpu", "charge", "controller", "apps", "memory", "app_charge", "app_log", "aya_button")
        private val BUG_ORDER = listOf("identity", "system", "app_log", "app_charge", "aya_button", "display", "cpu", "gpu", "charge", "controller", "apps", "memory")

        /** First line of the field when part of the report was left out and the whole of it copied. */
        const val CLIPBOARD_NOTE = "Partial report: the full one is on the clipboard, paste it below."

        /** Which Pocket Nuts made [report], under its first line: also there in a limited one. */
        fun withVersion(report: String, version: String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") =
            report.replaceFirst("\n", "\npocket_nuts=$version\n")

        /** The report's head (before the first section) and its `== name ==` sections, each with its line. */
        fun sections(report: String): Pair<String, List<Pair<String, String>>> {
            val header = Regex("(?m)^== ([a-z0-9_]+) ==$")
            val marks = header.findAll(report).toList()
            val head = report.substring(0, marks.firstOrNull()?.range?.first ?: report.length)
            val parts = marks.mapIndexed { i, m ->
                m.groupValues[1] to report.substring(m.range.first, marks.getOrNull(i + 1)?.range?.first ?: report.length)
            }
            return head to parts
        }

        /**
         * The issue form with the model filled in and as much of the report as the link can carry: whole
         * sections by [DEVICE_ORDER] or [BUG_ORDER], each one in only if the encoded link stays within
         * [MAX_ISSUE_URL]. [copied]: the whole report is on the clipboard, so the field's first line says to
         * paste it ([CLIPBOARD_NOTE]). With [bugVersion] it is the bug form (the user writes the title), else
         * the device report form.
         */
        fun issueLink(model: String, report: String, bugVersion: String? = null, copied: Boolean = false): IssueLink {
            fun q(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
            val base = if (bugVersion != null) "${ISSUE_FORM}bug_report.yml&model=${q(model)}&version=${q(bugVersion)}"
            else "${ISSUE_FORM}device_report.yml&title=${q("Device report: $model")}&model=${q(model)}"
            val (head, all) = sections(report)
            val body = all.filter { it.second.substringAfter('\n', "").isNotBlank() }
            fun url(parts: List<String>): String {
                val text = head + parts.joinToString("")
                val note = if (copied) "$CLIPBOARD_NOTE\n" else ""
                return "$base&report=${q("$note```\n${text.trimEnd()}\n```")}"
            }
            val byName = body.toMap()
            val chosen = mutableListOf<String>()
            for (name in if (bugVersion != null) BUG_ORDER else DEVICE_ORDER) {
                val part = byName[name] ?: continue
                if (url(chosen + part).length <= MAX_ISSUE_URL) chosen += part
            }
            val leftOut = body.filter { it.second !in chosen }.map { it.first }
            // Nothing fits: the form alone, not an empty field.
            if (chosen.isEmpty()) return IssueLink(base, body.map { it.first })
            return IssueLink(url(chosen), leftOut)
        }

        // Where the user's own files start: internal storage of any user and a card (its volume id hidden
        // too), also as FUSE shows them under /mnt/user, /mnt/pass_through, /mnt/installer,
        // /mnt/androidwritable or /mnt/runtime/<mode>, and folder-grant URIs. The storage roots stay readable.
        private val USER_ROOT = Regex(
            """/storage/(?:emulated/\d+|self/primary)(?=/)|/sdcard(?=/)|/data/media/\d+(?=/)|/mnt/[a-z_]+/(?:[a-z_]+/|\d+/)?emulated/\d+(?=/)|/mnt/(?:(?:user|pass_through|installer|androidwritable)/\d+|runtime/[a-z_]+)/self/primary(?=/)|/storage/(?!emulated\b|self\b)[^/\s:'"]+|/mnt/(?:(?:user|pass_through|installer|androidwritable)/\d+|runtime/[a-z_]+)/(?!emulated\b|self\b)[^/\s:'"]+|/mnt/media_rw/[^/\s:'"]+|content://[^/\s]+/(?:tree|document)/[^/\s%]+%3A""",
            RegexOption.IGNORE_CASE,
        )
        private val APP_FOLDER = Regex("""^/Android/(?:data|obb)/[A-Za-z0-9._]+""")

        /**
         * [text] with what follows each storage root replaced by "…", so a report made public names no
         * file or folder of the user's (as Pocket Bolts does): a card's volume id becomes `<card>`, an
         * app's Android/data or Android/obb folder stays. File names hold spaces, brackets and quotes, so
         * a path runs to the next ": ", new line or end (more hidden rather than less); a URI to the next space.
         */
        fun hidePaths(text: String): String {
            val out = StringBuilder()
            var i = 0
            while (true) {
                val m = USER_ROOT.find(text, i) ?: break
                out.append(text, i, m.range.first)
                val root = m.value
                val uri = root.startsWith("content://", ignoreCase = true)
                out.append(
                    when {
                        uri -> root.substringBeforeLast('/') + "/" + root.substringAfterLast('/').let { v -> if (v.startsWith("primary%3A", true)) v else "<card>%3A" }
                        root.startsWith("/storage/emulated/", true) || root.startsWith("/storage/self/", true) -> root
                        root.startsWith("/storage/", true) -> "/storage/<card>"
                        root.startsWith("/mnt/media_rw/", true) -> "/mnt/media_rw/<card>"
                        // A card as FUSE shows it: /mnt/user/0/<card>, /mnt/runtime/write/<card>...
                        root.startsWith("/mnt/", true) && !root.contains("/emulated/", true) && !root.contains("/self/", true) ->
                            root.substringBeforeLast('/') + "/<card>"
                        else -> root
                    },
                )
                val from = m.range.last + 1
                // shortcut: a file or folder name that holds ": " ends the path there and shows what follows; rare, left as is.
                val end = if (uri) (from until text.length).firstOrNull { text[it].isWhitespace() } ?: text.length
                else listOf(text.indexOf(": ", from), text.indexOf('\n', from)).filter { it >= 0 }.minOrNull() ?: text.length
                val rest = text.substring(from, end)
                if (!uri && !rest.startsWith("/")) { i = from; continue } // a volume root alone: nothing below it named
                val kept = if (uri) "" else APP_FOLDER.find(rest)?.value.orEmpty()
                out.append(kept)
                if (rest.length > kept.length) out.append(if (uri) "…" else "/…")
                i = end
            }
            return out.append(text, i, text.length).toString()
        }

        /** Output of more than one line comes as lines of its own, with the tag but no `cmd=`: those go whole. */
        const val LOG_FILTER = "sed -E '/PocketNutsShell/{/ cmd=|output spool off/!d;};s/ cmd=.*//'"

        /**
         * Pocket Nuts' own crashes and warnings, to find a bug. Shell warnings lose their command and
         * output: those can name the game in front. [log_since] is the oldest line still there: empty, the log
         * could not be read; with a time and nothing after it, there was nothing to say since.
         */
        fun appLog(pkg: String) = """
            echo "== app_log =="
            echo "log_since=${'$'}(logcat -d -b main -v time 2>/dev/null | grep -m1 -o '^[0-9][0-9]-[0-9][0-9] [0-9:]*')"
            logcat -d -b crash 2>/dev/null | grep -B1 -A40 'Process: $pkg' | tail -n 200
            logcat -d -v time -s PocketNutsTdp:W PocketNutsAuto:W PocketNutsBoot:W PocketNutsOpt:W PocketNutsShell:W PocketNutsDebloat:W PocketNutsButtons:W PocketNutsVolume:W PocketNutsCharge:I 2>/dev/null | $LOG_FILTER | tail -n 100
        """.trimIndent()

        /** The app's side of the charge limit; [history] from [com.brumeh.pocketnuts.tdp.ChargeHistory]. */
        fun chargeState(backend: ChargeBackend?, s: ChargeSettings, stoppedAt: Int, notHeld: Boolean, notResumed: Boolean, history: String) = """
            $CHARGE_HEADER
            backend=${backend?.name ?: "none found, or no access"} limit=${if (s.enabled) "on" else "off"} at=${s.limit} bypass=${s.bypass} stopped_at=$stoppedAt not_held=$notHeld not_resumed=$notResumed
        """.trimIndent() + if (history.isEmpty()) "" else "\n$history"

        private const val CHARGE_HEADER = "== app_charge =="
        private const val SCRIPT_ASSET = "collect_device_report.sh"
        private const val SDCARD_OUT = "/sdcard/Download/pocketnuts_device_report.txt"
        private const val HEADER = "# Pocket Nuts device report v1"
    }
}
