package com.group41.kotlinapp.storage

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.group41.kotlinapp.network.FreeSlotDto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists structured JSON snapshots in app-private storage (context.filesDir).
 *
 * Stored inside filesDir rather than cacheDir so Android does not evict user schedule
 * backups or in-progress creation drafts while the device is offline. Manual exports from
 * ProfileActivity can also write a readable copy into public Downloads.
 */
class OfflineLocalFilesStore(
    private val rootDir: File,
    private val appContext: Context? = null
) {

    constructor(context: Context) : this(
        rootDir = File(context.applicationContext.filesDir, DIR_NAME),
        appContext = context.applicationContext
    )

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

    fun exportProfileScheduleToDownloads(snapshot: ScheduleFileSnapshot): String? {
        val ctx = appContext ?: return null
        val safeDate = snapshot.date.ifBlank { "sin_fecha" }.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val timeTag = SimpleDateFormat("HHmmss", Locale.US).format(Date(snapshot.savedAtMillis))
        val fileName = "horario_llamalla_${safeDate}_${timeTag}.txt"
        val contentText = buildReadableSummary(snapshot)

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = ctx.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                try {
                    resolver.openOutputStream(uri)?.use { stream ->
                        stream.write(contentText.toByteArray(Charsets.UTF_8))
                    } ?: run {
                        resolver.delete(uri, null, null)
                        return null
                    }
                    val readyValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, readyValues, null, null)
                    fileName
                } catch (ex: Exception) {
                    resolver.delete(uri, null, null)
                    throw ex
                }
            } else {
                val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
                dir.mkdirs()
                File(dir, fileName).writeText(contentText, Charsets.UTF_8)
                fileName
            }
        }.getOrNull()
    }

    private fun buildReadableSummary(snapshot: ScheduleFileSnapshot): String = buildString {
        val savedAtText = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
            .format(Date(snapshot.savedAtMillis))
        appendLine("Llamalla - Resumen de horario offline")
        appendLine("======================================")
        appendLine("Usuario: ${snapshot.userName ?: snapshot.userId}")
        if (!snapshot.userBio.isNullOrBlank()) {
            appendLine("Bio: ${snapshot.userBio}")
        }
        appendLine("Fecha: ${snapshot.date}")
        appendLine("Exportado: $savedAtText")
        appendLine()
        appendLine("Ventanas libres (${snapshot.slots.size}):")
        if (snapshot.slots.isEmpty()) {
            appendLine("- Sin ventanas libres registradas")
        } else {
            snapshot.slots.forEach { slot ->
                val startHhmm = if (slot.start.length >= 16) slot.start.substring(11, 16) else slot.start
                val endHhmm = if (slot.end.length >= 16) slot.end.substring(11, 16) else slot.end
                appendLine("- $startHhmm - $endHhmm")
            }
        }
    }

    private fun profileScheduleFile(userId: String): File {
        val safeId = userId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(rootDir, "profile_schedule_$safeId.json")
    }

    private fun step2DraftFile(): File = File(rootDir, STEP2_DRAFT_FILE)

    companion object {
        private const val DIR_NAME = "sprint3_offline_files"
        private const val STEP2_DRAFT_FILE = "create_step2_draft.json"
    }
}
