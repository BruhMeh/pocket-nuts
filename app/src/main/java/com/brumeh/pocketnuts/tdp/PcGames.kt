package com.brumeh.pocketnuts.tdp

import android.content.pm.PackageManager

/**
 * Windows games inside an Android app (GameNative, DroidDeck, Winlator): the app is one package for
 * every game, so profiles, what AutoTDP learns and recorded sessions would mix games with very
 * different loads. The game is the app's biggest Windows process outside `C:\windows`, so it gets
 * its own key: `<package>/<file>.exe`.
 */
object PcGames {
    /** A Windows game: its executable's file name (the key) and a readable title. */
    data class PcGame(val exe: String, val title: String)

    /** Every process naming a Windows executable: `exe|<uid> <rss kB> <command line>`. */
    const val SCRIPT = """ps -A -o UID,RSS,ARGS | grep -i '[a-z]:\\.*\.exe' | sed 's/^/exe|/'"""

    /** Helpers that run beside any game; never the game itself. */
    private val HELPERS = setOf(
        "unitycrashhandler64.exe", "unitycrashhandler32.exe", "crashreportclient.exe", "crashpad_handler.exe",
        "steam.exe", "steamwebhelper.exe", "steamerrorreporter.exe", "steamservice.exe",
        "eosoverlayrenderer-win64-shipping.exe", "epicwebhelper.exe", "galaxyclient.exe", "galaxyclient helper.exe",
    )

    private val exePath = Regex("""([A-Za-z]:\\(?:[^\\]+\\)*[^\\]*?\.exe)""", RegexOption.IGNORE_CASE)

    /** The game [uid] runs, from [SCRIPT]'s output; null when it runs none (its menus, a launcher). */
    fun parse(output: String, uid: Int): PcGame? = output.lineSequence()
        .filter { it.startsWith("exe|") }
        .mapNotNull { line ->
            val f = line.removePrefix("exe|").trim().split(Regex("\\s+"), limit = 3)
            if (f.size < 3 || f[0].toIntOrNull() != uid) return@mapNotNull null
            val path = exePath.find(f[2])?.value ?: return@mapNotNull null
            if (path.substring(1).startsWith(":\\windows\\", ignoreCase = true)) return@mapNotNull null
            val exe = path.substringAfterLast('\\')
            if (exe.lowercase() in HELPERS) return@mapNotNull null
            (f[1].toLongOrNull() ?: 0L) to PcGame(exe, title(path))
        }
        .maxByOrNull { it.first }
        ?.second

    /**
     * Steam's folder name (`steamapps\common\The Knight Witch\...`) when there is one, else the
     * file name without `.exe` and Unreal's `-Win64-Shipping`.
     */
    fun title(path: String): String {
        val parts = path.split('\\')
        val common = parts.indexOfFirst { it.equals("common", ignoreCase = true) }
        if (common > 0 && parts[common - 1].equals("steamapps", ignoreCase = true) && common + 2 < parts.size) {
            return parts[common + 1]
        }
        return parts.last().removeSuffix(".exe").removeSuffix(".EXE").replace(Regex("-Win(64|32)-Shipping$"), "")
    }

    fun key(pkg: String, game: PcGame) = "$pkg/${game.exe}"

    /** The app's package of a profile key, and the game's executable when it is a PC game. */
    fun split(key: String): Pair<String, String?> =
        if ('/' in key) key.substringBefore('/') to key.substringAfter('/') else key to null

    /** "The Knight Witch (DroidDeck)" for a PC game, the app's label otherwise. */
    fun label(pm: PackageManager, key: String, titles: Map<String, String>): String {
        val (pkg, exe) = split(key)
        val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        return if (exe == null) app else "${titles[key] ?: title(exe)} ($app)"
    }
}
