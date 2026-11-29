package com.brumeh.pocketnuts.debloat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brumeh.pocketnuts.PocketNutsApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DebloatFilter { ALL, INSTALLED, REMOVED }

enum class DebloatOp { REMOVE, RESTORE }

data class DebloatUiState(
    val loading: Boolean = true,
    val noAccess: Boolean = false,
    val loadFailed: Boolean = false,
    val entries: List<DebloatEntry> = emptyList(),
    val selected: Set<String> = emptySet(),
    val filter: DebloatFilter = DebloatFilter.ALL,
    val pendingConfirm: DebloatOp? = null,
    val running: DebloatOp? = null,
    val results: List<OpResult>? = null,
) {
    val visible: List<DebloatEntry>
        get() = entries.filter {
            when (filter) {
                DebloatFilter.ALL -> true
                DebloatFilter.INSTALLED -> it.state.canRemove
                DebloatFilter.REMOVED -> it.state.canRestore
            }
        }

    val toRemove: List<String>
        get() = entries.filter { it.packageName in selected && it.actionable && it.state.canRemove }.map { it.packageName }

    val toRestore: List<String>
        get() = entries.filter { it.packageName in selected && it.actionable && it.state.canRestore }.map { it.packageName }

    val removedCount: Int get() = entries.count { it.state == PkgState.REMOVED }

    val toRemoveWithCaution: Int
        get() = entries.count { it.packageName in selected && it.actionable && it.state.canRemove && it.cautionRes != null }
    val absentCount: Int get() = entries.count { it.state == PkgState.ABSENT }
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
            val preset = deps.devices.debloatPreset(deps.devices.effectiveProfile)
            if (preset == null) {
                _state.update { it.copy(loading = false, entries = emptyList()) }
                return@launch
            }
            val entries = runCatching { repo.load(preset) }.getOrNull()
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

    fun selectAll(predicate: (DebloatEntry) -> Boolean) = _state.update { s ->
        s.copy(selected = s.selected + s.entries.filter { it.actionable && predicate(it) }.map { it.packageName })
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    fun ask(op: DebloatOp) = _state.update { it.copy(pendingConfirm = op) }

    fun dismissConfirm() = _state.update { it.copy(pendingConfirm = null) }

    fun dismissResults() = _state.update { it.copy(results = null) }

    fun confirm() {
        val s = _state.value
        val op = s.pendingConfirm ?: return
        val pkgs = if (op == DebloatOp.REMOVE) s.toRemove else s.toRestore
        _state.update { it.copy(pendingConfirm = null, running = op) }
        viewModelScope.launch {
            val results = runCatching {
                if (op == DebloatOp.REMOVE) repo.remove(pkgs) else repo.restore(pkgs)
            }.getOrElse { e -> pkgs.map { OpResult(it, false, e.message ?: e.toString()) } }
            val ok = results.filter { it.success }.map { it.packageName }.toSet()
            _state.update { it.copy(running = null, results = results, selected = it.selected - ok) }
            load()
        }
    }
}
