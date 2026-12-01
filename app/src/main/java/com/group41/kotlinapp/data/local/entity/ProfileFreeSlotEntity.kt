package com.group41.kotlinapp.data.local.entity

import androidx.room.Entity

/**
 * Room entity persisting daily free-time windows shown in ProfileActivity.
 *
 * Scoped by userId and ISO date (yyyy-MM-dd) so profile free slots remain
 * available across app restarts when the device is offline.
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
