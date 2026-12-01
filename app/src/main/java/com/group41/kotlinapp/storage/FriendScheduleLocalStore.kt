package com.group41.kotlinapp.storage

import android.content.Context
import android.content.SharedPreferences
import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.FriendScheduleDto
import com.group41.kotlinapp.network.UserDto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistencia local dedicada para `FriendScheduleMatrixScreen` (Sprint 4).
 *
 * POR QUÉ DOS MECANISMOS AQUÍ (Local Storage Sprint 4):
 * 1. Archivos JSON privados en `filesDir/friend_schedule_matrix/`: guardan por usuario y fecha
 *    los intervalos propios y de cada amigo. Al estar en `filesDir` (y no en RAM ni en `cacheDir`),
 *    la matriz sobrevive cuando el usuario cierra por completo la app y la reabre en Modo Avión.
 * 2. SharedPreferences propio (`"friend_matrix_prefs"`, `MODE_PRIVATE`): guarda el último filtro
 *    de duración mínima elegido por el usuario y la hora exacta de última sincronización por fecha
 *    para mostrarla en el banner offline sin tener que leer archivos JSON completos al iniciar.
 *
 * Totalmente independiente de las tablas/archivos de Sprint 3 y de otros compañeros.
 */
class FriendScheduleLocalStore(
    private val storageDir: File,
    private val prefs: SharedPreferences? = null
) {

    constructor(context: Context) : this(
        storageDir = File(context.applicationContext.filesDir, DIR_NAME),
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    data class StoredDayMatrix(
        val date: String,
        val mySlots: List<FreeSlotDto>,
        val friendSchedules: List<FriendScheduleDto>,
        val savedAtMillis: Long
    )

    fun saveDayMatrix(
        userId: String,
        date: String,
        mySlots: List<FreeSlotDto>,
        friendSchedules: List<FriendScheduleDto>,
        savedAtMillis: Long = System.currentTimeMillis()
    ): File {
        storageDir.mkdirs()

        val mySlotsArray = JSONArray().apply {
            mySlots.forEach { slot ->
                put(JSONObject().apply {
                    put("start", slot.start)
                    put("end", slot.end)
                })
            }
        }

        val friendsArray = JSONArray().apply {
            friendSchedules.forEach { fs ->
                val freeArr = JSONArray().apply {
                    fs.free.forEach { slot ->
                        put(JSONObject().apply {
                            put("start", slot.start)
                            put("end", slot.end)
                        })
                    }
                }
                put(JSONObject().apply {
                    put("friend", JSONObject().apply {
                        put("id", fs.friend.id)
                        put("email", fs.friend.email)
                        put("name", fs.friend.name)
                        put("bio", fs.friend.bio ?: JSONObject.NULL)
                        put("avatarUrl", fs.friend.avatarUrl ?: JSONObject.NULL)
                    })
                    put("free", freeArr)
                })
            }
        }

        val root = JSONObject().apply {
            put("userId", userId)
            put("date", date)
            put("savedAtMillis", savedAtMillis)
            put("mySlots", mySlotsArray)
            put("friendSchedules", friendsArray)
        }

        val file = matrixFile(userId, date)
        file.writeText(root.toString(), Charsets.UTF_8)
        prefs?.edit()?.putLong(syncKey(userId, date), savedAtMillis)?.apply()
        return file
    }

    fun readDayMatrix(userId: String, date: String): StoredDayMatrix? {
        val file = matrixFile(userId, date)
        if (!file.exists()) return null

        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val myArr = root.optJSONArray("mySlots") ?: JSONArray()
            val mySlots = parseSlots(myArr)

            val friendsArr = root.optJSONArray("friendSchedules") ?: JSONArray()
            val schedules = buildList {
                for (i in 0 until friendsArr.length()) {
                    val item = friendsArr.optJSONObject(i) ?: continue
                    val fObj = item.optJSONObject("friend") ?: continue
                    val friend = UserDto(
                        id = fObj.optString("id"),
                        email = fObj.optString("email"),
                        name = fObj.optString("name"),
                        bio = fObj.optString("bio").takeIf { it.isNotBlank() && it != "null" },
                        avatarUrl = fObj.optString("avatarUrl").takeIf { it.isNotBlank() && it != "null" }
                    )
                    val freeArr = item.optJSONArray("free") ?: JSONArray()
                    add(FriendScheduleDto(friend = friend, free = parseSlots(freeArr)))
                }
            }

            StoredDayMatrix(
                date = root.optString("date", date),
                mySlots = mySlots,
                friendSchedules = schedules,
                savedAtMillis = root.optLong("savedAtMillis", 0L)
            )
        }.getOrNull()
    }

    fun savePreferredMinMinutes(minutes: Int) {
        prefs?.edit()?.putInt(KEY_MIN_DURATION, minutes)?.apply()
    }

    fun getPreferredMinMinutes(): Int = prefs?.getInt(KEY_MIN_DURATION, 0) ?: 0

    fun getLastSyncMillis(userId: String, date: String): Long =
        prefs?.getLong(syncKey(userId, date), 0L) ?: 0L

    private fun parseSlots(arr: JSONArray): List<FreeSlotDto> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val start = obj.optString("start")
            val end = obj.optString("end")
            if (start.isNotBlank() && end.isNotBlank()) {
                add(FreeSlotDto(start = start, end = end))
            }
        }
    }

    private fun matrixFile(userId: String, date: String): File {
        val safeUser = userId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val safeDate = date.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(storageDir, "matrix_${safeUser}_${safeDate}.json")
    }

    private fun syncKey(userId: String, date: String) = "last_sync_${userId}_$date"

    companion object {
        private const val DIR_NAME = "friend_schedule_matrix"
        private const val PREFS_NAME = "friend_matrix_prefs"
        private const val KEY_MIN_DURATION = "preferred_min_minutes"
    }
}
