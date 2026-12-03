package com.brumeh.pocketnuts.shell

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Helps the user start Shizuku as root on AYANEO/Konkr handhelds that have no root for apps (no xsu,
 * no su) but do have AYANEO's Root Script. Running Shizuku's own starter as root makes the Shizuku
 * server run as root, so every Shizuku app -- Pocket Nuts included -- gets root-level access
 * (Performance, charge limit), not just shell.
 *
 * It writes [ShizukuInstaller.starterCommand] as a one-line script the user picks in AYANEO's Root
 * Script. That runner executes the file ONE LINE AT A TIME, so the command stays on a single line.
 *
 * It only works where AYANEO's root is a full context under permissive SELinux (e.g. Pocket MICRO 2,
 * Pocket Micro Classic). On enforcing-SELinux firmwares (MT6785: Air Mini, Konkr Pocket Advance) the
 * starter is denied and the server never comes up.
 */
object RootStarter {
    const val FILE_NAME = "pocketnuts_shizuku_root.sh"

    /** The file the user picks in Root Script: a comment plus the single starter line. */
    fun script(starterCommand: String): String =
        "# Pocket Nuts: start Shizuku as root. Pick this file in AYANEO Root Script.\n$starterCommand\n"

    /** Writes the script to Downloads so AYANEO's Root Script can pick it. Returns its path, or null. */
    fun saveToDownloads(context: Context, starterCommand: String): String? = runCatching {
        val content = script(starterCommand)
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            // Replace an older copy so the picker never shows a "(1)" duplicate.
            resolver.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                arrayOf(FILE_NAME, "%${Environment.DIRECTORY_DOWNLOADS}%"),
            )
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                // application/x-sh keeps the .sh extension; text/plain makes MediaStore append .txt.
                put(MediaStore.Downloads.MIME_TYPE, "application/x-sh")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
            // MediaStore may still adjust the name: report what it actually saved.
            val actual = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: FILE_NAME
            return@runCatching "Download/$actual"
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            File(dir, FILE_NAME).writeText(content)
        }
        "Download/$FILE_NAME"
    }.getOrNull()
}
