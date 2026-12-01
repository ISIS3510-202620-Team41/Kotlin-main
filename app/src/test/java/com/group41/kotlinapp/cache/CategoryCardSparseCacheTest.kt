package com.group41.kotlinapp.cache

import com.group41.kotlinapp.network.FreeSlotDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryCardSparseCacheTest {

    @Test
    fun `stores and resolves category metadata by primitive int id`() {
        val cache = CategoryCardSparseCache()
        cache.put(101, CategoryCardMetadata(101, "ENTRETENIMIENTO", "Comida"))
        cache.put(205, CategoryCardMetadata(205, "DEPORTES", "Deporte"))

        assertEquals(2, cache.size())
        assertEquals("Deporte", cache.get(205)?.displayLabel)
        assertEquals(101, cache.findFirstViewIdForCategory("ENTRETENIMIENTO"))
        assertNull(cache.findFirstViewIdForCategory("OTRA"))
    }

    @Test
    fun `orders free slots by start minute-of-day without integer boxing keys`() {
        val cache = ProfileSlotSparseCache()
        cache.replaceAll(
            listOf(
                FreeSlotDto("2026-12-01T16:00:00-05:00", "2026-12-01T18:00:00-05:00"),
                FreeSlotDto("2026-12-01T08:30:00-05:00", "2026-12-01T10:00:00-05:00")
            )
        )

        assertEquals(2, cache.size())
        assertEquals("2026-12-01T08:30:00-05:00", cache.getAtMinute(8 * 60 + 30)?.start)
        assertEquals(
            listOf("2026-12-01T08:30:00-05:00", "2026-12-01T16:00:00-05:00"),
            cache.snapshotOrdered().map { it.start }
        )
    }
}
