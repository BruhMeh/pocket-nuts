package com.brumeh.pocketnuts.shell

import java.util.UUID

/**
 * Wraps a command so every backend reports the same thing.
 *
 * The Ayaneo `xsu` helper only returns stdout, drops stderr and always exits 0 (measured on Pocket
 * DMG and Pocket Vert). So the command runs in a brace group with stderr merged into stdout, and the
 * real exit code is printed after a random marker that the parser looks for.
 */
object CommandWrapper {

    fun newMarker(): String = "__AYA_RC_" + UUID.randomUUID().toString().replace("-", "") + "__="

    /** The newline before `}` keeps commands ending in `&`, `;` or a comment valid. */
    fun wrap(command: String, marker: String): String =
        "{ $command\n} 2>&1; __aya_rc=\$?; echo; echo $marker\$__aya_rc"

    /** Returns null when the marker is missing (the command was killed or timed out). */
    fun parse(raw: String, marker: String): ShellResult? {
        val text = raw.replace("\r\n", "\n")
        val idx = text.lastIndexOf(marker)
        if (idx < 0) return null
        val code = text.substring(idx + marker.length).trim().toIntOrNull() ?: return null
        // Drop the newline written by our own `echo`, then the command's own final newline.
        val out = text.substring(0, idx).removeSuffix("\n").removeSuffix("\n")
        return ShellResult(exitCode = code, output = out)
    }

    fun result(raw: String, marker: String, timedOut: Boolean): ShellResult =
        parse(raw, marker)?.copy(timedOut = timedOut)
            ?: ShellResult(exitCode = -1, output = raw.trimEnd(), timedOut = timedOut)
}
