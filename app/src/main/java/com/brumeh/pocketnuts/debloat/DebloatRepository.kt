package com.brumeh.pocketnuts.debloat

import android.content.Context
import android.content.pm.PackageManager
import com.brumeh.pocketnuts.device.CantaPreset
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DebloatRepository(
    private val context: Context,
    private val shell: ShellManager,
) {
    /** Reads the state of every package in the preset with one shell round trip. */
    suspend fun load(preset: CantaPreset): List<DebloatEntry> {
        val r = shell.exec(Privilege.SHELL, LIST_SCRIPT)
        check(r.ok) { r.output }
        val lists = parseLists(r.output)
        // `pm list packages -u` always lists hundreds: none read means a lost or wrong reply, not a device
        // without packages (every app showed "not on this firmware" on the MICRO 2).
        check(lists.all.isNotEmpty()) { "no packages read: ${r.output.take(300)}" }
        val pm = context.packageManager
        return withContext(Dispatchers.Default) {
            preset.apps.map { it.packageName }
                .filter(DebloatRules::isValidPackageName)
                .distinct()
                .map { pkg ->
                    DebloatEntry(
                        packageName = pkg,
                        label = labelOf(pm, pkg),
                        group = PkgGroup.of(pkg),
                        state = lists.stateOf(pkg),
                        protected = lists.stateOf(pkg).let { DebloatRules.locked(pkg, context.packageName, it) },
                        cautionRes = DebloatRules.caution(pkg),
                    )
                }
                .sortedWith(compareBy({ it.group.ordinal }, { (it.label ?: it.packageName).lowercase() }))
        }
    }

    suspend fun remove(packages: List<String>): List<OpResult> =
        runBatch(removable(packages), "pm uninstall -k --user 0") { out -> out.contains("Success") }

    suspend fun restore(packages: List<String>): List<OpResult> =
        runBatch(packages, "cmd package install-existing --user 0") { out ->
            out.contains("installed for user", ignoreCase = true)
        }

    private suspend fun runBatch(
        packages: List<String>,
        command: String,
        isSuccess: (String) -> Boolean,
    ): List<OpResult> {
        val safe = packages.filter {
            DebloatRules.isValidPackageName(it) && !DebloatRules.isProtected(it, context.packageName)
        }
        if (safe.isEmpty()) return emptyList()
        val r = shell.exec(Privilege.SHELL, batchScript(command, safe), timeoutMs = 10 * 60_000L)
        return parseBatch(r.output, safe, isSuccess)
    }

    private fun labelOf(pm: PackageManager, pkg: String): String? = runCatching {
        val info = pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        pm.getApplicationLabel(info).toString().takeIf { it != pkg && it.isNotBlank() }
    }.getOrNull()

    data class PackageLists(
        val all: Set<String>,
        val installed: Set<String>,
        val disabled: Set<String>,
    ) {
        fun stateOf(pkg: String): PkgState = when {
            pkg in installed && pkg in disabled -> PkgState.DISABLED
            pkg in installed -> PkgState.INSTALLED
            pkg in all -> PkgState.REMOVED
            else -> PkgState.ABSENT
        }
    }

    companion object {
        private const val SEP = "---AYA-SEP---"

        internal val LIST_SCRIPT = """
            pm list packages -u --user 0
            echo $SEP
            pm list packages --user 0
            echo $SEP
            pm list packages -d --user 0
        """.trimIndent()

        fun parseLists(output: String): PackageLists {
            val sections = output.replace("\r", "").split(SEP)
            fun section(i: Int): Set<String> = sections.getOrNull(i).orEmpty().lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("package:") }
                .map { it.removePrefix("package:") }
                .toSet()
            return PackageLists(all = section(0), installed = section(1), disabled = section(2))
        }

        /** One line per package: `<pkg>|<pm output on one line>`. */
        /** What a removal may take: never a kept package ([DebloatRules.KEPT]), whatever a preset or a pick says. */
        internal fun removable(packages: List<String>): List<String> = packages.filterNot(DebloatRules::isKept)

        internal fun batchScript(command: String, packages: List<String>): String =
            "for p in ${packages.joinToString(" ")}; do " +
                "r=\$($command \$p 2>&1 | tr '\\n' ' '); echo \"\$p|\$r\"; done"

        fun parseBatch(
            output: String,
            packages: List<String>,
            isSuccess: (String) -> Boolean,
        ): List<OpResult> {
            val byPkg = output.replace("\r", "").lineSequence()
                .mapNotNull { line ->
                    val i = line.indexOf('|')
                    if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
                }
                .toMap()
            return packages.map { pkg ->
                val msg = byPkg[pkg]
                OpResult(pkg, success = msg != null && isSuccess(msg), message = msg ?: "no response")
            }
        }
    }
}
