package com.group41.kotlinapp.cache

import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.FriendScheduleDto

/**
 * Bounded LRU in-memory cache for FriendScheduleMatrixScreen (Sprint 4).
 *
 * Uses an access-ordered LinkedHashMap keyed by "<userId>:<date>" with automatic eviction
 * above MAX_ENTRIES so switching dates or revisiting Amigos renders in < 1 ms without leaking
 * data across user sessions.
 */
object FriendScheduleMemoryCache {

    const val MAX_ENTRIES = 14

    data class CachedDaySchedules(
        val mySlots: List<FreeSlotDto>,
        val friendSchedules: List<FriendScheduleDto>,
        val cachedAtMillis: Long
    )

    private val entries = object : LinkedHashMap<String, CachedDaySchedules>(
        (MAX_ENTRIES / 0.75f).toInt() + 1,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDaySchedules>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    @Synchronized
    fun get(userId: String, date: String): CachedDaySchedules? = entries[key(userId, date)]

    @Synchronized
    fun put(
        userId: String,
        date: String,
        mySlots: List<FreeSlotDto>,
        friendSchedules: List<FriendScheduleDto>,
        cachedAtMillis: Long = System.currentTimeMillis()
    ) {
        entries[key(userId, date)] = CachedDaySchedules(
            mySlots = mySlots.toList(),
            friendSchedules = friendSchedules.toList(),
            cachedAtMillis = cachedAtMillis
        )
    }

    @Synchronized
    fun clearForUser(userId: String) {
        val prefix = "$userId:"
        val iter = entries.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next().startsWith(prefix)) {
                iter.remove()
            }
        }
    }

    @Synchronized
    fun clearAll() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    private fun key(userId: String, date: String): String = "$userId:$date"
}
