package com.group41.kotlinapp.repository

import com.group41.kotlinapp.cache.FriendScheduleMemoryCache
import com.group41.kotlinapp.network.ApiService
import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.FriendScheduleDto
import com.group41.kotlinapp.network.GapsResponse
import com.group41.kotlinapp.network.UserDto
import com.group41.kotlinapp.storage.FriendScheduleLocalStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.lang.reflect.Proxy

class FriendScheduleCachingAndOfflineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        FriendScheduleMemoryCache.clearAll()
    }

    @Test
    fun `bounded LRU memory cache evicts oldest accessed day beyond capacity`() {
        val sampleSlots = listOf(FreeSlotDto("2026-12-01T10:00:00-05:00", "2026-12-01T12:00:00-05:00"))
        for (i in 1..15) {
            // Access day 1 again before overflow so day 2 becomes least recently used
            if (i == 15) {
                FriendScheduleMemoryCache.get("u1", "2026-12-01")
            }
            val day = "2026-12-${i.toString().padStart(2, '0')}"
            FriendScheduleMemoryCache.put("u1", day, sampleSlots, emptyList(), cachedAtMillis = i.toLong())
        }

        assertEquals(FriendScheduleMemoryCache.MAX_ENTRIES, FriendScheduleMemoryCache.size())
        assertTrue(FriendScheduleMemoryCache.get("u1", "2026-12-01") != null)
        assertNull(FriendScheduleMemoryCache.get("u1", "2026-12-02"))
    }

    @Test
    fun `offline load recovers friend schedules from local storage after memory cache clear`() = runBlocking {
        val store = FriendScheduleLocalStore(tempFolder.newFolder("friend_matrix_disk"))
        val friend = UserDto("f-1", "martin@uniandes.edu.co", "Martín", null, null)
        val mySlots = listOf(FreeSlotDto("2026-12-01T10:00:00-05:00", "2026-12-01T12:00:00-05:00"))
        val friendSchedules = listOf(FriendScheduleDto(friend, mySlots))
        var failNetwork = false

        val fakeApi = Proxy.newProxyInstance(
            ApiService::class.java.classLoader,
            arrayOf(ApiService::class.java)
        ) { _, method, _ ->
            if (failNetwork) throw IOException("Airplane mode")
            when (method.name) {
                "myGaps" -> GapsResponse("2026-12-01", "America/Bogota", mySlots)
                "friendSchedules" -> friendSchedules
                else -> error("Unexpected call: ${method.name}")
            }
        } as ApiService

        val repo = ApiFriendScheduleRepository(
            api = fakeApi,
            localStore = store,
            memoryCache = FriendScheduleMemoryCache
        )

        // 1. Online load stores into LRU memory cache + filesDir JSON storage
        val onlineResult = repo.loadDayMatrix("u1", "2026-12-01", online = true)
        assertFalse(onlineResult.fromLocalCache)
        assertEquals(1, onlineResult.mySlots.size)
        assertEquals(1, onlineResult.friendSchedules.size)

        // 2. Simulate full process death (empty RAM cache) while offline
        FriendScheduleMemoryCache.clearAll()
        failNetwork = true

        val offlineResult = repo.loadDayMatrix("u1", "2026-12-01", online = false)
        assertTrue(offlineResult.fromLocalCache)
        assertEquals(1, offlineResult.mySlots.size)
        assertEquals("Martín", offlineResult.friendSchedules.single().friend.name)
    }
}
