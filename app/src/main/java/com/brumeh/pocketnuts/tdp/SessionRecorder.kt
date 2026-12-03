package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Recorded play sessions, one file per game session in the app's storage: a header (model, clock
 * tables) then one [AutoTdp.traceLine] per cycle. Nothing leaves the device unless the user shares
 * a file, for tuning AutoTDP on models and games we cannot test ourselves.
 */
class SessionRecorder(private val context: Context) {
    private val dir = File(context.filesDir, "sessions")
    private var current: File? = null
    private var currentPkg: String? = null
    private var startedAt = 0L
    private var lastAt = 0L
    private var lines = 0

    /**
     * Appends one cycle for [key] (a package, or `<package>/<game>.exe` for a Windows game): a new
     * file starts when the game changes or after a minute without frames.
     */
    @Synchronized
    fun append(key: String, line: String, header: () -> String) {
        val now = System.currentTimeMillis()
        if (current == null || key != currentPkg || now - lastAt > GAP_MS) {
            dropIfShort()
            dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
            val name = key.replace(Regex("[^A-Za-z0-9._-]+"), "_")
            current = File(dir, "${stamp}_$name$EXT").apply { writeText(header()) }
            currentPkg = key
            startedAt = now
            lines = 0
            sessions().drop(KEEP).forEach { it.delete() }
        }
        lastAt = now
        lines++
        current!!.appendText("trace at=%.1f ".format(Locale.US, (now - startedAt) / 1000.0) + line.removePrefix("trace ") + "\n")
    }

    /** Newest first. */
    fun sessions(): List<File> =
        dir.listFiles { f -> f.name.endsWith(EXT) }?.sortedByDescending { it.name }.orEmpty()

    @Synchronized
    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        current = null
        currentPkg = null
    }

    fun shareIntent(file: File, model: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        return Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Pocket Nuts session: $model, ${file.name.removeSuffix(EXT)}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** A few seconds in a game (a launcher, a menu peeked at) is noise, not a session. */
    private fun dropIfShort() {
        if (lines < MIN_LINES) current?.delete()
    }

    companion object {
        const val EXT = ".trace"
        private const val GAP_MS = 60_000L
        private const val KEEP = 30
        /** About 30 s: shorter is a launcher, a share sheet or a menu peeked at. */
        const val MIN_LINES = 15
    }
}

/** What a recorded session amounts to, for the list on the Performance screen. */
data class SessionStats(
    /** The package, or `<package>/<game>.exe` for a Windows game. */
    val game: String?,
    /** A Windows game's title ("The Knight Witch"). */
    val title: String?,
    val seconds: Int,
    val avgFps: Double?,
    /** Cycles under 96% of the AutoTDP target, out of [renderCycles]; null without AutoTDP. */
    val missed: Int?,
    val renderCycles: Int,
    val late: Int,
    val avgWatts: Double?,
    val maxTemp: Double?,
) {
    companion object {
        fun of(text: String): SessionStats {
            fun header(name: String) =
                Regex("""^# $name=(.+)$""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.trim()
            // Older headers had "game=<pkg> governor=<gov>" on one line.
            val game = header("game")?.substringBefore(" governor=")
            val cycles = text.lineSequence().filter { it.startsWith("trace ") }.map { line ->
                Regex("""(\w+)=(\S+)""").findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
            }.toList()
            val render = cycles.filter { (it["frames"]?.toIntOrNull() ?: 0) >= AutoTdp.MIN_FRAMES }
            val auto = render.filter { it["act"] != "OFF" }
            val watts = cycles.mapNotNull { it["w"]?.toDoubleOrNull()?.takeIf { w -> w > 0 } }
            return SessionStats(
                game = game,
                title = header("title"),
                seconds = cycles.lastOrNull()?.get("at")?.toDoubleOrNull()?.toInt() ?: 0,
                avgFps = render.mapNotNull { it["fps"]?.toDoubleOrNull() }.takeIf { it.isNotEmpty() }?.average(),
                missed = auto.takeIf { it.isNotEmpty() }?.count { c ->
                    val fps = c["fps"]?.toDoubleOrNull() ?: 0.0
                    val target = c["target"]?.toDoubleOrNull() ?: 60.0
                    fps < target * 0.96
                },
                renderCycles = render.size,
                late = render.sumOf { it["late"]?.toIntOrNull() ?: 0 },
                avgWatts = watts.takeIf { it.isNotEmpty() }?.average(),
                maxTemp = cycles.mapNotNull { it["t"]?.toDoubleOrNull()?.takeIf { t -> t > 0 } }.maxOrNull(),
            )
        }
    }
}
