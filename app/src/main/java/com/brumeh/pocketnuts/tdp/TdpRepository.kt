package com.brumeh.pocketnuts.tdp

import android.content.Context
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.shell.Privilege
import com.brumeh.pocketnuts.shell.ShellManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json

/** What the control loop did last. */
data class TdpRuntime(
    val running: Boolean = false,
    val foreground: String? = null,
    /** Package whose profile is applied, or null for the default caps. */
    val activeProfile: String? = null,
    /** Times something raised a clock above our cap since the service started. */
    val overrides: Int = 0,
)

/**
 * Per-game clock caps (M1/M2 of docs/PLANO_FASE2.md). Writes need root (xsu or su): uid shell
 * cannot touch cpufreq or KGSL.
 */
class TdpRepository(context: Context, private val shell: ShellManager, private val probe: HardwareProbe) {
    private val prefs = context.getSharedPreferences("tdp", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val json = Json { ignoreUnknownKeys = true }

    private val _settings = MutableStateFlow(
        prefs.getString(KEY_SETTINGS, null)
            ?.let { runCatching { json.decodeFromString(TdpSettings.serializer(), it) }.getOrNull() }
            ?: TdpSettings(),
    )
    val settings: StateFlow<TdpSettings> = _settings.asStateFlow()

    private val _runtime = MutableStateFlow(TdpRuntime())
    val runtime: StateFlow<TdpRuntime> = _runtime.asStateFlow()

    /** Clock tables, read once: they never change at runtime. */
    private var hw: HardwareSnapshot? = null

    suspend fun hardware(): HardwareSnapshot? = hw ?: probe.read()?.also { hw = it }

    fun update(transform: (TdpSettings) -> TdpSettings) {
        val s = _settings.updateAndGet(transform)
        prefs.edit { putString(KEY_SETTINGS, json.encodeToString(TdpSettings.serializer(), s)) }
    }

    /**
     * Survives a killed service, so the clocks can still be handed back; dropped after a reboot
     * (sysfs resets anyway) and when control stops.
     */
    private var state: ControlState
        get() = prefs.getString(KEY_STATE, null)
            ?.takeIf { prefs.getInt(KEY_STATE_BOOT, -1) == bootCount() }
            ?.let { runCatching { json.decodeFromString(ControlState.serializer(), it) }.getOrNull() }
            ?: ControlState()
        set(v) = prefs.edit {
            putString(KEY_STATE, json.encodeToString(ControlState.serializer(), v))
            putInt(KEY_STATE_BOOT, bootCount())
        }

    private fun bootCount(): Int = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0)

    /** One control step: find the game in front, apply its caps, follow or re-assert raises. */
    suspend fun cycle() {
        val hw = hardware() ?: return
        val r = shell.exec(Privilege.ROOT, readScript(ClockPlan.nodes(hw)), timeoutMs = 10_000)
        if (!r.ok) return
        val lines = r.output.lineSequence()
        val fg = lines.firstOrNull { it.startsWith("fg|") }?.let { ClockPlan.parseForeground(it) }
        val current = lines.filter { it.startsWith("v|") }
            .associate { it.removePrefix("v|").substringBefore('|') to it.substringAfterLast('|').trim() }

        val settings = _settings.value
        val profile = fg?.takeIf { it in settings.games }
        val before = state.takeIf { it.system.isNotEmpty() } ?: ClockPlan.initialState(hw, current)
        val step = ClockPlan.step(settings.capsFor(profile), before, current, hw.gpu?.frequencies.orEmpty())
        if (step.writes.isNotEmpty()) {
            if (!shell.exec(Privilege.ROOT, writeScript(step.writes)).ok) return
        }
        if (step.overridden.isNotEmpty()) Log.i(TAG, "re-asserted caps raised by someone else: ${step.overridden}")
        if (step.state != before) state = step.state
        _runtime.update {
            it.copy(running = true, foreground = fg, activeProfile = profile, overrides = it.overrides + step.overridden.size)
        }
    }

    /** Hands every node we hold back to the system's value. */
    suspend fun restore() {
        val writes = ClockPlan.release(state)
        val ok = writes.isEmpty() || shell.exec(Privilege.ROOT, writeScript(writes)).ok
        if (ok) prefs.edit { remove(KEY_STATE) }
        _runtime.value = TdpRuntime()
    }

    private fun writeScript(writes: Map<String, String>) =
        writes.entries.joinToString("\n") { (path, value) -> "echo $value > $path" }

    private fun readScript(nodes: List<String>) = buildString {
        appendLine("echo \"fg|\$(dumpsys activity activities | grep -m1 topResumedActivity)\"")
        nodes.forEach { appendLine("echo \"v|$it|\$(cat $it)\"") }
    }

    companion object {
        private const val TAG = "PocketNutsTdp"
        private const val KEY_SETTINGS = "settings"
        private const val KEY_STATE = "control_state"
        private const val KEY_STATE_BOOT = "control_state_boot"
    }
}
