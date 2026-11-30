package com.brumeh.pocketnuts.shell

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.brumeh.pocketnuts.optimize.sq
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface ShizukuSetupState {
    data object Idle : ShizukuSetupState
    data class Downloading(val progress: Float?) : ShizukuSetupState
    data object Installing : ShizukuSetupState
    data object WaitingForUser : ShizukuSetupState
    data object Starting : ShizukuSetupState
    /** [offline]: the download could not reach GitHub (no internet), so the UI can say that plainly. */
    data class Failed(val reason: String, val offline: Boolean = false) : ShizukuSetupState
}

/**
 * Installs and starts Shizuku for users who do not have it:
 * - downloads the latest release from GitHub and checks it is signed with Rikka's certificate
 *   (the same certificate as the Play Store build), so a tampered APK is never installed;
 * - installs silently with `pm install` when a root backend exists, otherwise through the system
 *   installer (the user confirms);
 * - starts the server with root (`libshizuku.so`) when possible. Without root the user starts it
 *   with Wireless debugging or adb, which only Shizuku's own UI can drive.
 */
class ShizukuInstaller(
    private val context: Context,
    private val shell: ShellManager,
) {
    private val _state = MutableStateFlow<ShizukuSetupState>(ShizukuSetupState.Idle)
    val state: StateFlow<ShizukuSetupState> = _state.asStateFlow()

    private val apkFile get() = File(context.cacheDir, "shizuku/shizuku.apk")

    suspend fun installLatest() {
        try {
            _state.value = ShizukuSetupState.Downloading(null)
            val url = withContext(Dispatchers.IO) { latestApkUrl() }
            withContext(Dispatchers.IO) { download(url, apkFile) { _state.value = ShizukuSetupState.Downloading(it) } }
            check(verify(apkFile)) { "signature check failed" }
            _state.value = ShizukuSetupState.Installing
            val status = shell.status.value
            if (status.hasRoot) {
                // Root can install directly; the file is in our cache, readable by root.
                val r = shell.exec(Privilege.ROOT, "pm install -r ${sq(apkFile.absolutePath)}", 120_000)
                check(r.ok && r.output.contains("Success")) { r.output.ifBlank { "pm install failed" } }
                _state.value = ShizukuSetupState.Idle
            } else {
                installWithSession(apkFile)
                _state.value = ShizukuSetupState.WaitingForUser
            }
        } catch (e: java.io.IOException) {
            // UnknownHost, no route, timeouts: on a handheld this is nearly always Wi-Fi being off.
            _state.value = ShizukuSetupState.Failed(e.message ?: e.toString(), offline = true)
        } catch (e: Exception) {
            _state.value = ShizukuSetupState.Failed(e.message ?: e.toString())
        }
    }

    /**
     * Shell command that starts the Shizuku server, or null if Shizuku is not installed.
     * Shizuku 13.6 ships an extracted `libshizuku.so`; 13.5.x from the Play Store (Pocket Air
     * Mini) does not extract it and uses the `start.sh` it writes to its Android/data folder.
     */
    fun starterCommand(): String? = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            ShizukuShell.SHIZUKU_PACKAGE,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        // It runs as root: never start a package that only borrows Shizuku's name.
        if (!isRikkaSigned(info)) return@runCatching null
        val lib = File(info.applicationInfo!!.nativeLibraryDir, "libshizuku.so")
        if (lib.exists()) lib.absolutePath else "sh $LEGACY_START_SCRIPT"
    }.getOrNull()

    /** The command a PC can run: `adb shell <starter>`. */
    fun adbCommand(): String? = starterCommand()?.let { "adb shell $it" }

    suspend fun startWithRoot(): Boolean {
        val starter = starterCommand() ?: return false
        if (!shell.status.value.hasRoot) return false
        _state.value = ShizukuSetupState.Starting
        val r = shell.exec(Privilege.ROOT, starter, 60_000)
        _state.value = if (r.ok) ShizukuSetupState.Idle else ShizukuSetupState.Failed(r.output.takeLast(200))
        return r.ok
    }

    fun openShizuku() {
        context.packageManager.getLaunchIntentForPackage(ShizukuShell.SHIZUKU_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let(context::startActivity)
    }

    private fun latestApkUrl(): String {
        val conn = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        return pickApkAsset(body) ?: error("no APK in the latest Shizuku release")
    }

    private fun download(url: String, target: File, onProgress: (Float?) -> Unit) {
        target.parentFile?.mkdirs()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        val total = conn.contentLengthLong.takeIf { it > 0 }
        conn.inputStream.use { input ->
            target.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    onProgress(total?.let { done.toFloat() / it })
                }
            }
        }
    }

    private fun verify(apk: File): Boolean {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(
                apk.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: return false
        return info.packageName == ShizukuShell.SHIZUKU_PACKAGE && isRikkaSigned(info)
    }

    private fun isRikkaSigned(info: PackageInfo): Boolean =
        info.signingInfo?.apkContentsSigners.orEmpty().any { sha256(it.toByteArray()) == RIKKA_CERT_SHA256 }

    private fun installWithSession(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("shizuku.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
    }

    /** Final result of the system installer session. */
    internal fun onSessionResult(status: Int, message: String?) {
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> ShizukuSetupState.Idle
            else -> ShizukuSetupState.Failed(message ?: "install failed ($status)")
        }
        // The Home screen listens to Shizuku's state and refreshes itself.
        shell.shizuku.refreshState()
    }

    /** Receives the session result; shows the system confirmation when the user must approve. */
    class InstallResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            (context.applicationContext as? com.brumeh.pocketnuts.PocketNutsApp)?.shizukuInstaller
                ?.onSessionResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    companion object {
        private const val LEGACY_START_SCRIPT =
            "/storage/emulated/0/Android/data/moe.shizuku.privileged.api/start.sh"

        private const val RELEASE_API ="https://api.github.com/repos/RikkaApps/Shizuku/releases/latest"

        /** Signing certificate of Shizuku (CN=Rikka): GitHub release and Play Store build match. */
        const val RIKKA_CERT_SHA256 = "268b5590e868fb08bae7e0ac413564cd1ff88f5ccff74af9dbd0dc918e30db30"

        private val json = Json { ignoreUnknownKeys = true }

        @Serializable
        private data class Release(val assets: List<Asset> = emptyList())

        @Serializable
        private data class Asset(val name: String, val browser_download_url: String)

        /** The release APK (`shizuku-v13.6.0.r1086.….apk`), skipping debug builds if present. */
        fun pickApkAsset(releaseJson: String): String? =
            json.decodeFromString(Release.serializer(), releaseJson).assets
                .filter { it.name.endsWith(".apk") && it.browser_download_url.startsWith("https://github.com/") }
                .sortedBy { if (it.name.contains("release")) 0 else 1 }
                .firstOrNull { !it.name.contains("debug") }
                ?.browser_download_url

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }    }
}
