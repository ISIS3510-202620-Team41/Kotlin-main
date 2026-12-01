package com.group41.kotlinapp.storage

import android.content.Context
import android.content.SharedPreferences

/**
 * Almacenamiento de preferencias en SharedPreferences dedicado a las vistas Sprint 3
 * (ProfileActivity y CreateActivityStep2Activity).
 *
 * POR QUÉ SharedPreferences Y NO Room NI DataStore aquí (Local Storage - 5 pts):
 * - Guarda escalares pequeños y puntuales (timestamp de última sincronización de ventanas libres,
 *   última categoría elegida en Paso 2), sin relaciones entre filas (donde iría Room).
 * - Se usa `Context.MODE_PRIVATE` para restringir el XML exclusivamente a Llamalla.
 * - Se usa `.apply()` en lugar de `.commit()`: actualiza la copia en memoria al instante y escribe
 *   a disco de forma asíncrona sin bloquear el hilo Main.
 * - Archivo XML propio (`sprint3_offline_prefs`) separado de credenciales (`TokenStore`), ajustes
 *   de búsqueda (`AppSettings`) y Sprint 4 (`friend_matrix_prefs`).
 */
class Sprint3OfflinePreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveLastScheduleSync(userId: String, date: String, syncedAtMillis: Long) {
        prefs.edit()
            .putLong(keyFor(KEY_SYNC_AT_PREFIX, userId), syncedAtMillis)
            .putString(keyFor(KEY_SYNC_DATE_PREFIX, userId), date)
            .apply()
    }

    fun getLastScheduleSyncMillis(userId: String): Long =
        prefs.getLong(keyFor(KEY_SYNC_AT_PREFIX, userId), 0L)

    fun getLastScheduleDate(userId: String): String? =
        prefs.getString(keyFor(KEY_SYNC_DATE_PREFIX, userId), null)

    fun saveProfileDraft(userId: String, name: String, bio: String, savedAtMillis: Long) {
        prefs.edit()
            .putBoolean(keyFor(KEY_HAS_DRAFT_PREFIX, userId), true)
            .putString(keyFor(KEY_DRAFT_NAME_PREFIX, userId), name)
            .putString(keyFor(KEY_DRAFT_BIO_PREFIX, userId), bio)
            .putLong(keyFor(KEY_DRAFT_SAVED_AT_PREFIX, userId), savedAtMillis)
            .apply()
    }

    fun hasPendingProfileDraft(userId: String): Boolean =
        prefs.getBoolean(keyFor(KEY_HAS_DRAFT_PREFIX, userId), false)

    fun getPendingProfileDraftName(userId: String): String? =
        prefs.getString(keyFor(KEY_DRAFT_NAME_PREFIX, userId), null)

    fun getPendingProfileDraftBio(userId: String): String? =
        prefs.getString(keyFor(KEY_DRAFT_BIO_PREFIX, userId), null)

    fun clearProfileDraft(userId: String) {
        prefs.edit()
            .remove(keyFor(KEY_HAS_DRAFT_PREFIX, userId))
            .remove(keyFor(KEY_DRAFT_NAME_PREFIX, userId))
            .remove(keyFor(KEY_DRAFT_BIO_PREFIX, userId))
            .remove(keyFor(KEY_DRAFT_SAVED_AT_PREFIX, userId))
            .apply()
    }

    fun saveStep2CategorySelection(category: String, cardId: Int) {
        prefs.edit()
            .putString(KEY_STEP2_CATEGORY, category)
            .putInt(KEY_STEP2_CARD_ID, cardId)
            .apply()
    }

    fun getStep2Category(): String? = prefs.getString(KEY_STEP2_CATEGORY, null)

    fun getStep2CardId(): Int = prefs.getInt(KEY_STEP2_CARD_ID, -1)

    fun clearStep2Selection() {
        prefs.edit()
            .remove(KEY_STEP2_CATEGORY)
            .remove(KEY_STEP2_CARD_ID)
            .apply()
    }

    private fun keyFor(prefix: String, userId: String) = "${prefix}_$userId"

    companion object {
        private const val PREFS_NAME = "sprint3_offline_prefs"
        private const val KEY_SYNC_AT_PREFIX = "schedule_sync_at"
        private const val KEY_SYNC_DATE_PREFIX = "schedule_sync_date"
        private const val KEY_HAS_DRAFT_PREFIX = "profile_draft_pending"
        private const val KEY_DRAFT_NAME_PREFIX = "profile_draft_name"
        private const val KEY_DRAFT_BIO_PREFIX = "profile_draft_bio"
        private const val KEY_DRAFT_SAVED_AT_PREFIX = "profile_draft_saved_at"
        private const val KEY_STEP2_CATEGORY = "step2_selected_category"
        private const val KEY_STEP2_CARD_ID = "step2_selected_card_id"
    }
}
