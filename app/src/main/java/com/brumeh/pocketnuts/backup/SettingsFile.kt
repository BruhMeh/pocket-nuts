package com.brumeh.pocketnuts.backup

import com.brumeh.pocketnuts.debloat.DebloatRules
import com.brumeh.pocketnuts.optimize.BLACK_LEVEL_MAX
import com.brumeh.pocketnuts.optimize.CONTRAST_MAX
import com.brumeh.pocketnuts.optimize.CONTRAST_MIN
import com.brumeh.pocketnuts.tdp.ChargeLimit
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.PcGames
import com.brumeh.pocketnuts.tdp.TdpSettings
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Exported settings, a file the user keeps, moves to a new device or shares. Its shape is a
 * contract: add fields with defaults, never rename or repurpose one; a breaking change raises
 * [VERSION], and older apps refuse the file instead of misreading it.
 */
@Serializable
data class SettingsFile(
    /** Required in the file, so any other JSON is refused instead of read as empty settings. */
    @Required val format: String = FORMAT,
    @Required val version: Int = VERSION,
    /** Pocket Nuts version that wrote it. */
    val app: String = "",
    /** `ro.product.device` of the device that wrote it: clock limits only fit that model. */
    val device: String = "",
    val performance: TdpSettings = TdpSettings(),
    /** Profile key → Windows game title, so PC game profiles keep their names. */
    val pcGames: Map<String, String> = emptyMap(),
    val optimizations: OptimizationSettings = OptimizationSettings(),
) {
    companion object {
        const val FORMAT = "pocket-nuts-settings"
        /** 2: the overlay's Mini level and its position per orientation (an older app cannot read Mini). 1 still reads. */
        const val VERSION = 2
    }
}

@Serializable
data class OptimizationSettings(
    /** Ids of the optimizations turned on. */
    val wanted: Set<String> = emptySet(),
    val saturation: Float = 1f,
    val blackLevel: Float = 0f,
    val contrast: Float = 1f,
    val reapplyAtBoot: Boolean = true,
    /** Warm tone; where Android has Night Light, its on/off and intensity. Null in older files: left as it is. */
    val warmTone: Boolean? = null,
    /** 0-100 %, 83 = Android's default 2850 K. */
    val warmIntensity: Int? = null,
)

object SettingsBackup {
    private val json = Json {
        prettyPrint = true
        // Every field written, so the file reads on its own and a later default change cannot alter it.
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(file: SettingsFile): String = json.encodeToString(SettingsFile.serializer(), file)

    sealed interface Read {
        data class Ok(val file: SettingsFile) : Read
        data object NotSettings : Read
        data object TooNew : Read
    }

    fun decode(text: String): Read {
        val f = runCatching { json.decodeFromString(SettingsFile.serializer(), text) }.getOrNull()
        return when {
            f == null || f.format != SettingsFile.FORMAT -> Read.NotSettings
            f.version > SettingsFile.VERSION -> Read.TooNew
            else -> Read.Ok(f)
        }
    }

    /**
     * What the file may put on [device], checked like any input from outside:
     * - profile keys must be a package name, or `package/game.exe`, so a file cannot slip a path
     *   or a second line into session files;
     * - optimizations only from [knownOptimizations];
     * - the charge limit and display saturation inside the ranges the app offers;
     * - CPU and GPU limits only on the model that wrote them: policy ids, frequency steps and
     *   GPU levels differ between chips, so from another model every profile brings its AutoTDP, fan,
     *   overlay and refresh settings, and its clock limits stay the ones it has in [current], if any.
     */
    fun sanitize(file: SettingsFile, device: String, knownOptimizations: Set<String>, current: TdpSettings = TdpSettings()): SettingsFile {
        val sameModel = file.device == device
        fun caps(c: ClockCaps, mine: ClockCaps?) = (if (sameModel) c else c.copy(cpu = mine?.cpu.orEmpty(), gpuLevel = mine?.gpuLevel))
            .copy(watts = c.watts?.coerceIn(ClockCaps.MIN_WATTS, ClockCaps.MAX_WATTS))
        val p = file.performance
        return file.copy(
            performance = p.copy(
                fineVolume = p.fineVolume.coerceIn(0, 4),
                overlayLandscape = p.overlayLandscape?.clamped(),
                overlayPortrait = p.overlayPortrait?.clamped(),
                overlayScale = com.brumeh.pocketnuts.tdp.OverlaySize.clamp(p.overlayScale),
                default = caps(p.default, current.default),
                games = p.games.filterKeys(::isValidKey).mapValues { (key, c) -> caps(c, current.games[key]) },
                charge = p.charge.copy(limit = p.charge.limit.coerceIn(ChargeLimit.MIN, ChargeLimit.MAX)),
            ),
            pcGames = file.pcGames.filter { (k, title) -> isValidKey(k) && title.none(Char::isISOControl) },
            optimizations = file.optimizations.copy(
                // A file from before an item was split keeps what the older item covered.
                wanted = com.brumeh.pocketnuts.optimize.OptimizationRepository.migrateWanted(file.optimizations.wanted) intersect knownOptimizations,
                saturation = file.optimizations.saturation.coerceIn(0.5f, 1.5f),
                blackLevel = file.optimizations.blackLevel.coerceIn(0f, BLACK_LEVEL_MAX),
                contrast = file.optimizations.contrast.coerceIn(CONTRAST_MIN, CONTRAST_MAX),
                warmIntensity = file.optimizations.warmIntensity?.coerceIn(0, 100),
            ),
        )
    }

    fun isValidKey(key: String): Boolean {
        val (pkg, exe) = PcGames.split(key)
        return DebloatRules.isValidPackageName(pkg) &&
            (exe == null || (exe.isNotBlank() && exe.none { it == '/' || it.isISOControl() }))
    }
}
