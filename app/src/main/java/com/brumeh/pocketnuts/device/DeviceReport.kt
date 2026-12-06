package com.brumeh.pocketnuts.device

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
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
) {
    suspend fun generate(): String {
        // The status may predate a Shizuku start or permission grant.
        if (!shell.status.value.hasShell) shell.refresh()
        val full = runCatching { viaShell() }
        full.getOrNull()?.let { return it }
        // Says why, so a limited report from a device that has Shizuku can be told apart.
        val s = shell.status.value
        val why = if (!s.hasShell) "no Shizuku or root; Shizuku ${s.shizuku.name.lowercase()}"
        else "shell report failed: ${full.exceptionOrNull()?.message}"
        return withContext(Dispatchers.Default) { limited(why) }
    }

    /** The full report, through Shizuku or root. */
    private suspend fun viaShell(): String? {
        if (!shell.status.value.hasShell) return null
        val script = context.assets.open(SCRIPT_ASSET).bufferedReader().use { it.readText() }
            // /data/local/tmp is writable by shell and root and works while the device is locked.
            .replace(SDCARD_OUT, TMP_OUT)
        val r = shell.exec(Privilege.SHELL, "$script\ncat $TMP_OUT; rm -f $TMP_OUT\n${appLog(context.packageName)}", timeoutMs = 120_000)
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

    /** The GitHub "Device report" form for this model; see [issueUrl]. */
    fun issueUrl(report: String): String = issueUrl("${devices.info.manufacturer} ${devices.info.model}", report)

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
        private const val ISSUE_FORM = "https://github.com/BruhMeh/pocket-nuts/issues/new?template=device_report.yml"

        /**
         * Signed out, GitHub sends the link through its sign-in page, which drops (or fails on) links
         * past about 5000 characters; longer reports go through the clipboard instead.
         */
        const val MAX_ISSUE_URL = 4000

        /** The issue form with the title and model filled in, and the report too when the link stays short. */
        fun issueUrl(model: String, report: String): String {
            fun q(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
            val base = "$ISSUE_FORM&title=${q("Device report: $model")}&model=${q(model)}"
            return "$base&report=${q("```\n${report.trimEnd()}\n```")}".takeIf { it.length <= MAX_ISSUE_URL } ?: base
        }

        /**
         * Pocket Nuts' own crashes and warnings, to find a bug. Shell warnings lose their command and
         * output: those can name the game in front.
         */
        fun appLog(pkg: String) = """
            echo "== app_log =="
            logcat -d -b crash 2>/dev/null | grep -B1 -A40 'Process: $pkg' | tail -n 200
            logcat -d -v time -s PocketNutsTdp:W PocketNutsAuto:W PocketNutsBoot:W PocketNutsOpt:W PocketNutsShell:W 2>/dev/null | sed 's/ cmd=.*//' | tail -n 100
        """.trimIndent()

        private const val SCRIPT_ASSET = "collect_device_report.sh"
        private const val SDCARD_OUT = "/sdcard/Download/pocketnuts_device_report.txt"
        private const val TMP_OUT = "/data/local/tmp/pocketnuts_device_report.txt"
        private const val HEADER = "# Pocket Nuts device report v1"
    }
}
