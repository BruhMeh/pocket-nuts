package com.brumeh.pocketnuts.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import androidx.core.content.edit
import com.brumeh.pocketnuts.BuildConfig
import com.brumeh.pocketnuts.MainActivity
import com.brumeh.pocketnuts.R
import com.brumeh.pocketnuts.shell.Apk
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float?) : UpdateState
    data class Installing(val release: Release) : UpdateState
    /**
     * [offline]: GitHub could not be reached. [rejected]: the file was not a newer Pocket Nuts with
     * this install's signature. Either way the UI says it plainly.
     */
    data class Failed(
        val release: Release,
        val reason: String,
        val offline: Boolean = false,
        val rejected: Boolean = false,
    ) : UpdateState
}

/** A newer Pocket Nuts on GitHub: its version, release page and APK. */
@Serializable
data class Release(val version: String, val page: String, val apk: String)

/**
 * Finds a newer release of Pocket Nuts on GitHub and installs it in place. The APK must be this
 * package, signed with the certificate this install is signed with, and a higher version code, so
 * a tampered or older file is never installed (Android would also refuse another signer).
 */
class AppUpdater(private val context: Context, private val shell: ShellManager) {
    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(cached()?.let { UpdateState.Available(it) } ?: UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val apkFile get() = File(context.cacheDir, "update/pocketnuts.apk")

    /** Asks GitHub at most every few hours ([force]: the refresh button). Debug builds never update. */
    suspend fun check(force: Boolean = false) {
        if (BuildConfig.DEBUG) return
        if (_state.value !is UpdateState.None && _state.value !is UpdateState.Available) return
        val last = prefs.getLong(KEY_CHECKED_AT, 0)
        if (!force && System.currentTimeMillis() - last < CHECK_EVERY_MS) return
        val release = runCatching { withContext(Dispatchers.IO) { parseLatest(Apk.get(LATEST_API)) } }
            .getOrElse { return } // offline: try again next time
        prefs.edit {
            putLong(KEY_CHECKED_AT, System.currentTimeMillis())
            val newer = release?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
            if (newer != null) putString(KEY_RELEASE, json.encodeToString(Release.serializer(), newer)) else remove(KEY_RELEASE)
        }
        _state.value = cached()?.let { UpdateState.Available(it) } ?: UpdateState.None
    }

    suspend fun install() {
        val release = when (val s = _state.value) {
            is UpdateState.Available -> s.release
            is UpdateState.Failed -> s.release
            else -> return
        }
        try {
            _state.value = UpdateState.Downloading(release, null)
            withContext(Dispatchers.IO) {
                apkFile.delete()
                Apk.download(release.apk, apkFile) { _state.value = UpdateState.Downloading(release, it) }
            }
            if (!verify(apkFile)) {
                apkFile.delete()
                _state.value = UpdateState.Failed(release, "", rejected = true)
                return
            }
            _state.value = UpdateState.Installing(release)
            // Android kills this process to replace the app; the package-replaced broadcast reopens it.
            prefs.edit(commit = true) { putString(KEY_REOPEN, release.version) }
            allowInstalls()
            withContext(Dispatchers.IO) { Apk.installWithSession(context, apkFile, TARGET, quiet = true) }
        } catch (e: java.io.IOException) {
            _state.value = UpdateState.Failed(release, e.message ?: e.toString(), offline = true)
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(release, e.message ?: e.toString())
        }
    }

    /**
     * Without "Install unknown apps" for Pocket Nuts, Android stops at a Settings screen and drops
     * the install, so the user had to allow it, come back and tap Update again (Pocket ACE, whose
     * Shizuku was installed through root). With Shizuku or root it is one app op, as for the overlay.
     */
    private suspend fun allowInstalls() {
        if (context.packageManager.canRequestPackageInstalls() || !shell.status.value.hasShell) return
        runCatching { shell.exec(Privilege.SHELL, "appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow") }
    }

    /**
     * The installer's answer. Success comes in about when Android replaces the app, before the
     * package-replaced broadcast: the reopen mark stays for [onReplaced]. Cancelled or failed, it goes.
     */
    internal fun onSessionResult(status: Int, message: String?) {
        if (!keepsReopen(status)) prefs.edit { remove(KEY_REOPEN) }
        val release = cached() ?: return
        _state.value = if (status == PackageInstaller.STATUS_SUCCESS) {
            UpdateState.None
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            UpdateState.Available(release)
        } else {
            UpdateState.Failed(release, message ?: "install failed ($status)")
        }
    }

    /**
     * After the update replaced the app: whether to open it again ([reopen]), true only if the user
     * started the update here for this version. The mark goes either way, so it happens once.
     */
    fun onReplaced(): Boolean {
        apkFile.delete()
        prefs.edit { remove(KEY_RELEASE) }
        val marked = prefs.getString(KEY_REOPEN, null)
        val old = runCatching { prefs.getBoolean(KEY_REOPEN_OLD, false) }.getOrDefault(false)
        prefs.edit { remove(KEY_REOPEN); remove(KEY_REOPEN_OLD) }
        return reopens(marked, BuildConfig.VERSION_NAME, old)
    }

    /**
     * Opens the app again from the package-replaced broadcast. Android 10+ refuses an activity start
     * from a background receiver unless "display over other apps" is allowed (Pocket S, Android 13:
     * "Abort background activity starts"); a shell's `am start` is not refused, so with root or Shizuku
     * that opens it; else a notification to tap. Takes a few seconds at most (the shell is checked).
     */
    suspend fun reopen() {
        val overlay = android.provider.Settings.canDrawOverlays(context)
        val notify = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
        val hasShell = !overlay && withTimeoutOrNull(SHELL_WAIT_MS) { shell.refresh().hasShell } == true
        var way = reopenWay(overlay, hasShell, notify)
        if (way == Reopen.OVERLAY) runCatching { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (way == Reopen.SHELL) {
            val r = runCatching { shell.exec(Privilege.SHELL, "am start -n ${context.packageName}/${MainActivity::class.java.name}") }.getOrNull()
            if (r?.ok != true || "Error" in r.output) way = reopenWay(overlay = false, shell = false, notifications = notify)
        }
        if (way == Reopen.NOTIFY) runCatching { notifyUpdated() }
    }

    private fun notifyUpdated() {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(
            android.app.NotificationChannel(UPDATE_CHANNEL, context.getString(R.string.update_channel), android.app.NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = android.app.PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            UPDATE_NOTIFICATION,
            androidx.core.app.NotificationCompat.Builder(context, UPDATE_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentText(context.getString(R.string.update_reopen_notice, BuildConfig.VERSION_NAME))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun cached(): Release? = prefs.getString(KEY_RELEASE, null)
        ?.let { runCatching { json.decodeFromString(Release.serializer(), it) }.getOrNull() }
        ?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }

    private fun verify(apk: File): Boolean {
        val info = Apk.archiveInfo(context, apk) ?: return false
        @Suppress("DEPRECATION")
        val own = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val ownSigners = Apk.signers(own)
        return info.packageName == context.packageName &&
            info.longVersionCode > own.longVersionCode &&
            ownSigners.isNotEmpty() && Apk.signers(info) == ownSigners
    }

    companion object {
        const val TARGET = "pocketnuts"
        private const val LATEST_API = "https://api.github.com/repos/BruhMeh/pocket-nuts/releases/latest"
        private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
        private const val KEY_CHECKED_AT = "checked_at"
        private const val KEY_RELEASE = "release"
        /** The version an in-app install was started for: only that version reopens itself. */
        private const val KEY_REOPEN = "reopen_version"
        /** Up to 0.9.11 a plain flag: honoured once, by the update from such a version, then cleared. */
        private const val KEY_REOPEN_OLD = "reopen"

        /** How [reopen] opens the app again after an in-app update. */
        enum class Reopen { OVERLAY, SHELL, NOTIFY, NONE }

        /** The first way that can work: our own start ([overlay] allowed), a shell's `am start`, a notification, else nothing. */
        fun reopenWay(overlay: Boolean, shell: Boolean, notifications: Boolean): Reopen = when {
            overlay -> Reopen.OVERLAY
            shell -> Reopen.SHELL
            notifications -> Reopen.NOTIFY
            else -> Reopen.NONE
        }

        /** A fresh process inside a receiver: how long the shell may take to answer. */
        private const val SHELL_WAIT_MS = 5_000L
        private const val UPDATE_CHANNEL = "updates"
        private const val UPDATE_NOTIFICATION = 3

        /** Whether an install result leaves the reopen mark for the package-replaced broadcast: only success. */
        fun keepsReopen(status: Int) = status == PackageInstaller.STATUS_SUCCESS

        /**
         * After a replace: reopen only when the app now running is the version the in-app install was for,
         * so a mark left by an install that never finished (app killed) does not reopen a later sideload.
         * [oldFlag]: the plain flag an in-app update from 0.9.11 or older set; it carries no version.
         */
        fun reopens(marked: String?, running: String, oldFlag: Boolean = false) =
            oldFlag || (marked != null && !isNewer(marked, running) && !isNewer(running, marked))

        @Serializable
        private data class GhRelease(
            val tag_name: String,
            val html_url: String,
            val draft: Boolean = false,
            val prerelease: Boolean = false,
            val assets: List<GhAsset> = emptyList(),
        )

        @Serializable
        private data class GhAsset(val name: String, val browser_download_url: String)

        private val ghJson = Json { ignoreUnknownKeys = true }

        /** The latest release and its APK (`PocketNuts-X.Y.Z-release.apk`); null without one. */
        fun parseLatest(body: String): Release? {
            val r = ghJson.decodeFromString(GhRelease.serializer(), body)
            if (r.draft || r.prerelease) return null
            val apk = r.assets.firstOrNull {
                it.name.endsWith(".apk") && !it.name.contains("debug") && it.browser_download_url.startsWith("https://github.com/")
            } ?: return null
            return Release(r.tag_name.removePrefix("v"), r.html_url, apk.browser_download_url)
        }

        /** `0.6.0` > `0.5.10` > `0.5.9`; a suffix (`-debug`) is ignored, anything unreadable is not newer. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String): List<Int>? =
                v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
            val a = parts(candidate) ?: return false
            val b = parts(current) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
