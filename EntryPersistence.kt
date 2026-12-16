package com.multiroblox.data

import android.content.Context
import com.multiroblox.domain.InstanceAvailabilityStatus
import com.multiroblox.domain.ManagedProfileEntry
import com.multiroblox.domain.ProfileContextType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class EntryPersistence(context: Context) {

    private val registryFile = File(context.filesDir, "entries_registry.json")

    fun loadEntries(): List<ManagedProfileEntry> {
        if (!registryFile.exists() || !registryFile.canRead()) {
            return emptyList()
        }
        return try {
            val content = registryFile.readText(Charsets.UTF_8)
            if (content.isBlank()) return emptyList()
            val array = JSONArray(content)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val profileType = runCatching {
                        ProfileContextType.valueOf(obj.getString("profileType"))
                    }.getOrDefault(ProfileContextType.HOST_STANDARD_PROFILE)

                    val availability = runCatching {
                        InstanceAvailabilityStatus.valueOf(obj.getString("availability"))
                    }.getOrDefault(InstanceAvailabilityStatus.STAGED_READY_STANDARD)

                    add(
                        ManagedProfileEntry(
                            id = obj.getString("id"),
                            label = obj.getString("label"),
                            profileType = profileType,
                            packageName = obj.getString("packageName"),
                            appLabel = obj.getString("appLabel"),
                            sourceApkPath = obj.optString("sourceApkPath", ""),
                            sourceSplitPaths = obj.optJSONArray("sourceSplitPaths")?.toStringList().orEmpty(),
                            stagedDirPath = obj.optString("stagedDirPath", ""),
                            stagedApkPath = obj.optString("stagedApkPath", ""),
                            stagedSplitPaths = obj.optJSONArray("stagedSplitPaths")?.toStringList().orEmpty(),
                            stagedSizeMb = obj.optDouble("stagedSizeMb", 0.0),
                            availability = availability,
                            statusNote = obj.optString("statusNote", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveEntries(entries: List<ManagedProfileEntry>): Result<Unit> = runCatching {
        registryFile.parentFile?.mkdirs()
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("label", entry.label)
                    put("profileType", entry.profileType.name)
                    put("packageName", entry.packageName)
                    put("appLabel", entry.appLabel)
                    put("sourceApkPath", entry.sourceApkPath)
                    put("sourceSplitPaths", JSONArray(entry.sourceSplitPaths))
                    put("stagedDirPath", entry.stagedDirPath)
                    put("stagedApkPath", entry.stagedApkPath)
                    put("stagedSplitPaths", JSONArray(entry.stagedSplitPaths))
                    put("stagedSizeMb", entry.stagedSizeMb)
                    put("availability", entry.availability.name)
                    put("statusNote", entry.statusNote)
                }
            )
        }
        val tmpFile = File(registryFile.parentFile, "entries_registry.json.tmp")
        tmpFile.writeText(array.toString(), Charsets.UTF_8)
        if (registryFile.exists()) {
            registryFile.delete()
        }
        check(tmpFile.renameTo(registryFile)) {
            "Falha ao atualizar arquivo de persistência em ${registryFile.absolutePath}"
        }
    }

    private fun JSONArray.toStringList(): List<String> = buildList {
        for (i in 0 until length()) {
            val value = optString(i, "")
            if (value.isNotBlank()) add(value)
        }
    }
}
