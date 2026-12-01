package com.group41.kotlinapp.data.local.entity

import androidx.room.Entity

/**
 * Entidad Room que persiste las ventanas libres diarias mostradas en ProfileActivity (Sprint 3 - 10 pts).
 *
 * POR QUÉ ROOM Y ESTA CLAVE PRIMARIA COMPUESTA (`userId`, `date`, `slotIndex`):
 * - `userId` aísla los horarios por cuenta (si cambia de usuario en el teléfono no ve huecos de otro).
 * - `date` + `slotIndex` permite guardar múltiples franjas ordenadas por día y reemplazar atómicamente
 *   las de una fecha cuando el backend responde de nuevo (`@Transaction replaceForDate`).
 * - A diferencia de Sprint 4 (`user_enrollments` o `deals`), esta tabla pertenece solo a ProfileActivity.
 */
@Entity(
    tableName = "profile_free_slots",
    primaryKeys = ["userId", "date", "slotIndex"]
)
data class ProfileFreeSlotEntity(
    val userId: String,
    val date: String,
    val slotIndex: Int,
    val startIso: String,
    val endIso: String,
    val updatedAt: Long
)
