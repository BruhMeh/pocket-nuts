package com.brumeh.ayaperf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brumeh.ayaperf.device.CpuPolicy
import com.brumeh.ayaperf.device.GpuInfo
import com.brumeh.ayaperf.shell.ShizukuState
import com.brumeh.ayaperf.ui.theme.OkColor
import com.brumeh.ayaperf.ui.theme.WarnColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: HomeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ayaneo Performance") },
                actions = {
                    if (state.loading) {
                        CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    }
                    IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, "Atualizar") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeviceCard(state)
                BackendsCard(state, onGrantShizuku = vm::requestShizukuPermission)
                CategoriesCard(state)
                HardwareCard(state)
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun DeviceCard(state: HomeState) {
    val clipboard = LocalClipboardManager.current
    SectionCard("Dispositivo") {
        val p = state.profile
        Text(p?.name ?: state.info.model, style = MaterialTheme.typography.headlineSmall)
        Text(
            "${state.info.device} · ${state.info.soc} · Android ${state.info.androidRelease}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (p != null) {
            StatusLine(true, "Perfil reconhecido: ${p.id}")
        } else {
            StatusLine(
                null,
                if (state.info.isAyaneoFamily) "Modelo ainda não cadastrado: só otimizações genéricas"
                else "Este aparelho não parece ser um AYANEO",
            )
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(state.info.supportReport())) }) {
                Text("Copiar dados do aparelho")
            }
        }
    }
}

@Composable
private fun BackendsCard(state: HomeState, onGrantShizuku: () -> Unit) {
    val b = state.backends
    SectionCard("Acesso ao sistema") {
        if (!b.checked) {
            Text("Verificando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        StatusLine(b.xsu, "Ayaneo xsu (root): " + if (b.xsu) "disponível" else "indisponível")
        if (!b.xsu) StatusLine(b.root, "Root (su): " + if (b.root) "disponível" else "indisponível")
        StatusLine(
            when (b.shizuku) {
                ShizukuState.READY -> true
                ShizukuState.NOT_INSTALLED -> false
                else -> null
            },
            "Shizuku: ${b.shizuku.label}",
        )
        if (b.shizuku == ShizukuState.NO_PERMISSION) {
            Button(onClick = onGrantShizuku) { Text("Conceder permissão ao Shizuku") }
        }
        val summary = when {
            b.hasRoot -> "Todas as funções disponíveis."
            b.hasShell -> "Debloat, otimizações e a maioria dos fixes disponíveis. Underclock e fixes persistentes precisam de root."
            else -> "Nenhum acesso: instale e ative o Shizuku para continuar."
        }
        Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CategoriesCard(state: HomeState) {
    SectionCard("Ferramentas") {
        CategoryRow(
            Icons.Default.DeleteSweep,
            "Debloat",
            state.debloatCount?.let { "$it pacotes no preset deste aparelho" } ?: "Sem preset para este aparelho",
        )
        CategoryRow(Icons.Default.Speed, "Otimização do sistema", "Restrições de background, freezer, AoT")
        CategoryRow(
            Icons.Default.Build,
            "Fixes do aparelho",
            if (state.profile?.fixes.isNullOrEmpty()) "Nenhum fix específico para este modelo"
            else "${state.profile!!.fixes.size} fixes",
        )
        Text("Em construção.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CategoryRow(icon: ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HardwareCard(state: HomeState) {
    SectionCard("CPU e GPU") {
        val hw = state.hardware
        when {
            !state.backends.hasRoot && state.backends.checked ->
                Text("Precisa de root (xsu) para ler os clocks.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            hw == null ->
                Text(if (state.loading) "Lendo…" else "Não foi possível ler os clocks.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                hw.cpu.forEach { CpuRow(it) }
                hw.gpu?.let { GpuRow(it) }
                if (hw.cpu.any { it.isCapped } || hw.gpu?.isCapped == true) {
                    StatusLine(null, "Há limites de clock ativos (provavelmente o underclock da AyaWindow).")
                }
            }
        }
    }
}

@Composable
private fun CpuRow(p: CpuPolicy) {
    val cores = if (p.cpus.size > 1) "${p.cpus.first()}-${p.cpus.last()}" else p.cpus.joinToString()
    val cur = p.curMax?.let { mhz(it) } ?: "?"
    Text(
        "CPU $cores · máx ${mhz(p.hwMax)} · limite $cur · ${p.governor}",
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        color = if (p.isCapped) WarnColor else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun GpuRow(g: GpuInfo) {
    val top = g.frequencies.firstOrNull()?.let { "${it / 1_000_000} MHz" } ?: "?"
    val cap = g.maxClock?.let { "${it / 1_000_000} MHz" } ?: "?"
    Text(
        "GPU ${g.model} · máx $top · limite $cap (nível ${g.capLevel ?: "?"}/${(g.frequencies.size - 1).coerceAtLeast(0)})",
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        color = if (g.isCapped) WarnColor else MaterialTheme.colorScheme.onSurface,
    )
}

private fun mhz(khz: Int) = "${khz / 1000} MHz"

@Composable
private fun StatusLine(ok: Boolean?, text: String) {
    val (icon, tint) = when (ok) {
        true -> Icons.Default.CheckCircle to OkColor
        false -> Icons.Default.Cancel to MaterialTheme.colorScheme.error
        null -> Icons.Default.Warning to WarnColor
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
}
