package com.group41.kotlinapp.storage

import android.content.Context
import com.group41.kotlinapp.network.FreeSlotDto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Almacenamiento en Archivos Locales privados (`context.filesDir`) para Sprint 3 (Local Storage - 5 pts).
 *
 * POR QUÉ `filesDir` Y NO `cacheDir`:
 * - Android puede vaciar `cacheDir` en cualquier momento cuando el teléfono necesita espacio,
 *   sin avisar al usuario.
 * - Un respaldo de horario generado explícitamente desde Perfil (`btn_save_schedule_file`) o un
 *   borrador de creación de actividad en Paso 2 debe sobrevivir entre sesiones y en Modo Avión,
 *   por eso se escriben archivos JSON privados dentro de `filesDir/sprint3_offline_files/`.
 * - Se usa `applicationContext.filesDir` para no retener referencias a una Activity (evita memory leaks).
 */
class OfflineLocalFilesStore(private val rootDir: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, DIR_NAME))

    data class ScheduleFileSnapshot(
        val userId: String,
        val userName: String?,
        val userBio: String?,
        val date: String,
        val slots: List<FreeSlotDto>,
        val savedAtMillis: Long
    )

    data class Step2DraftFile(
        val category: String,
        val cardId: Int,
        val title: String?,
        val savedAtMillis: Long
    )

    /** Escribe en disco el resumen JSON legible de perfil y ventanas libres del usuario. */
    fun writeProfileSchedule(snapshot: ScheduleFileSnapshot): File {
        rootDir.mkdirs()
        val slotsJson = JSONArray().apply {
            snapshot.slots.forEach { slot ->
                put(
                    JSONObject().apply {
                        put("start", slot.start)
                        put("end", slot.end)
                    }
                )
            }
        }
        val payload = JSONObject().apply {
            put("userId", snapshot.userId)
            put("userName", snapshot.userName ?: "")
            put("userBio", snapshot.userBio ?: "")
            put("date", snapshot.date)
            put("savedAtMillis", snapshot.savedAtMillis)
            put("slots", slotsJson)
        }
        val target = profileScheduleFile(snapshot.userId)
        target.writeText(payload.toString(2), Charsets.UTF_8)
        return target
    }

    /** Lee el respaldo JSON local de horario cuando la red o la sesión previa lo requieren offline. */
    fun readProfileSchedule(userId: String): ScheduleFileSnapshot? {
        val file = profileScheduleFile(userId)
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val arr = json.optJSONArray("slots") ?: JSONArray()
            val slots = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val start = obj.optString("start")
                    val end = obj.optString("end")
                    if (start.isNotBlank() && end.isNotBlank()) {
                        add(FreeSlotDto(start = start, end = end))
                    }
                }
            }
            ScheduleFileSnapshot(
                userId = json.optString("userId", userId),
                userName = json.optString("userName").takeIf { it.isNotBlank() },
                userBio = json.optString("userBio").takeIf { it.isNotBlank() },
                date = json.optString("date", ""),
                slots = slots,
                savedAtMillis = json.optLong("savedAtMillis", 0L)
            )
        }.getOrNull()
    }

    /** Persiste el borrador de categoría de Paso 2 como JSON privado en `filesDir`. */
    fun writeStep2Draft(draft: Step2DraftFile): File {
        rootDir.mkdirs()
        val payload = JSONObject().apply {
            put("category", draft.category)
            put("cardId", draft.cardId)
            put("title", draft.title ?: "")
            put("savedAtMillis", draft.savedAtMillis)
        }
        val target = step2DraftFile()
        target.writeText(payload.toString(2), Charsets.UTF_8)
        return target
    }

    /** Recupera el último borrador guardado en archivo si el usuario vuelve a Paso 2 offline. */
    fun readStep2Draft(): Step2DraftFile? {
        val file = step2DraftFile()
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val category = json.optString("category")
            val cardId = json.optInt("cardId", -1)
            if (category.isBlank() || cardId == -1) return null
            Step2DraftFile(
                category = category,
                cardId = cardId,
                title = json.optString("title").takeIf { it.isNotBlank() },
                savedAtMillis = json.optLong("savedAtMillis", 0L)
            )
        }.getOrNull()
    }

    private fun profileScheduleFile(userId: String): File {
        // Sanitizamos el userId para evitar caracteres inválidos en el sistema de archivos.
        val safeId = userId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(rootDir, "profile_schedule_$safeId.json")
    }

    private fun step2DraftFile(): File = File(rootDir, STEP2_DRAFT_FILE)

    companion object {
        private const val DIR_NAME = "sprint3_offline_files"
        private const val STEP2_DRAFT_FILE = "create_step2_draft.json"
    }
}
