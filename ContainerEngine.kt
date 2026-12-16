package com.multiroblox.isolation

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.multiroblox.domain.InstanceAvailabilityStatus
import com.multiroblox.domain.ManagedProfileEntry
import com.multiroblox.domain.ProfileContextType
import com.multiroblox.domain.SystemMemoryInfo

/**
 * Avalia disponibilidade e dispara abertura no perfil atual apenas por APIs públicas.
 * Não cria ambientes isolados, não acessa a Pasta Segura nem modifica/contorna proteções.
 */
interface ContainerEngine {
    fun evaluateAvailability(
        context: Context,
        packageName: String,
        appLabel: String,
        profileType: ProfileContextType,
        mem: SystemMemoryInfo
    ): Pair<InstanceAvailabilityStatus, String>

    fun dispatchLaunch(
        context: Context,
        entry: ManagedProfileEntry,
        mem: SystemMemoryInfo
    ): Pair<InstanceAvailabilityStatus, String>
}

class SamsungKnoxAwareEngine : ContainerEngine {

    fun isPackageInstalledInCurrentProfile(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun evaluateAvailability(
        context: Context,
        packageName: String,
        appLabel: String,
        profileType: ProfileContextType,
        mem: SystemMemoryInfo
    ): Pair<InstanceAvailabilityStatus, String> {
        return when (profileType) {
            ProfileContextType.SAMSUNG_KNOX_SECURE_FOLDER -> {
                InstanceAvailabilityStatus.MANUAL_KNOX_SETUP_REQUIRED to
                    "Configuração manual necessária na Pasta Segura para $appLabel. APIs públicas não controlam o espaço Knox."
            }

            ProfileContextType.HOST_STANDARD_PROFILE -> {
                val installedHere = isPackageInstalledInCurrentProfile(context, packageName)
                when {
                    !installedHere -> InstanceAvailabilityStatus.UNAVAILABLE_MISSING_PACKAGE to
                        "Pacote $packageName ausente no perfil atual."
                    mem.lowMemory || mem.availMemMb < 900L -> InstanceAvailabilityStatus.UNAVAILABLE_LOW_MEMORY to
                        "RAM livre baixa (${mem.availMemMb} MB)."
                    else -> InstanceAvailabilityStatus.STAGED_READY_STANDARD to
                        "Pronto para abrir no perfil atual (${mem.availMemMb} MB livres). Staging não cria instância executável."
                }
            }
        }
    }

    override fun dispatchLaunch(
        context: Context,
        entry: ManagedProfileEntry,
        mem: SystemMemoryInfo
    ): Pair<InstanceAvailabilityStatus, String> {
        if (entry.profileType == ProfileContextType.SAMSUNG_KNOX_SECURE_FOLDER) {
            return InstanceAvailabilityStatus.MANUAL_KNOX_SETUP_REQUIRED to
                "Abra a Pasta Segura manualmente no tablet, adicione ${entry.appLabel} e use a outra conta."
        }

        if (!isPackageInstalledInCurrentProfile(context, entry.packageName)) {
            return InstanceAvailabilityStatus.UNAVAILABLE_MISSING_PACKAGE to
                "Pacote ${entry.packageName} não encontrado no perfil atual."
        }

        if (mem.lowMemory || mem.availMemMb < 900L) {
            return InstanceAvailabilityStatus.UNAVAILABLE_LOW_MEMORY to
                "Abertura bloqueada: RAM livre em ${mem.availMemMb} MB."
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(entry.packageName)
            ?: return InstanceAvailabilityStatus.UNAVAILABLE_MISSING_PACKAGE to
                "Intent inicial indisponível para ${entry.packageName}."

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            InstanceAvailabilityStatus.SESSION_LAUNCH_DISPATCHED to
                "Intent disparado no perfil atual (${mem.availMemMb} MB livres). Estabilidade de 2 sessões requer teste no tablet."
        } catch (ex: Exception) {
            InstanceAvailabilityStatus.UNAVAILABLE_MISSING_PACKAGE to
                "Erro ao iniciar ${entry.packageName}: ${ex.message}"
        }
    }
}

fun readSystemMemory(context: Context): SystemMemoryInfo {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    val mb = 1024L * 1024L
    return SystemMemoryInfo(
        availMemMb = info.availMem / mb,
        totalMemMb = info.totalMem / mb,
        lowMemory = info.lowMemory
    )
}
