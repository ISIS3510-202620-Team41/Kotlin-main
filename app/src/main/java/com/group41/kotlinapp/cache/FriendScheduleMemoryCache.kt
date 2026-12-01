package com.group41.kotlinapp.cache

import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.FriendScheduleDto

/**
 * Caché en memoria RAM con política LRU acotada para `FriendScheduleMatrixScreen` (Sprint 4).
 *
 * POR QUÉ ESTA ESTRUCTURA Y ESTOS PARÁMETROS:
 * - Usa `LinkedHashMap` con `accessOrder = true` (evicción Least Recently Used) sobrescribiendo
 *   el hook `removeEldestEntry(size > MAX_ENTRIES)`, igual que `LruCache`.
 * - Capacidad inicial `(MAX_ENTRIES / 0.75f).toInt() + 1` (= 19 -> 32 buckets en potencia de 2):
 *   evita que la tabla haga rehashing al llegar al 75% de ocupación con 14 entradas.
 * - `MAX_ENTRIES = 14`: almacena hasta 2 semanas de horarios por usuario en RAM con lectura O(1)
 *   (< 1 ms al cambiar de fecha o volver a entrar a Amigos) sin riesgo de OutOfMemoryError.
 * - Clave compuesta `"$userId:$date"` para que un cambio de cuenta nunca muestre horarios ajenos.
 * - `@Synchronized`: LinkedHashMap con `accessOrder = true` modifica punteros internos incluso en
 *   `get()`, por lo que requiere sincronización entre `Dispatchers.IO` y `Dispatchers.Main`.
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
        true // accessOrder = true: cada get() o put() mueve la fecha consultada al final (MRU)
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
