package com.brumeh.ayaperf.shell

import android.content.Context
import androidx.annotation.Keep
import kotlin.system.exitProcess

/** Runs in a separate process started by Shizuku, as uid shell (2000). */
@Keep
class ShellUserService() : IShellService.Stub() {

    /** Shizuku 13+ passes a Context when this constructor exists. */
    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    override fun exec(command: String, timeoutMs: Long): String =
        ProcessRunner.run(listOf("sh", "-c", command), timeoutMs).stdout

    override fun destroy() {
        exitProcess(0)
    }
}
