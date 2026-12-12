package com.brumeh.pocketnuts.debloat

import android.util.Log
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The list's chips: everything, the apps with a side effect, those without, the removed ones. */
enum class DebloatFilter { ALL, CAUTION, SAFE, REMOVED }

enum class DebloatOp { REMOVE, RESTORE }

/** Where an operation was started: its progress and result show there. */
enum class DebloatFrom { CARD, LIST }

data class DebloatUiState(
    val loading: Boolean = true,
    val noAccess: Boolean = false,
    val loadFailed: Boolean = false,
    /** The model the preset was picked for, for the recommended card. */
    val device: String = "",
    val entries: List<DebloatEntry> = emptyList(),
    val selected: Set<String> = emptySet(),
    val filter: DebloatFilter = DebloatFilter.ALL,
    val running: DebloatOp? = null,
    val from: DebloatFrom? = null,
    /** Done and total packages of the running operation. */
    val progress: Pair<Int, Int>? = null,
    /** The last operation's outcome, shown where it started ([from]). */
    val results: List<OpResult>? = null,
) {
    fun matches(e: DebloatEntry, f: DebloatFilter = filter): Boolean = when (f) {
        DebloatFilter.ALL -> true
        DebloatFilter.CAUTION -> e.cautionRes != null && !e.protected
        DebloatFilter.SAFE -> e.cautionRes == null && !e.protected
        DebloatFilter.REMOVED -> e.state.canRestore
    }

    val visible: List<DebloatEntry> get() = entries.filter { matches(it) }

    fun count(f: DebloatFilter): Int = entries.count { matches(it, f) }

    /** The recommended card's apps: everything the preset removes that has no side effect. */
    val safe: List<DebloatEntry> get() = entries.filter { it.actionable && it.cautionRes == null }
    val safeToRemove: List<String> get() = safe.filter { it.state.canRemove }.map { it.packageName }
    val safeToRestore: List<String> get() = safe.filter { it.state.canRestore }.map { it.packageName }

    val cautionCount: Int get() = entries.count { it.actionable && it.cautionRes != null }

    val toRemove: List<String>
        get() = entries.filter { it.packageName in selected && it.actionable && it.state.canRemove }.map { it.packageName }

    val toRestore: List<String>
        get() = entries.filter { it.packageName in selected && it.actionable && it.state.canRestore }.map { it.packageName }

    val toRemoveWithCaution: Int
        get() = entries.count { it.packageName in selected && it.actionable && it.state.canRemove && it.cautionRes != null }
}

class DebloatViewModel(app: Application) : AndroidViewModel(app) {
    private val deps = app as PocketNutsApp
    private val repo = DebloatRepository(app, deps.shell)

    private val _state = MutableStateFlow(DebloatUiState())
    val state: StateFlow<DebloatUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadFailed = false, noAccess = false) }
            val status = deps.shell.refresh()
            if (!status.hasShell) {
                _state.update { it.copy(loading = false, noAccess = true) }
                return@launch
            }
            _state.update { it.copy(device = deps.devices.effectiveProfile.name) }
            val preset = deps.devices.debloatPreset(deps.devices.effectiveProfile)
            if (preset == null) {
                _state.update { it.copy(loading = false, entries = emptyList()) }
                return@launch
            }
            val entries = runCatching { repo.load(preset) }.onFailure { Log.w("PocketNutsDebloat", "load failed: ${it.message}") }.getOrNull()
            _state.update { s ->
                s.copy(
                    loading = false,
                    loadFailed = entries == null,
                    entries = entries.orEmpty(),
                    // Keep only selections that still make sense after a reload.
                    selected = s.selected.filterTo(mutableSetOf()) { pkg ->
                        entries.orEmpty().any { it.packageName == pkg && it.actionable }
                    },
                )
            }
        }
    }

    fun setFilter(filter: DebloatFilter) = _state.update { it.copy(filter = filter) }

    fun toggle(pkg: String) = _state.update {
        it.copy(selected = if (pkg in it.selected) it.selected - pkg else it.selected + pkg)
    }

    fun dismissResults() = _state.update { it.copy(results = null, from = null) }

    /** The recommended card: no confirm, everything it removes can be restored on this page. */
    fun removeSafe() = run(DebloatOp.REMOVE, _state.value.safeToRemove, DebloatFrom.CARD)

    fun restoreSafe() = run(DebloatOp.RESTORE, _state.value.safeToRestore, DebloatFrom.CARD)

    fun removePicked() = run(DebloatOp.REMOVE, _state.value.toRemove, DebloatFrom.LIST)

    fun restorePicked() = run(DebloatOp.RESTORE, _state.value.toRestore, DebloatFrom.LIST)

    /** A few packages per shell call, so the progress line moves. */
    private fun run(op: DebloatOp, pkgs: List<String>, from: DebloatFrom) {
        if (pkgs.isEmpty() || _state.value.running != null) return
        _state.update { it.copy(running = op, from = from, progress = 0 to pkgs.size, results = null) }
        viewModelScope.launch {
            val results = mutableListOf<OpResult>()
            for (chunk in pkgs.chunked(CHUNK)) {
                results += runCatching {
                    if (op == DebloatOp.REMOVE) repo.remove(chunk) else repo.restore(chunk)
                }.getOrElse { e -> chunk.map { OpResult(it, false, e.message ?: e.toString()) } }
                _state.update { it.copy(progress = minOf(results.size, pkgs.size) to pkgs.size) }
            }
            val ok = results.filter { it.success }.map { it.packageName }.toSet()
            _state.update { it.copy(running = null, progress = null, results = results, selected = it.selected - ok) }
            load()
        }
    }

    private companion object {
        const val CHUNK = 8
    }
}
