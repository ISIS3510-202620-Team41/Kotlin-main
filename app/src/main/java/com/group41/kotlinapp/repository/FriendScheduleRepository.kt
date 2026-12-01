package com.group41.kotlinapp.repository

import android.content.Context
import com.group41.kotlinapp.cache.FriendScheduleMemoryCache
import com.group41.kotlinapp.network.ApiClient
import com.group41.kotlinapp.network.ApiService
import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.FriendRequestDto
import com.group41.kotlinapp.network.FriendScheduleDto
import com.group41.kotlinapp.network.RespondFriendRequestBody
import com.group41.kotlinapp.network.SendFriendRequestBody
import com.group41.kotlinapp.network.UserDto
import com.group41.kotlinapp.storage.FriendScheduleLocalStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Repositorio de Horarios de Amigos y Disponibilidad Compartida (Sprint 4).
 *
 * ESTRATEGIA DE 3 NIVELES (Red -> LRU RAM -> Almacenamiento Local):
 * 1. Online: lanza `api.myGaps(date)` y `api.friendSchedules(date)` en paralelo usando `async`
 *    sobre `Dispatchers.IO`, reduciendo la latencia a la petición más lenta y no a la suma de ambas.
 *    Luego hidrata `FriendScheduleMemoryCache` (RAM) y `FriendScheduleLocalStore` (`filesDir`).
 * 2. Offline / fallo de red: consulta primero la caché LRU en RAM (`< 1 ms`) y, si la app se cerró
 *    y reabrió en Modo Avión, rehidrata desde el archivo JSON en `filesDir` sin mostrar pantallas vacías.
 */
interface FriendScheduleRepository {
    data class DayMatrixFetchResult(
        val mySlots: List<FreeSlotDto>,
        val friendSchedules: List<FriendScheduleDto>,
        val fromLocalCache: Boolean,
        val cachedAtMillis: Long
    )

    suspend fun loadDayMatrix(userId: String, date: String, online: Boolean): DayMatrixFetchResult
    suspend fun getFriends(): List<UserDto>
    suspend fun getFriendSchedules(date: String): List<FriendScheduleDto>
    suspend fun getMyFreeSlots(date: String): List<FreeSlotDto>
    suspend fun sendFriendRequest(email: String): FriendRequestDto
    suspend fun getPendingFriendRequests(): List<FriendRequestDto>
    suspend fun respondFriendRequest(requestId: String, accept: Boolean): FriendRequestDto
    fun getPreferredMinMinutes(): Int
    fun savePreferredMinMinutes(minutes: Int)
}

class ApiFriendScheduleRepository(
    private val api: ApiService = ApiClient.api,
    private val localStore: FriendScheduleLocalStore? = null,
    private val memoryCache: FriendScheduleMemoryCache = FriendScheduleMemoryCache
) : FriendScheduleRepository {

    constructor(context: Context) : this(
        api = ApiClient.api,
        localStore = FriendScheduleLocalStore(context),
        memoryCache = FriendScheduleMemoryCache
    )

    override suspend fun loadDayMatrix(
        userId: String,
        date: String,
        online: Boolean
    ): FriendScheduleRepository.DayMatrixFetchResult = withContext(Dispatchers.IO) {
        if (online) {
            try {
                val (slots, schedules) = coroutineScope {
                    val mySlotsJob = async { api.myGaps(date).free }
                    val friendsJob = async { api.friendSchedules(date) }
                    mySlotsJob.await() to friendsJob.await()
                }
                val now = System.currentTimeMillis()
                memoryCache.put(userId, date, slots, schedules, now)
                localStore?.saveDayMatrix(userId, date, slots, schedules, now)
                return@withContext FriendScheduleRepository.DayMatrixFetchResult(
                    mySlots = slots,
                    friendSchedules = schedules,
                    fromLocalCache = false,
                    cachedAtMillis = now
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to LRU memory cache or disk persistence below
            }
        }

        // Offline fallback: 1. Bounded LRU RAM cache -> 2. Private filesDir JSON persistence
        memoryCache.get(userId, date)?.let { cached ->
            return@withContext FriendScheduleRepository.DayMatrixFetchResult(
                mySlots = cached.mySlots,
                friendSchedules = cached.friendSchedules,
                fromLocalCache = true,
                cachedAtMillis = cached.cachedAtMillis
            )
        }

        val fromDisk = localStore?.readDayMatrix(userId, date)
        if (fromDisk != null) {
            memoryCache.put(userId, date, fromDisk.mySlots, fromDisk.friendSchedules, fromDisk.savedAtMillis)
            return@withContext FriendScheduleRepository.DayMatrixFetchResult(
                mySlots = fromDisk.mySlots,
                friendSchedules = fromDisk.friendSchedules,
                fromLocalCache = true,
                cachedAtMillis = fromDisk.savedAtMillis
            )
        }

        FriendScheduleRepository.DayMatrixFetchResult(
            mySlots = emptyList(),
            friendSchedules = emptyList(),
            fromLocalCache = true,
            cachedAtMillis = 0L
        )
    }

    override suspend fun getFriends(): List<UserDto> = api.listFriends()

    override suspend fun getFriendSchedules(date: String): List<FriendScheduleDto> =
        loadDayMatrix(currentUserKey(), date, ApiClient.isOnline()).friendSchedules

    override suspend fun getMyFreeSlots(date: String): List<FreeSlotDto> =
        loadDayMatrix(currentUserKey(), date, ApiClient.isOnline()).mySlots

    override suspend fun sendFriendRequest(email: String): FriendRequestDto =
        api.sendFriendRequest(SendFriendRequestBody(email.trim().lowercase()))

    override suspend fun getPendingFriendRequests(): List<FriendRequestDto> =
        api.pendingFriendRequests()

    override suspend fun respondFriendRequest(requestId: String, accept: Boolean): FriendRequestDto =
        api.respondFriendRequest(requestId, RespondFriendRequestBody(accept))

    override fun getPreferredMinMinutes(): Int = localStore?.getPreferredMinMinutes() ?: 0

    override fun savePreferredMinMinutes(minutes: Int) {
        localStore?.savePreferredMinMinutes(minutes)
    }

    private fun currentUserKey(): String =
        runCatching { ApiClient.tokens.userId }.getOrNull()?.takeIf { it.isNotBlank() } ?: "default"
}
