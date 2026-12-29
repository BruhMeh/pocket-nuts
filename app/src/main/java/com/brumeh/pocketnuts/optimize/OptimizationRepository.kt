package com.brumeh.pocketnuts.optimize

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import kotlin.math.roundToInt
import com.brumeh.pocketnuts.shell.NoBackendException
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager

enum class ItemStatus { APPLIED, PARTIAL, NOT_APPLIED, UNAVAILABLE }

/** Top of the black level slider: 10% already crushes most shadow detail. */
const val BLACK_LEVEL_MAX = 0.1f
/** Narrow on purpose: in linear light 1.10 already hides much of the shadows; 1.02 to 1.05 is the useful range. */
const val CONTRAST_MIN = 0.9f
const val CONTRAST_MAX = 1.1f

/** What the device and the active backend can do, for [Requirement] checks. */
data class DeviceCaps(
    val hasTelephony: Boolean = false,
    val hasRoot: Boolean = true,
    val hasFreezer: Boolean = true,
)

data class ItemState(
    val item: OptimizationItem,
    val status: ItemStatus,
    /** Tweak key → value read from the device (ABSENT when its package is not installed). */
    val values: Map<String, String>,
)

class OptimizationRepository(
    private val context: Context,
    private val shell: ShellManager,
    private val items: List<OptimizationItem> = OptimizationCatalog.items,
    private val hasTelephony: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    profileId: String? = null,
) {
    private val snapshots = context.getSharedPreferences("opt_snapshots", Context.MODE_PRIVATE)
    private val prefs = context.getSharedPreferences("opt_prefs", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    /** Items the user turned on: what "reapply at boot" re-applies. */
    var wanted: Set<String>
        get() = prefs.getStringSet(KEY_WANTED, emptySet()).orEmpty()
        private set(v) {
            prefs.edit { putStringSet(KEY_WANTED, v) }
            ChargerWakeJob.schedule(context)
        }

    init {
        // Once: what an older item covered keeps being applied by the item that took it over.
        if (!prefs.getBoolean(KEY_WANTED_MIGRATED, false)) {
            prefs.edit {
                putStringSet(KEY_WANTED, migrateWanted(wanted))
                putBoolean(KEY_WANTED_MIGRATED, true)
            }
        }
    }

    /**
     * Tweaks this device ignored right after being applied (e.g. `set-standby-bucket` on a
     * priv-app of the Konkr Pocket Advance): left out of the status so the item can read as applied.
     * A mark goes once its tweak reads as applied, and never hides a whole item, see [applicableTweaks].
     */
    private var ineffective: Set<String>
        get() = prefs.getStringSet(KEY_INEFFECTIVE, emptySet()).orEmpty()
        set(v) = prefs.edit { putStringSet(KEY_INEFFECTIVE, v) }

    var reapplyAtBoot: Boolean
        get() = prefs.getBoolean(KEY_REAPPLY, true)
        set(v) = prefs.edit { putBoolean(KEY_REAPPLY, v) }

    /** Display color saturation, 1.0 = stock. SurfaceFlinger forgets it on reboot. */
    var saturation: Float
        get() = prefs.getFloat(KEY_SATURATION, 1f)
        private set(v) = prefs.edit { putFloat(KEY_SATURATION, v) }

    /** This model's display controls go to the panel in one matrix, not through SurfaceFlinger: see [PanelColor]. */
    private val panelScreens: String? = PanelColor.MODELS[profileId]
    val panelRoute: Boolean = panelScreens != null

    /** Android's Night Light goes through the matrix this route bypasses, so its tint is drawn here, as it changes. */
    val panelNightLight: Boolean get() = panelRoute && systemNightLight

    /** The display service is not the known one, or did not keep a matrix as sent: no color is written while the app lives. */
    val panelBlocked = MutableStateFlow(false)
    private val panelLock = Mutex()

    /**
     * A write began and its result never came (the app was killed, the shell died): what is on may not be what is saved.
     * On disk before the write; [ownsMatrix] counts it, so whatever puts the values back settles it. Holds the boot it
     * began in ([bootKey], then BOOT_COUNT), as the matrix does not outlive a restart: [panelOwed] drops one of an earlier boot.
     */
    private var panelPending: String?
        get() = prefs.getString(KEY_PANEL_PENDING, null)
        set(v) = prefs.edit(commit = true) { putString(KEY_PANEL_PENDING, v) }

    private suspend fun panelOwed(): Boolean = panelBusy || leftPending()

    private suspend fun leftPending(): Boolean {
        val began = panelPending ?: return false
        val now = bootKey()
        // The kernel's id could be read only one of the two times: the count both have tells.
        val same = began.substringBefore(' ') == now ||
            (began.startsWith(BOOT_BY_COUNT) != now.startsWith(BOOT_BY_COUNT) && began.substringAfter(' ') == "${bootCount()}")
        // Not one a write put there meanwhile.
        if (!same && panelPending == began) prefs.edit { remove(KEY_PANEL_PENDING) }
        return same
    }

    private val savedColor: PanelColor get() = PanelColor(saturation, blackLevel, contrast, warmTone, warmIntensity)

    /** What the page shows: the values asked for last, and the saved ones once nothing is waiting or being written. */
    val panelShown = MutableStateFlow(savedColor)

    /** Changes asked for since the last write began, as one; null: none. With the two counts, under [panelShown]'s monitor. */
    private var waiting: ((PanelColor) -> PanelColor)? = null
    @Volatile private var asked = 0
    @Volatile private var written = 0

    /** A change is waiting or being written: a newer one than the write that just ended, for who asked for that. */
    val panelBusy: Boolean get() = asked != written

    /** How the last write went, for the changes it took along. */
    private var lastWrite = true

    /** [waiting] starts with a change whose write failed: tried this second time only. */
    private var again = false

    /** One of those failed again and was given up with more waiting: said by the last write. */
    private var gaveUp = false

    /** What was asked for when the app was killed before it was written; [KEY_PANEL_ASKED] has it on disk meanwhile. */
    private var askedBefore: PanelColor? =
        if (panelPending != null) prefs.getString(KEY_PANEL_ASKED, null)?.let { PanelColor.parse(it) }
        // Killed between two writes: too late for a later start.
        else null.also { if (prefs.contains(KEY_PANEL_ASKED)) prefs.edit { remove(KEY_PANEL_ASKED) } }

    /**
     * All four values in one write, kept only when it took. One at a time, each built from what the last one kept. It
     * takes 0.2 to 0.3 s and a held key asks faster: the changes that come meanwhile wait together for one more write.
     * Not cancellable: the tile or the page can close between the write and its saving. Off the caller's thread, the
     * page's, as the pending write waits for the disk.
     */
    private suspend fun writePanel(change: (PanelColor) -> PanelColor): Boolean {
        ask(change)
        return withContext(NonCancellable + Dispatchers.IO) {
            panelLock.withLock {
                val (all, upTo, second) = synchronized(panelShown) { Triple(waiting, asked, again).also { waiting = null; again = false } }
                // Null: an earlier caller's write had this change too.
                if (all != null) {
                    var ok = false
                    try { ok = writeLocked(all) } finally { lastWrite = settle(all, upTo, ok, second) }
                }
                lastWrite
            }
        }
    }

    private fun ask(change: (PanelColor) -> PanelColor) = synchronized(panelShown) {
        waiting = waiting.then(change)
        val shown = change(if (panelBusy) panelShown.value else savedColor)
        asked++
        prefs.edit { putString(KEY_PANEL_ASKED, shown.format()) }
        panelShown.value = shown
    }

    private fun ((PanelColor) -> PanelColor)?.then(next: (PanelColor) -> PanelColor): (PanelColor) -> PanelColor =
        if (this == null) next else { c -> next(this(c)) }

    /** The write of [all] ended. Failed with newer changes waiting, it goes with them, unless this was its [second] try. */
    private fun settle(all: (PanelColor) -> PanelColor, upTo: Int, ok: Boolean, second: Boolean): Boolean = synchronized(panelShown) {
        written = upTo
        val newer = waiting
        if (newer != null) {
            if (!ok && second) gaveUp = true
            if (!ok && !second) { waiting = all.then(newer); again = true }
            return ok
        }
        prefs.edit { remove(KEY_PANEL_ASKED) }
        panelShown.value = savedColor
        (ok && !gaveUp).also { gaveUp = false }
    }

    /**
     * Puts the saved values on, in one try: a lost one stays pending for the next. The boot broadcast waits for this, so
     * a caller out of time no longer waits for the lock and starts no write; one begun is still saved. [asBootLeft]: a
     * boot that left our values off keeps them off, only Night Light's tint is drawn.
     */
    private suspend fun writeSaved(asBootLeft: Boolean = false): Boolean {
        val caller = currentCoroutineContext()
        return panelLock.withLock { withContext(NonCancellable + Dispatchers.IO) { writeLocked({ it }, asBootLeft) { caller.isActive } } }
    }

    private suspend fun writeLocked(change: (PanelColor) -> PanelColor, asBootLeft: Boolean = false, go: () -> Boolean = { true }): Boolean {
        // Night Light is changed elsewhere too (its schedule, tile and page): read for every write.
        if (panelNightLight) displayState()?.let { rememberWarm(it.nightLight, DisplayState.percentFor(it.kelvin)) } ?: return false
        // Asked here, under the lock: a change this waited for has put our values on, and one the app was killed with is to.
        val tintOnly = asBootLeft && (askedBefore == null || !leftPending()) && !restoreOnStart(true, reapplyAtBoot, prefs.getInt(KEY_MATRIX_BOOT, -1), bootCount())
        fun shown(c: PanelColor) = if (tintOnly) PanelColor(warm = c.warm, warmIntensity = c.warmIntensity) else c
        val saved = PanelColor(saturation, blackLevel, contrast, warmTone, warmIntensity)
        val owed = leftPending()
        // Android's own Night Light is not ours to bring back.
        val before = askedBefore?.takeIf { owed }?.let { if (systemNightLight) it.copy(warm = saved.warm, warmIntensity = saved.warmIntensity) else it }
        val want = change(before ?: saved)
        if (panelBlocked.value) {
            if (!shown(want).stock) return false
            // Nothing of ours is on: stock is already there.
            if (!owed && prefs.getInt(KEY_MATRIX_BOOT, -1) != bootCount()) return true.also { keep(want) }
        }
        val mark = "${bootKey()} ${bootCount()}"
        if (!go()) return false
        // Once: a write that ends the app is not tried at each start.
        if (askedBefore != null) synchronized(panelShown) { askedBefore = null; if (!panelBusy) prefs.edit { remove(KEY_PANEL_ASKED) } }
        panelPending = mark
        var sent = want
        var result = runPanel(shown(want).script(panelScreens.orEmpty()))
        val lost = result == PanelColor.LOST
        // Once, unless that is what was sent: what is on should be what is saved. A refused write left it off.
        if (want != saved && (lost || (result == PanelColor.REFUSED && !shown(saved).stock))) { sent = saved; result = runPanel(shown(saved).script(panelScreens.orEmpty())) }
        when (result) {
            PanelColor.OK -> { keep(sent); if (!tintOnly) markMatrixBoot(); panelPending = null }
            PanelColor.WRONG -> { keep(PanelColor(warmIntensity = saved.warmIntensity)); panelPending = null }
            // Off, as after a restart: values saved are written again by what puts them back.
            PanelColor.REFUSED -> panelPending = null
            // Nothing written this time; an earlier write may still be owed.
            PanelColor.UNKNOWN, PanelColor.FAILED -> if (!owed && !lost) panelPending = null
        }
        // A restore can change what is saved too; the page has it before it hears of the block.
        synchronized(panelShown) { if (!panelBusy) panelShown.value = savedColor }
        if (result == PanelColor.UNKNOWN || result == PanelColor.WRONG) panelBlocked.value = true
        return result == PanelColor.OK && sent == want
    }

    private fun keep(c: PanelColor) {
        saturation = c.saturation
        blackLevel = c.blackLevel
        contrast = c.contrast
        rememberWarm(c.warm, c.warmIntensity)
    }

    /** No result is [PanelColor.LOST], unless there was no shell to run it. */
    private suspend fun runPanel(script: String): String = try {
        PanelColor.result(shell.exec(Privilege.ROOT, script).output) ?: PanelColor.LOST
    } catch (e: NoBackendException) {
        PanelColor.FAILED
    } catch (e: Exception) {
        PanelColor.LOST
    }

    /** All of the display controls back to stock, on this route only. Night Light is Android's: its tint stays, unless nothing can be drawn. */
    suspend fun panelToStock(): Boolean = !panelRoute ||
        (!panelOwed() && if (panelNightLight) saturation == 1f && blackLevel == 0f && contrast == 1f else !ownsMatrix) ||
        writePanel { PanelColor(warm = it.warm && panelNightLight && !panelBlocked.value, warmIntensity = it.warmIntensity) }

    /** With nothing set there is no write to find out from: asks the display service, so the page can say it before a change. */
    suspend fun checkPanel() {
        if (panelRoute && !panelOwed() && !ownsMatrix && !panelBlocked.value) panelLock.withLock { if (runPanel(PanelColor.checkOnly(panelScreens.orEmpty())) == PanelColor.UNKNOWN) panelBlocked.value = true }
    }

    /** SurfaceFlinger's saturation call refuses the shell user: root only. */
    suspend fun setSaturation(v: Float): Boolean {
        if (panelRoute) return writePanel { it.copy(saturation = v) }
        val ok = runCatching { surfaceFlingerOk(shell.exec(Privilege.ROOT, saturationCmd(v))) }.getOrDefault(false)
        if (ok) saturation = v
        return ok
    }

    /** How much near-black is pushed to black, 0 = stock. SurfaceFlinger forgets it on reboot. */
    var blackLevel: Float
        get() = prefs.getFloat(KEY_BLACK_LEVEL, 0f)
        private set(v) = prefs.edit { putFloat(KEY_BLACK_LEVEL, v) }

    /** Same SurfaceFlinger permission as the saturation: root only. */
    suspend fun setBlackLevel(v: Float): Boolean {
        if (panelRoute) return writePanel { it.copy(blackLevel = v) }
        val ok = writeMatrix(v, contrast)
        if (ok) blackLevel = v
        if (ok) DisplayMatrixJob.schedule(context)
        return ok
    }

    /** Contrast around mid-grey, 1.0 = stock. Shares the black level's matrix. */
    var contrast: Float
        get() = prefs.getFloat(KEY_CONTRAST, 1f)
        private set(v) = prefs.edit { putFloat(KEY_CONTRAST, v) }

    suspend fun setContrast(v: Float): Boolean {
        if (panelRoute) return writePanel { it.copy(contrast = v) }
        val ok = writeMatrix(blackLevel, v)
        if (ok) contrast = v
        if (ok) DisplayMatrixJob.schedule(context)
        return ok
    }

    /** Ours with the warm tint on top (Android's Night Light or our own), so moving a slider does not turn it off. */
    private suspend fun writeMatrix(c: Float, g: Float, own: FloatArray? = ownWarm): Boolean = runCatching {
        val w = if (systemNightLight) displayState()?.warm else own
        surfaceFlingerOk(shell.exec(Privilege.ROOT, colorMatrixCmd(c, g, w))).also { if (it) markMatrixBoot() }
    }.getOrDefault(false)

    /** Read as shell: Shizuku is enough for these settings. */
    suspend fun displayState(): DisplayState? =
        runCatching { shell.exec(Privilege.SHELL, DisplayState.COMMAND) }.getOrNull()?.takeIf { it.ok }?.let { DisplayState.parse(it.output) }

    /**
     * Android has its own Night Light here (`config_nightDisplayAvailable`), with its schedule and
     * tile: the warm tone drives it. Without it (Pocket DMG, Pocket S, Pocket ACE) Pocket Nuts draws the tint itself.
     */
    val systemNightLight: Boolean by lazy {
        val res = android.content.res.Resources.getSystem()
        val id = res.getIdentifier("config_nightDisplayAvailable", "bool", "android")
        id != 0 && runCatching { res.getBoolean(id) }.getOrDefault(false)
    }

    /** Warm tone on, as last set here or read from Android's Night Light (kept for the backup). */
    var warmTone: Boolean
        get() = prefs.getBoolean(KEY_WARM, false)
        private set(v) = prefs.edit { putBoolean(KEY_WARM, v) }

    /** 0-100 % over Android's Night Light range, see [DisplayState.kelvinFor]. */
    var warmIntensity: Int
        get() = prefs.getInt(KEY_WARM_INTENSITY, DisplayState.DEFAULT_PERCENT)
        private set(v) = prefs.edit { putInt(KEY_WARM_INTENSITY, v) }

    /** Our own tint, only where Android has no Night Light. */
    private val ownWarm: FloatArray? get() = if (!systemNightLight && warmTone) DisplayState.tint(DisplayState.kelvinFor(warmIntensity)) else null

    /**
     * Where Android has Night Light, switches it through its setting (Shizuku is enough; Android fades
     * it over 3 s) and sets the temperature through its service with root (see [setNightLightKelvin]);
     * else our own tint in the root matrix, composed with black level and contrast.
     */
    suspend fun setWarm(on: Boolean, intensity: Int): Boolean {
        if (panelRoute && !panelNightLight) return writePanel { it.copy(warm = on, warmIntensity = intensity) }
        if (!panelNightLight) return writeWarm(on, intensity)
        // As in [writePanel]: of what is asked during a write only the last one follows, also with the page gone.
        val mine = warmAsked.incrementAndGet()
        return withContext(NonCancellable + Dispatchers.IO) {
            warmLock.withLock { if (mine != warmAsked.get()) true else try { writeWarm(on, intensity) } finally { warmWritten = mine } }
        }
    }

    private val warmLock = Mutex()
    private val warmAsked = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var warmWritten = 0

    /** [panelBusy], or a newer warm tone is on its way to Android's setting and the panel. */
    val warmBusy: Boolean get() = panelBusy || warmAsked.get() != warmWritten

    private suspend fun writeWarm(on: Boolean, intensity: Int): Boolean {
        val ok = if (systemNightLight) {
            val k = DisplayState.kelvinFor(intensity)
            val applied = setNightLightKelvin(k)
            runCatching {
                shell.exec(
                    Privilege.SHELL,
                    (if (applied) "" else "settings put secure night_display_color_temperature $k; ") +
                        "settings put secure night_display_activated ${if (on) 1 else 0}",
                ).ok
            }.getOrDefault(false)
        } else {
            val warm = if (on) DisplayState.tint(DisplayState.kelvinFor(intensity)) else null
            writeMatrix(blackLevel, contrast, warm)
        }
        if (ok) rememberWarm(on, intensity)
        if (ok && !systemNightLight) DisplayMatrixJob.schedule(context)
        if (ok && panelNightLight) return writeSaved()
        return ok
    }

    /**
     * Android only applies a temperature written to its setting when it differs from the last one set
     * through its own API (until then, never), so the setting alone often leaves the old tint. The
     * API call needs CONTROL_DISPLAY_COLOR_TRANSFORMS, which shell lacks: root only. Reading the
     * temperature back checks the transaction codes on this Android version.
     */
    private suspend fun setNightLightKelvin(k: Int): Boolean = nightApiCalls && runCatching {
        val r = shell.exec(Privilege.ROOT, "service call color_display $NIGHT_SET_TEMP i32 $k >/dev/null; service call color_display $NIGHT_GET_TEMP")
        parcelInt(r.output) == k
    }.getOrDefault(false)

    /** Android takes a new intensity from us here; without root only its own Night Light page sets it. */
    val canSetWarmIntensity: Boolean get() = !systemNightLight || nightApiCalls

    private val nightApiCalls: Boolean get() = shell.status.value.hasRoot && sdkInt in NIGHT_CODES_SDK

    /** Keeps what Android's Night Light shows, so the backup has it. */
    fun rememberWarm(on: Boolean, intensity: Int) {
        warmTone = on
        warmIntensity = intensity
    }

    /** Warm tone now: Android's Night Light is read fresh, as its schedule and tile change it on their own. */
    suspend fun currentWarm(): Pair<Boolean, Int> {
        if (systemNightLight) displayState()?.let { rememberWarm(it.nightLight, DisplayState.percentFor(it.kelvin)) }
        return warmTone to warmIntensity
    }

    /**
     * Night Light, Extra dim, color correction and inversion set the same SurfaceFlinger matrix, so
     * toggling one of them wipes the black level and contrast. Puts them back with Night Light's tint
     * composed in; no-op at stock. While Extra dim, inversion or correction is on, its matrix stays
     * (built from values we do not read, and writing ours would undo it): ours comes back when it is off.
     */
    suspend fun reapplyColorMatrix() {
        // The system's matrix does not reach this panel, so there is none to wait for.
        if (panelRoute) {
            if (panelOwed() || ownsMatrix) writeSaved()
            return
        }
        if (!ownsMatrix) return
        val state = displayState()
        if (state?.keepsSystemMatrix == true) return
        val warm = if (systemNightLight) state?.warm else ownWarm
        runCatching { shell.exec(Privilege.ROOT, colorMatrixCmd(blackLevel, contrast, warm)) }
            .getOrNull()?.takeIf { surfaceFlingerOk(it) }?.let { markMatrixBoot() }
    }

    private fun bootCount() = android.provider.Settings.Global.getInt(resolver, android.provider.Settings.Global.BOOT_COUNT, 0)

    private fun markMatrixBoot() = prefs.edit { putInt(KEY_MATRIX_BOOT, bootCount()) }

    /**
     * App start: after a force-stop or an in-app update the matrix could be gone (and its job was
     * cancelled with the process) until Tweaks was opened. Puts it back as Tweaks does; see [restoreOnStart].
     * With [panelNightLight], also after each of its changes: its tint is always drawn, our values only when they are to
     * be on in this boot. False when that did not reach the panel.
     */
    suspend fun restoreMatrixOnStart(): Boolean {
        if (panelNightLight) return writeSaved(asBootLeft = true)
        if ((panelRoute && panelOwed()) || restoreOnStart(ownsMatrix, reapplyAtBoot, prefs.getInt(KEY_MATRIX_BOOT, -1), bootCount())) reapplyColorMatrix()
        return true
    }

    /** This boot's re-apply has not run yet and will write the color, last: app start must not go before it. */
    val colorWaitsForBoot: Boolean
        get() = panelRoute && reapplyAtBoot && bootCount().let { it != prefs.getInt(KEY_REAPPLIED_BOOT, -1) && it != prefs.getInt(KEY_MATRIX_BOOT, -1) }

    /** A black level, contrast or our own warm tone is set (saturation and an unsettled write too where [panelRoute]; always with [panelNightLight], which can change by itself): it has to be kept on. */
    val ownsMatrix: Boolean get() = blackLevel != 0f || contrast != 1f || ownWarm != null || (panelRoute && (saturation != 1f || panelPending != null || systemNightLight))

    /** Anything to put back after a reboot. */
    val hasBootWork: Boolean get() = wanted.isNotEmpty() || saturation != 1f || ownsMatrix

    /** Reads every tweak of [subset] in one shell round trip. */
    suspend fun status(subset: List<OptimizationItem> = items): List<ItemState> {
        val tweaks = subset.flatMap { it.tweaks }
        val r = shell.exec(Privilege.SHELL, statusScript(tweaks, sdkInt), timeoutMs = 60_000)
        check(r.ok) { r.output }
        val values = parseStatus(r.output, tweaks)
        val took = tookAfterAll(tweaks, values, ineffective)
        if (took.isNotEmpty()) ineffective = ineffective - took
        val caps = DeviceCaps(
            hasTelephony = hasTelephony,
            hasRoot = shell.status.value.hasRoot,
            hasFreezer = parseFreezerSupport(r.output),
        )
        return subset.map { item ->
            val v = item.tweaks.associate { it.key to (values[it.key] ?: "") }
            ItemState(item, statusOf(item, v, caps, ineffective), v)
        }
    }

    suspend fun apply(item: OptimizationItem): Boolean {
        val current = status(listOf(item)).single()
        if (current.status == ItemStatus.UNAVAILABLE) return false
        val applicable = applicableTweaks(item, current.values, ineffective)
        // Snapshot only the first time, so re-applying never overwrites the original value. A tweak
        // already applied before gets none, so undo goes to the stock default.
        snapshots.edit {
            newSnapshots(applicable, current.values, snapshots.all.keys).forEach { (k, v) -> putString(k, v) }
        }
        if (applicable.isEmpty()) return true.also { wanted = wanted + item.id }
        val ok = shell.exec(Privilege.SHELL, applicable.joinToString("\n") { it.applyCmd() }).ok
        if (ok) {
            // Only what really applied is re-applied at boot.
            val before = wanted
            wanted = before + item.id
            // Remember what the device silently ignored so it does not keep the item "partial".
            val after = status(listOf(item)).single().values
            val ignored = applicable.filter { !it.isApplied(after[it.key].orEmpty()) }.map { it.key }
            // Nothing took: failed, and no boot turns on by surprise what the user saw fail.
            if (ignored.size == applicable.size) {
                if (item.id !in before) wanted = wanted - item.id
                return false
            }
            if (ignored.isNotEmpty()) ineffective = ineffective + ignored
        }
        return ok
    }

    suspend fun undo(item: OptimizationItem): Boolean {
        val current = status(listOf(item)).single()
        // Undo every tweak, including those marked ineffective, and forget the marks.
        val applicable = applicableTweaks(item, current.values)
        wanted = wanted - item.id
        ineffective = ineffective - item.tweaks.map { it.key }.toSet()
        if (applicable.isEmpty()) return true
        val script = applicable.joinToString("\n") { it.undoCmd(snapshots.getString(it.key, null)) }
        val ok = shell.exec(Privilege.SHELL, script).ok
        if (ok) snapshots.edit { applicable.forEach { remove(it.key) } }
        return ok
    }

    /** Reboot-only items' status before the user first changed them in this boot, see [RebootPending]. */
    suspend fun rebootBase(): Map<String, ItemStatus> =
        RebootPending.base(prefs.getString(KEY_REBOOT_BOOT, null), bootKey(), prefs.getStringSet(KEY_REBOOT_BASE, emptySet()).orEmpty())

    /** Called by the page before the user's own change; the boot re-apply does not, see [RebootPending]. */
    suspend fun noteChange(item: OptimizationItem, before: ItemStatus) {
        if (!item.needsReboot) return
        val base = RebootPending.noted(rebootBase(), item.id, before)
        prefs.edit {
            putString(KEY_REBOOT_BOOT, bootKey())
            putStringSet(KEY_REBOOT_BASE, RebootPending.encode(base))
        }
    }

    /**
     * This boot: the kernel's boot_id, which only a real boot changes (a framework restart raises BOOT_COUNT
     * too). Read by the app, else by its shell, else BOOT_COUNT. Once per process: neither changes while it lives.
     */
    @Volatile private var bootKey: String? = null

    private suspend fun bootKey(): String = bootKey ?: run {
        val id = RebootPending.bootId(runCatching { java.io.File(RebootPending.BOOT_ID).readText() }.getOrNull())
            ?: RebootPending.bootId(runCatching { shell.exec(Privilege.SHELL, "cat ${RebootPending.BOOT_ID}") }.getOrNull()?.takeIf { it.ok }?.output)
        android.util.Log.i("PocketNutsOpt", "reboot offer keyed by ${if (id != null) "boot_id" else "BOOT_COUNT"}")
        (id ?: "$BOOT_BY_COUNT${bootCount()}").also { bootKey = it }
    }

    /** When the user's last change ended (elapsed realtime): the reboot waits [RebootPending.SETTLE_MS] after it. */
    @Volatile var lastChangeAt = 0L

    fun want(item: OptimizationItem) {
        wanted = wanted + item.id
    }

    /**
     * Once per boot: at BOOT_COMPLETED with xsu or root, or else the first time the app has access
     * afterwards (Shizuku only starts after the user taps Start, long after the boot broadcast).
     * Null when there was nothing to do.
     */
    suspend fun reapplyOncePerBoot(): Int? = reapplyLock.withLock {
        if (!reapplyAtBoot || !hasBootWork) return null
        val boot = android.provider.Settings.Global.getInt(resolver, android.provider.Settings.Global.BOOT_COUNT, 0)
        if (prefs.getInt(KEY_REAPPLIED_BOOT, -1) == boot) return null
        val n = reapplyWanted()
        if (saturation != 1f && !panelRoute) runCatching { shell.exec(Privilege.ROOT, saturationCmd(saturation)) }
        reapplyColorMatrix()
        prefs.edit { putInt(KEY_REAPPLIED_BOOT, boot) }
        android.util.Log.i("PocketNutsOpt", "re-applied $n of ${wanted.size} wanted item(s) for boot $boot")
        n
    }

    /** The app opening fires two refreshes at once; only one may re-apply. */
    private val reapplyLock = Mutex()

    /**
     * Optimizations from an imported file: each one not on yet is applied the usual way (snapshot
     * for undo, kept only if it took). Returns how many could not be applied here.
     */
    suspend fun importSettings(
        ids: Set<String>, saturation: Float, blackLevel: Float, contrast: Float, reapplyAtBoot: Boolean,
        warmTone: Boolean? = null, warmIntensity: Int? = null,
    ): Int {
        this.reapplyAtBoot = reapplyAtBoot
        val failed = items.filter { it.id in ids && it.id !in wanted }.count { !runCatching { apply(it) }.getOrDefault(false) }
        if (saturation != this.saturation) setSaturation(saturation)
        if (contrast != this.contrast) setContrast(contrast)
        if (blackLevel != this.blackLevel) setBlackLevel(blackLevel)
        // Where Android has Night Light, the file's values go to its settings.
        warmFromFile(warmTone, warmIntensity)?.let { if (currentWarm() != it) setWarm(it.first, it.second) }
        return failed
    }

    val wantsTheaterMode: Boolean get() = THEATER_ITEM in wanted

    /** Android turns theater mode off when the power button wakes the device: on again while the user wants it. */
    suspend fun rearmTheaterMode() {
        val on = android.provider.Settings.Global.getInt(resolver, THEATER_MODE, 0) == 1
        if (!needsRearm(wanted, on) || !shell.refresh().hasShell) return
        val item = items.first { it.id == THEATER_ITEM }
        shell.exec(Privilege.SHELL, item.tweaks.joinToString("\n") { it.applyCmd() })
        // Turned off in the app while the command ran: its undo must win.
        if (!wantsTheaterMode) undo(item)
    }

    /** Re-applies what the user turned on, skipping what is still applied. */
    suspend fun reapplyWanted(): Int {
        val targets = items.filter { it.id in wanted }
        if (targets.isEmpty()) return 0
        val drifted = status(targets).filter { it.status == ItemStatus.PARTIAL || it.status == ItemStatus.NOT_APPLIED }
        drifted.forEach { apply(it.item) }
        return drifted.size
    }

    companion object {
        private const val KEY_WANTED = "wanted"
        private const val THEATER_ITEM = "no_charger_wake"
        internal const val THEATER_MODE = "theater_mode_on"

        /** False once the setting is back on, so the job's own write does not make it write again. */
        internal fun needsRearm(wanted: Set<String>, on: Boolean) = THEATER_ITEM in wanted && !on
        private const val KEY_WANTED_MIGRATED = "wanted_migrated_keep_ram"

        /**
         * "Disable unneeded apps" used to turn off Qualcomm's memory power saver too; it is now "Keep all
         * RAM after sleep", wanted wherever the older item was, so the next re-apply turns it on.
         */
        internal fun migrateWanted(wanted: Set<String>): Set<String> =
            if ("disable_apps" in wanted) wanted + "keep_ram" else wanted
        private const val KEY_SATURATION = "saturation"

        /** Transaction 1022 = setSaturation; `toString` keeps the '.' whatever the locale. */
        /**
         * `service call` exits 0 even when refused: taken is "Result: Parcel(NULL)"; refused is
         * "Parcel(Error ... Operation not permitted)"; a root helper that ran nothing prints nothing.
         */
        internal fun surfaceFlingerOk(r: com.brumeh.pocketnuts.shell.ShellResult) = r.ok && "Parcel(" in r.output && "Error" !in r.output

        internal fun saturationCmd(v: Float) = "service call SurfaceFlinger 1022 f $v"
        private const val KEY_BLACK_LEVEL = "black_level"
        private const val KEY_CONTRAST = "contrast"

        /** sRGB 0.5 in linear light: the contrast pivot. */
        internal const val MID_GREY = 0.214f

        /**
         * Transaction 1015 = setColorTransform, a column-major 4x4 matrix, applied in linear light.
         * Black level c first: (in - c) / (1 - c), so white stays white and everything under c turns
         * black; then contrast g around mid-grey: (x - P) * g + P, with P the linear value of sRGB 0.5
         * (pivoting on linear 0.5 darkened almost the whole image on the Pocket Vert). Both are one
         * scale and one offset per channel. The
         * Qualcomm HWC applies it in the display hardware (layers stay DEVICE, Pocket Vert). It is the
         * matrix Night Light, color inversion and color correction use too: the last one set wins.
         * `i32 0` puts the identity back.
         */
        internal fun colorMatrixCmd(c: Float, g: Float = 1f, warm: FloatArray? = null): String {
            if (c <= 0f && g == 1f && warm == null) return "service call SurfaceFlinger 1015 i32 0"
            val k = g / (1f - c)
            val t = -c / (1f - c) * g + MID_GREY * (1f - g)
            // Night Light after ours, like the system's: each channel's scale and offset times its tint.
            val w = warm ?: floatArrayOf(1f, 1f, 1f)
            val m = listOf(k * w[0], 0f, 0f, 0f, 0f, k * w[1], 0f, 0f, 0f, 0f, k * w[2], 0f, t * w[0], t * w[1], t * w[2], 1f)
            return "service call SurfaceFlinger 1015 i32 1 " + m.joinToString(" ") { "f $it" }
        }
        private const val KEY_INEFFECTIVE = "ineffective"
        private const val FREEZER_KEY = "freezer"

        internal fun newSnapshots(
            tweaks: List<Tweak>,
            values: Map<String, String>,
            existing: Set<String>,
        ): Map<String, String> = tweaks
            .filter { it.key !in existing && !it.isApplied(values[it.key].orEmpty()) }
            .associate { it.key to values[it.key].orEmpty() }

        /**
         * [ineffective] only leaves tweaks out next to others that work. With all of them marked the marks
         * do not count: the item stays listed, so it can be tried again or turned off.
         */
        internal fun applicableTweaks(
            item: OptimizationItem,
            values: Map<String, String>,
            ineffective: Set<String> = emptySet(),
        ): List<Tweak> {
            val usable = item.tweaks.filter { t ->
                val v = values[t.key]
                v != ABSENT && !(v != null && t.isNotApplicable(v))
            }
            return usable.filter { it.key !in ineffective }.ifEmpty { usable }
        }

        /** Marked [ineffective], but read as applied now. */
        internal fun tookAfterAll(tweaks: List<Tweak>, values: Map<String, String>, ineffective: Set<String>): Set<String> =
            tweaks.filter { it.key in ineffective && it.isApplied(values[it.key].orEmpty()) }.map { it.key }.toSet()
        private const val KEY_REAPPLY = "reapply_at_boot"
        private const val KEY_REAPPLIED_BOOT = "reapplied_boot"
        private const val KEY_PANEL_PENDING = "panel_pending_boot"
        private const val KEY_PANEL_ASKED = "panel_asked"
        private const val BOOT_BY_COUNT = "count:"
        private const val KEY_MATRIX_BOOT = "matrix_boot"
        private const val KEY_REBOOT_BOOT = "reboot_base_boot_id"
        private const val KEY_REBOOT_BASE = "reboot_base"
        /** IColorDisplayManager: setNightDisplayColorTemperature, getNightDisplayColorTemperature. */
        private const val NIGHT_SET_TEMP = 9
        private const val NIGHT_GET_TEMP = 8
        /** Where AOSP's IColorDisplayManager.aidl has them in that place: Android 10 to 16. Newer: not called. */
        private val NIGHT_CODES_SDK = 29..36

        /** A file without warm tone values (written before they existed) leaves the current one alone. */
        internal fun warmFromFile(on: Boolean?, intensity: Int?): Pair<Boolean, Int>? =
            on?.let { it to (intensity ?: DisplayState.DEFAULT_PERCENT).coerceIn(0, 100) }

        /** The int a `service call` returned, from "Result: Parcel(00000000 00000d0b ...)"; null on an exception reply. */
        internal fun parcelInt(output: String): Int? =
            Regex("""Parcel\(\s*([0-9a-fA-F]{8})\s+([0-9a-fA-F]{8})""").find(output)
                ?.takeIf { it.groupValues[1] == "00000000" }?.groupValues?.get(2)?.toLong(16)?.toInt()

        private const val KEY_WARM = "warm_tone"
        private const val KEY_WARM_INTENSITY = "warm_intensity"

        /**
         * Whether app start puts the matrix back: when one is set and it was written during this boot
         * (the process was killed since), or on a new boot when the user wants settings re-applied
         * after a reboot (the boot re-apply does the same; with it off, a new boot stays stock).
         */
        internal fun restoreOnStart(owns: Boolean, reapplyAtBoot: Boolean, writtenInBoot: Int, boot: Int): Boolean =
            owns && (writtenInBoot == boot || reapplyAtBoot)

        internal fun statusScript(tweaks: List<Tweak>, sdkInt: Int): String = buildString {
            appendLine("I=\$(pm list packages --user 0)")
            appendLine("U=\$(pm list packages -u --user 0)")
            appendLine("D=\$(pm list packages -d --user 0)")
            // With uids: an app's shared-uid members (see UninstallAppTweak).
            appendLine("UU=\$(pm list packages -U -u --user 0)")
            // cgroup v2 freezer: kernel 5.x has it (DMG, Vert), the KPA's 4.14 does not.
            appendLine("[ -e /sys/fs/cgroup/uid_0/cgroup.freeze ] && echo $FREEZER_KEY'|1' || echo $FREEZER_KEY'|0'")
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

        /** Reads the `freezer|0/1` line the status script prints; unknown counts as supported. */
        internal fun parseFreezerSupport(output: String): Boolean =
            output.replace("\r", "").lineSequence()
                .firstOrNull { it.startsWith("$FREEZER_KEY|") }
                ?.substringAfter('|')?.trim() != "0"

        internal fun statusOf(
            item: OptimizationItem,
            values: Map<String, String>,
            caps: DeviceCaps = DeviceCaps(),
            ineffective: Set<String> = emptySet(),
        ): ItemStatus {
            val met = when (item.requirement) {
                Requirement.NONE -> true
                Requirement.NO_TELEPHONY -> !caps.hasTelephony
                Requirement.ROOT -> caps.hasRoot
                Requirement.CGROUP_FREEZER -> caps.hasFreezer
            }
            if (!met) return ItemStatus.UNAVAILABLE
            val applicable = applicableTweaks(item, values, ineffective)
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

/**
 * The system's own matrix features that clash with ours (SurfaceFlinger keeps one matrix, the last
 * write wins): Night Light with its temperature, Extra dim, and color inversion or correction. Also
 * Night Light's schedule, to show it. Read as shell from secure settings.
 */
data class DisplayState(
    val nightLight: Boolean,
    val kelvin: Int,
    val extraDim: Boolean,
    /** Night Light's schedule: 0 none, 1 custom times, 2 sunset to sunrise. */
    val autoMode: Int = 0,
    /** Custom times, ms since midnight. */
    val startMs: Int = DEFAULT_START_MS,
    val endMs: Int = DEFAULT_END_MS,
    /** Color inversion or color correction is on: it replaces our matrix while on. */
    val colorOverride: Boolean = false,
) {
    /** Night Light's per-channel tint (R, G, B), or null while it is off. */
    val warm: FloatArray? get() = if (nightLight) tint(kelvin) else null

    /** Extra dim, inversion or correction is on: its matrix stays, and ours comes back when it is off. */
    val keepsSystemMatrix: Boolean get() = extraDim || colorOverride

    companion object {
        const val COMMAND = "settings get secure night_display_activated; settings get secure night_display_color_temperature; " +
            "settings get secure reduce_bright_colors_activated; settings get secure night_display_auto_mode; " +
            "settings get secure night_display_custom_start_time; settings get secure night_display_custom_end_time; " +
            "settings get secure accessibility_display_inversion_enabled; settings get secure accessibility_display_daltonizer_enabled"

        /** The settings above, watched while the Display card is open. */
        val KEYS = listOf(
            "night_display_activated", "night_display_color_temperature", "night_display_auto_mode",
            "night_display_custom_start_time", "night_display_custom_end_time",
            "accessibility_display_inversion_enabled", "accessibility_display_daltonizer_enabled",
        )

        /** Settings whose change makes the system write the whole matrix: ours is put back after each ([DisplayMatrixJob]). */
        val MATRIX_KEYS = listOf(
            "night_display_activated", "night_display_color_temperature", "reduce_bright_colors_activated",
            "accessibility_display_inversion_enabled", "accessibility_display_daltonizer_enabled",
        )

        /** AOSP's default and range (config.xml), the same on every unit read. */
        const val DEFAULT_K = 2850
        private const val MIN_K = 2596
        private const val MAX_K = 4082
        /** [DEFAULT_K] as an intensity. */
        const val DEFAULT_PERCENT = 83
        /** AOSP's default custom schedule, 22:00 to 07:00. */
        private const val DEFAULT_START_MS = 22 * 3_600_000
        private const val DEFAULT_END_MS = 7 * 3_600_000

        /** Intensity as in Android's own slider: linear over the range, 0 % = [MAX_K], 100 % = [MIN_K]. */
        fun kelvinFor(percent: Int): Int = (MAX_K - percent.coerceIn(0, 100) * (MAX_K - MIN_K) / 100.0).roundToInt()

        fun percentFor(kelvin: Int): Int = ((MAX_K - kelvin.coerceIn(MIN_K, MAX_K)) * 100.0 / (MAX_K - MIN_K)).roundToInt()

        fun parse(output: String): DisplayState {
            val v = output.lines().map { it.trim() }
            return DisplayState(
                nightLight = v.getOrNull(0) == "1",
                kelvin = v.getOrNull(1)?.toIntOrNull() ?: DEFAULT_K,
                extraDim = v.getOrNull(2) == "1",
                autoMode = v.getOrNull(3)?.toIntOrNull() ?: 0,
                startMs = v.getOrNull(4)?.toIntOrNull() ?: DEFAULT_START_MS,
                endMs = v.getOrNull(5)?.toIntOrNull() ?: DEFAULT_END_MS,
                colorOverride = v.getOrNull(6) == "1" || v.getOrNull(7) == "1",
            )
        }

        /** ColorDisplayService's fit, `c0*K² + c1*K + c2` per channel; red stays 1. */
        fun tint(kelvin: Int): FloatArray {
            val k = kelvin.coerceIn(MIN_K, MAX_K).toDouble()
            fun ch(c0: Double, c1: Double, c2: Double) = (c0 * k * k + c1 * k + c2).toFloat()
            return floatArrayOf(
                1f,
                ch(-0.00000000962353339, 0.000153045476, 0.390782778),
                ch(-0.0000000189359041, 0.000302412211, -0.198650895),
            )
        }
    }
}
