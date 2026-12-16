package com.multiroblox.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.multiroblox.domain.InstalledPackageInfo
import com.multiroblox.domain.StagedApkBundle
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Lê APKs instalados no perfil atual e copia o APK base e seus splits locais para
 * o armazenamento privado da entrada. Apenas staging local de leitura: não baixa APKs,
 * não altera arquivos originais e não cria uma instância executável.
 */
class LocalApkStaging(private val context: Context) {

    private val entriesDir = File(context.filesDir, "entries").apply { mkdirs() }

    fun queryLaunchableApps(): List<InstalledPackageInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        return activities
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null

                val appInfo = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0)
                    }
                } catch (_: Exception) {
                    return@mapNotNull null
                }

                val baseApk = appInfo.sourceDir ?: return@mapNotNull null
                val splits = appInfo.splitSourceDirs?.toList().orEmpty()
                val totalBytes = (listOf(baseApk) + splits).sumOf { path ->
                    File(path).takeIf { it.exists() }?.length() ?: 0L
                }
                val label = pm.getApplicationLabel(appInfo).toString()

                InstalledPackageInfo(
                    packageName = pkg,
                    label = label,
                    baseApkPath = baseApk,
                    splitApkPaths = splits,
                    totalApkSizeMb = totalBytes / (1024.0 * 1024.0),
                    isRoblox = pkg.contains("roblox", ignoreCase = true) ||
                        label.contains("roblox", ignoreCase = true)
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<InstalledPackageInfo> { it.isRoblox }.thenBy { it.label.lowercase() })
    }

    fun stagePackageLocalFiles(
        entryId: String,
        sourceApkPath: String,
        sourceSplitPaths: List<String>
    ): StagedApkBundle {
        val baseSrc = File(sourceApkPath)
        if (!baseSrc.exists() || !baseSrc.canRead()) {
            throw IOException("APK base local não acessível em: $sourceApkPath")
        }

        val destDir = File(entriesDir, entryId)
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw IOException("Não foi possível criar diretório de staging em: ${destDir.absolutePath}")
        }

        val stagedBase = File(destDir, "base.apk")
        copyReadOnlyFile(baseSrc, stagedBase)

        val stagedSplits = mutableListOf<String>()
        sourceSplitPaths.forEachIndexed { index, splitPath ->
            val splitSrc = File(splitPath)
            if (!splitSrc.exists() || !splitSrc.canRead()) {
                throw IOException("Split APK local não acessível em: $splitPath")
            }
            val safeName = splitSrc.name.takeIf { it.endsWith(".apk", ignoreCase = true) }
                ?: "split_$index.apk"
            val splitDest = File(destDir, safeName)
            copyReadOnlyFile(splitSrc, splitDest)
            stagedSplits.add(splitDest.absolutePath)
        }

        val totalBytes = stagedBase.length() + stagedSplits.sumOf { File(it).length() }
        return StagedApkBundle(
            baseApkPath = stagedBase.absolutePath,
            splitApkPaths = stagedSplits,
            totalStagedSizeMb = totalBytes / (1024.0 * 1024.0)
        )
    }

    fun deleteEntryDir(entryId: String, stagedDirPath: String? = null) {
        val primary = File(entriesDir, entryId)
        if (primary.exists()) {
            primary.deleteRecursively()
        }
        if (!stagedDirPath.isNullOrBlank()) {
            val custom = File(stagedDirPath)
            if (custom.exists()) {
                custom.deleteRecursively()
            }
        }
    }

    private fun copyReadOnlyFile(src: File, dest: File) {
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
        } catch (ex: Exception) {
            if (dest.exists()) dest.delete()
            throw IOException("Falha ao copiar '${src.name}' para '${dest.name}': ${ex.message}", ex)
        }
    }
}
