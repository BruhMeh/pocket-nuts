package com.brumeh.pocketnuts.optimize

import androidx.annotation.StringRes
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.debloat.DebloatRules
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class MaintenanceAction(@StringRes val titleRes: Int, @StringRes val descRes: Int) {
    COMPILE_SPEED(R.string.maint_compile_title, R.string.maint_compile_desc),
    FSTRIM(R.string.maint_fstrim_title, R.string.maint_fstrim_desc),
    TRIM_CACHES(R.string.maint_caches_title, R.string.maint_caches_desc),
}

data class MaintenanceProgress(val done: Int, val total: Int, val current: String?)

data class MaintenanceResult(val ok: Int, val failed: List<String>)

class MaintenanceRepository(private val shell: ShellManager) {

    suspend fun run(action: MaintenanceAction, onProgress: (MaintenanceProgress) -> Unit): MaintenanceResult =
        when (action) {
            MaintenanceAction.COMPILE_SPEED -> compileAll(onProgress)
            MaintenanceAction.FSTRIM -> single("sm fstrim", 15 * 60_000L, onProgress)
            // Deletes every app's cache, including AyaWindow recorder temp files (warned in the UI).
            MaintenanceAction.TRIM_CACHES -> single("pm trim-caches 999G", 5 * 60_000L, onProgress)
        }

    private suspend fun single(
        cmd: String,
        timeoutMs: Long,
        onProgress: (MaintenanceProgress) -> Unit,
    ): MaintenanceResult {
        onProgress(MaintenanceProgress(0, 1, null))
        val r = shell.exec(Privilege.SHELL, cmd, timeoutMs)
        onProgress(MaintenanceProgress(1, 1, null))
        return if (r.ok) MaintenanceResult(1, emptyList()) else MaintenanceResult(0, listOf(r.output.ifBlank { "exit ${r.exitCode}" }))
    }

    /**
     * Same result as `cmd package compile -m speed -a`, one package per call so the UI can show
     * progress and the user can cancel between packages.
     */
    private suspend fun compileAll(onProgress: (MaintenanceProgress) -> Unit): MaintenanceResult {
        val list = shell.exec(Privilege.SHELL, "pm list packages -e --user 0")
        check(list.ok) { list.output }
        val packages = list.output.lineSequence()
            .map { it.trim().removePrefix("package:") }
            .filter(DebloatRules::isValidPackageName)
            .sorted()
            .toList()
        var ok = 0
        val failed = mutableListOf<String>()
        packages.forEachIndexed { i, pkg ->
            currentCoroutineContext().ensureActive()
            onProgress(MaintenanceProgress(i, packages.size, pkg))
            val r = shell.exec(Privilege.SHELL, "cmd package compile -m speed $pkg", 10 * 60_000L)
            if (r.ok && r.output.contains("Success")) ok++ else failed += pkg
        }
        // Debloated apps stay on the system partition, and Android's background dexopt compiles
        // them too (seen on the S2 Pro: 34 MB for Digital Wellbeing alone). They stay uninstalled;
        // only their compiled code goes, so the space comes back.
        shell.exec(Privilege.SHELL, DELETE_REMOVED_DEXOPT, 5 * 60_000L)
        onProgress(MaintenanceProgress(packages.size, packages.size, null))
        return MaintenanceResult(ok, failed)
    }

    companion object {
        /** `cmd package delete-dexopt` for every package uninstalled for user 0. */
        internal const val DELETE_REMOVED_DEXOPT =
            "I=\$(pm list packages --user 0); for p in \$(pm list packages -u --user 0 | cut -d: -f2); do " +
                "echo \"\$I\" | grep -qx \"package:\$p\" || cmd package delete-dexopt \$p >/dev/null 2>&1; done"
    }
}
