package com.group41.kotlinapp.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.group41.kotlinapp.data.local.entity.ProfileFreeSlotEntity

/**
 * DAO de Room para consultar y actualizar atómicamente las ventanas libres de ProfileActivity.
 *
 * `@Transaction` garantiza que borrar las franjas previas de una fecha e insertar las nuevas ocurra
 * en una única transacción SQLite: si ocurre un fallo a mitad, no quedan datos corruptos ni vacíos.
 */
@Dao
interface ProfileFreeSlotDao {

    @Query("SELECT * FROM profile_free_slots WHERE userId = :userId AND date = :date ORDER BY slotIndex ASC")
    suspend fun getSlotsForDate(userId: String, date: String): List<ProfileFreeSlotEntity>

    @Upsert
    suspend fun upsertAll(slots: List<ProfileFreeSlotEntity>)

    @Query("DELETE FROM profile_free_slots WHERE userId = :userId AND date = :date")
    suspend fun deleteForDate(userId: String, date: String)

    @Query("DELETE FROM profile_free_slots WHERE userId = :userId")
    suspend fun deleteForUser(userId: String)

    @Transaction
    suspend fun replaceForDate(userId: String, date: String, slots: List<ProfileFreeSlotEntity>) {
        deleteForDate(userId, date)
        if (slots.isNotEmpty()) {
            upsertAll(slots)
        }
    }
}
