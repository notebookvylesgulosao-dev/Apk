package com.multiroblox

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.multiroblox.data.EntryPersistence
import com.multiroblox.data.LocalApkStaging
import com.multiroblox.domain.DiagLog
import com.multiroblox.domain.InstalledPackageInfo
import com.multiroblox.domain.InstanceAvailabilityStatus
import com.multiroblox.domain.ManagedProfileEntry
import com.multiroblox.domain.ProfileContextType
import com.multiroblox.isolation.ContainerEngine
import com.multiroblox.isolation.SamsungKnoxAwareEngine
import com.multiroblox.isolation.readSystemMemory
import com.multiroblox.ui.MultiRobloxScreen
import com.multiroblox.ui.MultiRobloxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {

    private lateinit var staging: LocalApkStaging
    private lateinit var persistence: EntryPersistence
    private val engine: ContainerEngine = SamsungKnoxAwareEngine()
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        staging = LocalApkStaging(this)
        persistence = EntryPersistence(this)

        setContent {
            MultiRobloxTheme {
                var entries by remember { mutableStateOf<List<ManagedProfileEntry>>(emptyList()) }
                var installedApps by remember { mutableStateOf<List<InstalledPackageInfo>>(emptyList()) }
                var filterName by rememberSaveable { mutableStateOf<String?>(null) }
                var memory by remember { mutableStateOf(readSystemMemory(this)) }
                var logs by remember {
                    mutableStateOf(
                        listOf(
                            DiagLog(
                                time = timeFmt.format(Date()),
                                level = "INFO",
                                message = "MultiRoblox iniciado. Staging local não cria instância executável; Pasta Segura é manual."
                            )
                        )
                    )
                }
                var showPicker by rememberSaveable { mutableStateOf(false) }
                var showLogs by rememberSaveable { mutableStateOf(false) }

                fun addLog(level: String, msg: String) {
                    logs = (listOf(DiagLog(timeFmt.format(Date()), level, msg)) + logs).take(200)
                }

                val selectedFilter = filterName?.let { name ->
                    runCatching { ProfileContextType.valueOf(name) }.getOrNull()
                }

                LaunchedEffect(Unit) {
                    val restored = withContext(Dispatchers.IO) { persistence.loadEntries() }
                    entries = restored
                    if (restored.isNotEmpty()) {
                        addLog("INFO", "Restauradas ${restored.size} entrada(s) do armazenamento privado.")
                    }
                    while (true) {
                        memory = readSystemMemory(this@MainActivity)
                        delay(3000L)
                    }
                }

                MultiRobloxScreen(
                    entries = entries,
                    installedApps = installedApps,
                    selectedProfileFilter = selectedFilter,
                    memory = memory,
                    logs = logs,
                    showPicker = showPicker,
                    showLogs = showLogs,
                    onSelectFilter = { chosen -> filterName = chosen?.name },
                    onOpenPicker = {
                        lifecycleScope.launch {
                            installedApps = withContext(Dispatchers.IO) { staging.queryLaunchableApps() }
                            addLog("INFO", "Consultados ${installedApps.size} apps lançáveis no perfil atual.")
                            showPicker = true
                        }
                    },
                    onDismissPicker = { showPicker = false },
                    onSelectApp = { selected, chosenProfile ->
                        showPicker = false
                        lifecycleScope.launch {
                            val idx = entries.count { it.packageName == selected.packageName } + 1
                            val prefix = if (selected.isRoblox) "Roblox" else selected.label
                            val profileTag = if (chosenProfile == ProfileContextType.SAMSUNG_KNOX_SECURE_FOLDER) {
                                "Knox"
                            } else {
                                "Padrão"
                            }
                            val label = "$prefix ${String.format(Locale.US, "%02d", idx)} ($profileTag)"
                            val id = UUID.randomUUID().toString()
                            try {
                                val memSnapshot = withContext(Dispatchers.IO) { readSystemMemory(this@MainActivity) }
                                memory = memSnapshot
                                val stagedBundle = withContext(Dispatchers.IO) {
                                    staging.stagePackageLocalFiles(id, selected.baseApkPath, selected.splitApkPaths)
                                }
                                val (status, note) = engine.evaluateAvailability(
                                    context = this@MainActivity,
                                    packageName = selected.packageName,
                                    appLabel = selected.label,
                                    profileType = chosenProfile,
                                    mem = memSnapshot
                                )
                                val stagedDir = java.io.File(stagedBundle.baseApkPath).parentFile?.absolutePath.orEmpty()
                                val record = ManagedProfileEntry(
                                    id = id,
                                    label = label,
                                    profileType = chosenProfile,
                                    packageName = selected.packageName,
                                    appLabel = selected.label,
                                    sourceApkPath = selected.baseApkPath,
                                    sourceSplitPaths = selected.splitApkPaths,
                                    stagedDirPath = stagedDir,
                                    stagedApkPath = stagedBundle.baseApkPath,
                                    stagedSplitPaths = stagedBundle.splitApkPaths,
                                    stagedSizeMb = stagedBundle.totalStagedSizeMb,
                                    availability = status,
                                    statusNote = note
                                )
                                val updated = entries + record
                                val saveResult = withContext(Dispatchers.IO) { persistence.saveEntries(updated) }
                                entries = updated
                                if (saveResult.isSuccess) {
                                    addLog(
                                        "INFO",
                                        "Staging concluído para '$label' (base + ${stagedBundle.splitApkPaths.size} split(s))."
                                    )
                                } else {
                                    addLog(
                                        "ERROR",
                                        "Entrada '$label' criada em memória, mas falhou ao persistir: ${saveResult.exceptionOrNull()?.message}"
                                    )
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.IO) { staging.deleteEntryDir(id) }
                                addLog("ERROR", "Falha no staging local de ${selected.packageName}: ${e.message}")
                            }
                        }
                    },
                    onOpenEntry = { target ->
                        lifecycleScope.launch {
                            val memNow = withContext(Dispatchers.IO) { readSystemMemory(this@MainActivity) }
                            memory = memNow
                            val (newStatus, detail) = engine.dispatchLaunch(this@MainActivity, target, memNow)
                            val updated = entries.map {
                                if (it.id == target.id) {
                                    it.copy(availability = newStatus, statusNote = detail)
                                } else {
                                    it
                                }
                            }
                            withContext(Dispatchers.IO) { persistence.saveEntries(updated) }
                            entries = updated
                            val logLevel = when (newStatus) {
                                InstanceAvailabilityStatus.UNAVAILABLE_LOW_MEMORY,
                                InstanceAvailabilityStatus.UNAVAILABLE_MISSING_PACKAGE -> "ERROR"
                                InstanceAvailabilityStatus.MANUAL_KNOX_SETUP_REQUIRED -> "WARN"
                                else -> "INFO"
                            }
                            addLog(logLevel, "${target.label}: $detail")
                        }
                    },
                    onDeleteEntry = { target ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                staging.deleteEntryDir(target.id, target.stagedDirPath)
                            }
                            val updated = entries.filterNot { it.id == target.id }
                            val saveResult = withContext(Dispatchers.IO) { persistence.saveEntries(updated) }
                            entries = updated
                            if (saveResult.isSuccess) {
                                addLog("INFO", "Entrada '${target.label}' e arquivos locais removidos.")
                            } else {
                                addLog("ERROR", "Falha ao atualizar persistência após remover '${target.label}'.")
                            }
                        }
                    },
                    onToggleLogs = { showLogs = it },
                    onOpenSecuritySettings = {
                        try {
                            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                            addLog("INFO", "Aberta tela de configurações de segurança do Android.")
                        } catch (e: Exception) {
                            addLog("ERROR", "Não foi possível abrir configurações de segurança: ${e.message}")
                        }
                    }
                )
            }
        }
    }
}
