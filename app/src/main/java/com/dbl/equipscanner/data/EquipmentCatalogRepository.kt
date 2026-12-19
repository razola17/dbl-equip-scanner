package com.dbl.equipscanner.data

import android.content.Context
import com.dbl.equipscanner.engine.DefaultEquipmentCatalog
import com.dbl.equipscanner.engine.EquipStatTag
import com.dbl.equipscanner.engine.EquipmentBlueprint
import com.dbl.equipscanner.model.CharacterRole
import com.dbl.equipscanner.model.EquipmentCategory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stockage local (JSON) du catalogue d'équipements utilisé par le moteur Top 3.
 * Aucune dépendance externe : utilise org.json intégré à Android.
 */
class EquipmentCatalogRepository(context: Context) {

    private val catalogFile = File(context.filesDir, FILE_NAME)

    fun loadCatalog(): List<EquipmentBlueprint> {
        if (!catalogFile.exists()) return DefaultEquipmentCatalog.sample
        return try {
            parseCatalogJson(catalogFile.readText(Charsets.UTF_8))
                .ifEmpty { DefaultEquipmentCatalog.sample }
        } catch (_: Exception) {
            DefaultEquipmentCatalog.sample
        }
    }

    fun exportJson(): String {
        val current = loadCatalog()
        return toJson(current)
    }

    /**
     * Valide et enregistre un JSON personnalisé.
     * Retourne le nombre d'équipements importés ou lève IllegalArgumentException si invalide.
     */
    fun saveCatalogJson(jsonText: String): Int {
        val parsed = parseCatalogJson(jsonText)
        if (parsed.isEmpty()) {
            throw IllegalArgumentException("Le catalogue JSON ne contient aucun équipement valide.")
        }
        catalogFile.writeText(toJson(parsed), Charsets.UTF_8)
        return parsed.size
    }

    fun resetToDefault() {
        if (catalogFile.exists()) {
            catalogFile.delete()
        }
    }

    companion object {
        private const val FILE_NAME = "custom_equipment_catalog.json"

        fun parseCatalogJson(raw: String): List<EquipmentBlueprint> {
            val array = JSONArray(raw.trim())
            val out = mutableListOf<EquipmentBlueprint>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isEmpty()) continue
                val id = obj.optString("id").ifBlank { "custom_$i" }
                val category = enumOrDefault(obj.optString("category"), EquipmentCategory.GOLD)
                val dedicated = obj.optString("dedicatedCharacter").trim().ifEmpty { null }
                val requiredEpisode = obj.optString("requiredEpisode").trim().ifEmpty { null }
                val requiredColor = obj.optString("requiredColor").trim().uppercase().ifEmpty { null }
                val roleRaw = obj.optString("requiredRole").trim()
                val requiredRole = if (roleRaw.isEmpty()) null else enumOrNull<CharacterRole>(roleRaw)
                val isRecent = obj.optBoolean("isRecent", true)

                val tagsArr = obj.optJSONArray("requiredTags")
                val tags = buildSet {
                    if (tagsArr != null) {
                        for (j in 0 until tagsArr.length()) {
                            val t = tagsArr.optString(j).trim()
                            if (t.isNotEmpty()) add(t)
                        }
                    }
                }

                val statsArr = obj.optJSONArray("stats")
                val stats = buildSet {
                    if (statsArr != null) {
                        for (j in 0 until statsArr.length()) {
                            val s = enumOrNull<EquipStatTag>(statsArr.optString(j).trim())
                            if (s != null) add(s)
                        }
                    }
                }

                out.add(
                    EquipmentBlueprint(
                        id = id,
                        name = name,
                        category = category,
                        dedicatedCharacter = dedicated,
                        requiredTags = tags,
                        requiredEpisode = requiredEpisode,
                        requiredColor = requiredColor,
                        requiredRole = requiredRole,
                        stats = stats,
                        isRecent = isRecent
                    )
                )
            }
            return out
        }

        fun toJson(items: List<EquipmentBlueprint>): String {
            val array = JSONArray()
            items.forEach { bp ->
                val obj = JSONObject()
                obj.put("id", bp.id)
                obj.put("name", bp.name)
                obj.put("category", bp.category.name)
                if (bp.dedicatedCharacter != null) obj.put("dedicatedCharacter", bp.dedicatedCharacter)
                if (bp.requiredTags.isNotEmpty()) obj.put("requiredTags", JSONArray(bp.requiredTags.toList()))
                if (bp.requiredEpisode != null) obj.put("requiredEpisode", bp.requiredEpisode)
                if (bp.requiredColor != null) obj.put("requiredColor", bp.requiredColor)
                if (bp.requiredRole != null) obj.put("requiredRole", bp.requiredRole.name)
                obj.put("stats", JSONArray(bp.stats.map { it.name }))
                obj.put("isRecent", bp.isRecent)
                array.put(obj)
            }
            return array.toString(2)
        }

        private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, fallback: T): T {
            return enumOrNull<T>(raw) ?: fallback
        }

        private inline fun <reified T : Enum<T>> enumOrNull(raw: String): T? {
            if (raw.isBlank()) return null
            return enumValues<T>().firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        }
    }
}
