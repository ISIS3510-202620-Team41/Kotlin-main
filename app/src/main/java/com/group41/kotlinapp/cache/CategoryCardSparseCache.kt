package com.group41.kotlinapp.cache

import androidx.collection.SparseArrayCompat
import com.group41.kotlinapp.network.FreeSlotDto

/**
 * In-memory caches backed by [SparseArrayCompat] using primitive Int keys.
 *
 * Uses sorted parallel arrays (`int[] keys` + `Object[] values`) with O(log n) binary search,
 * eliminating `Integer` autoboxing allocations and per-entry HashMap.Node overhead for small
 * Android collections (< 1000 elements).
 */
data class CategoryCardMetadata(
    val viewId: Int,
    val canonicalCategory: String,
    val displayLabel: String
)

class CategoryCardSparseCache {

    private val entries = SparseArrayCompat<CategoryCardMetadata>(8)

    @Synchronized
    fun put(viewId: Int, metadata: CategoryCardMetadata) {
        entries.put(viewId, metadata)
    }

    @Synchronized
    fun get(viewId: Int): CategoryCardMetadata? = entries.get(viewId)

    @Synchronized
    fun findFirstViewIdForCategory(canonicalCategory: String): Int? {
        for (i in 0 until entries.size()) {
            val item = entries.valueAt(i)
            if (item.canonicalCategory == canonicalCategory) {
                return entries.keyAt(i)
            }
        }
        return null
    }

    @Synchronized
    fun allEntries(): List<CategoryCardMetadata> {
        val result = ArrayList<CategoryCardMetadata>(entries.size())
        for (i in 0 until entries.size()) {
            result.add(entries.valueAt(i))
        }
        return result
    }

    @Synchronized
    fun size(): Int = entries.size()
}

/**
 * Primitive Int-keyed cache of today's free windows keyed by start minute-of-day (0..1439).
 */
class ProfileSlotSparseCache {

    private val slotsByStartMinute = SparseArrayCompat<FreeSlotDto>(16)

    @Synchronized
    fun replaceAll(slots: List<FreeSlotDto>) {
        slotsByStartMinute.clear()
        slots.forEach { slot ->
            val startMinute = parseStartMinute(slot.start)
            slotsByStartMinute.put(startMinute, slot)
        }
    }

    @Synchronized
    fun getAtMinute(startMinute: Int): FreeSlotDto? = slotsByStartMinute.get(startMinute)

    @Synchronized
    fun snapshotOrdered(): List<FreeSlotDto> {
        val result = ArrayList<FreeSlotDto>(slotsByStartMinute.size())
        for (i in 0 until slotsByStartMinute.size()) {
            result.add(slotsByStartMinute.valueAt(i))
        }
        return result
    }

    @Synchronized
    fun size(): Int = slotsByStartMinute.size()

    @Synchronized
    fun clear() {
        slotsByStartMinute.clear()
    }

    private fun parseStartMinute(iso: String): Int {
        val tIdx = iso.indexOf('T')
        if (tIdx == -1 || iso.length < tIdx + 6) return 0
        val hour = iso.substring(tIdx + 1, tIdx + 3).toIntOrNull() ?: 0
        val min = iso.substring(tIdx + 4, tIdx + 6).toIntOrNull() ?: 0
        return (hour * 60 + min).coerceIn(0, 1439)
    }
}
