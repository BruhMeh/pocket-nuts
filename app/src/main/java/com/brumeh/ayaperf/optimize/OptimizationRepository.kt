package com.brumeh.ayaperf.optimize

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import com.brumeh.ayaperf.shell.Privilege
import com.brumeh.ayaperf.shell.ShellManager

enum class ItemStatus { APPLIED, PARTIAL, NOT_APPLIED, UNAVAILABLE }

data class ItemState(
    val item: OptimizationItem,
    val status: ItemStatus,
    /** Tweak key → value read from the device (ABSENT when its package is not installed). */
    val values: Map<String, String>,
)

class OptimizationRepository(
    context: Context,
    private val shell: ShellManager,
    private val items: List<OptimizationItem> = OptimizationCatalog.items,
    private val hasTelephony: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) {
    private val snapshots = context.getSharedPreferences("opt_snapshots", Context.MODE_PRIVATE)
    private val prefs = context.getSharedPreferences("opt_prefs", Context.MODE_PRIVATE)

    /** Items the user turned on: what "reapply at boot" re-applies. */
    var wanted: Set<String>
        get() = prefs.getStringSet(KEY_WANTED, emptySet()).orEmpty()
        private set(v) = prefs.edit { putStringSet(KEY_WANTED, v) }

    var reapplyAtBoot: Boolean
        get() = prefs.getBoolean(KEY_REAPPLY, true)
        set(v) = prefs.edit { putBoolean(KEY_REAPPLY, v) }

    /** Reads every tweak of [subset] in one shell round trip. */
    suspend fun status(subset: List<OptimizationItem> = items): List<ItemState> {
        val tweaks = subset.flatMap { it.tweaks }
        val r = shell.exec(Privilege.SHELL, statusScript(tweaks, sdkInt), timeoutMs = 60_000)
        check(r.ok) { r.output }
        val values = parseStatus(r.output, tweaks)
        return subset.map { item ->
            val v = item.tweaks.associate { it.key to (values[it.key] ?: "") }
            ItemState(item, statusOf(item, v, hasTelephony), v)
        }
    }

    suspend fun apply(item: OptimizationItem): Boolean {
        val current = status(listOf(item)).single()
        if (current.status == ItemStatus.UNAVAILABLE) return false
        val applicable = item.tweaks.filter { current.values[it.key] != ABSENT }
        // Snapshot only the first time, so re-applying never overwrites the original value.
        snapshots.edit {
            applicable.forEach { t ->
                if (!snapshots.contains(t.key)) putString(t.key, current.values[t.key])
            }
        }
        wanted = wanted + item.id
        if (applicable.isEmpty()) return true
        return shell.exec(Privilege.SHELL, applicable.joinToString("\n") { it.applyCmd() }).ok
    }

    suspend fun undo(item: OptimizationItem): Boolean {
        val current = status(listOf(item)).single()
        val applicable = item.tweaks.filter { current.values[it.key] != ABSENT }
        wanted = wanted - item.id
        if (applicable.isEmpty()) return true
        val script = applicable.joinToString("\n") { it.undoCmd(snapshots.getString(it.key, null)) }
        val ok = shell.exec(Privilege.SHELL, script).ok
        if (ok) snapshots.edit { applicable.forEach { remove(it.key) } }
        return ok
    }

    /** Called at boot: re-applies what the user turned on, skipping what is still applied. */
    suspend fun reapplyWanted(): Int {
        val targets = items.filter { it.id in wanted }
        if (targets.isEmpty()) return 0
        val drifted = status(targets).filter { it.status == ItemStatus.PARTIAL || it.status == ItemStatus.NOT_APPLIED }
        drifted.forEach { apply(it.item) }
        return drifted.size
    }

    companion object {
        private const val KEY_WANTED = "wanted"
        private const val KEY_REAPPLY = "reapply_at_boot"

        internal fun statusScript(tweaks: List<Tweak>, sdkInt: Int): String = buildString {
            appendLine("I=\$(pm list packages --user 0)")
            appendLine("D=\$(pm list packages -d --user 0)")
            tweaks.forEachIndexed { i, t ->
                if (t.sdk?.contains(sdkInt) == false) {
                    appendLine("echo \"$i|$ABSENT\"")
                    return@forEachIndexed
                }
                val read = "\$(${t.readCmd()} 2>/dev/null | head -1 | tr -d '\\r')"
                val line = "echo \"$i|$read\""
                val pkg = t.pkg
                if (pkg == null) appendLine(line)
                else appendLine("if echo \"\$I\" | grep -qx package:$pkg; then $line; else echo \"$i|$ABSENT\"; fi")
            }
        }

        internal fun parseStatus(output: String, tweaks: List<Tweak>): Map<String, String> {
            val byIndex = output.replace("\r", "").lineSequence()
                .mapNotNull { line ->
                    val i = line.indexOf('|')
                    val idx = if (i > 0) line.substring(0, i).toIntOrNull() else null
                    idx?.let { it to line.substring(i + 1) }
                }
                .toMap()
            return tweaks.mapIndexed { i, t -> t.key to (byIndex[i] ?: "") }.toMap()
        }

        internal fun statusOf(
            item: OptimizationItem,
            values: Map<String, String>,
            hasTelephony: Boolean = false,
        ): ItemStatus {
            if (item.requirement == Requirement.NO_TELEPHONY && hasTelephony) return ItemStatus.UNAVAILABLE
            val applicable = item.tweaks.filter { values[it.key] != ABSENT }
            if (applicable.isEmpty()) return ItemStatus.UNAVAILABLE
            val applied = applicable.count { it.isApplied(values[it.key].orEmpty()) }
            return when (applied) {
                applicable.size -> ItemStatus.APPLIED
                0 -> ItemStatus.NOT_APPLIED
                else -> ItemStatus.PARTIAL
            }
        }
    }
}
