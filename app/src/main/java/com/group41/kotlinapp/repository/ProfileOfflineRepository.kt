package com.group41.kotlinapp.repository

import android.content.Context
import com.group41.kotlinapp.App
import com.group41.kotlinapp.cache.ProfileSlotSparseCache
import com.group41.kotlinapp.data.local.dao.ProfileFreeSlotDao
import com.group41.kotlinapp.data.local.entity.ProfileFreeSlotEntity
import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.UserDto
import com.group41.kotlinapp.storage.OfflineLocalFilesStore
import com.group41.kotlinapp.storage.ProfileCache
import com.group41.kotlinapp.storage.Sprint3OfflinePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Repositorio de conectividad eventual y multi-hilo para ProfileActivity (Sprint 3).
 *
 * ARQUITECTURA DE HILOS (Multi-Threading - Viva Voce 3):
 * - Corrutina externa en `withContext(Dispatchers.IO)` para no bloquear jamás el hilo Main.
 * - Adentro abre `coroutineScope` y lanza **múltiples corrutinas anidadas con `Dispatchers.IO`**
 *   (`launch(Dispatchers.IO)` y `async(Dispatchers.IO)`) para leer o escribir Room (SQLite) y
 *   archivos JSON privados (`filesDir`) en paralelo.
 *
 * ESTRATEGIA OFFLINE (Eventual Connectivity + Local Storage + SparseArrayCompat):
 * - Online: consulta `GET /api/schedules/me/gaps` vía `ScheduleRepository` y actualiza en paralelo
 *   Room (`profile_free_slots`), archivo JSON en `filesDir`, `SharedPreferences` y `ProfileSlotSparseCache`.
 * - Offline: lee concurrentemente desde Room y archivo local en disco sin esperar timeout de red.
 */
class ProfileOfflineRepository(
    private val slotDao: ProfileFreeSlotDao,
    private val localFiles: OfflineLocalFilesStore,
    private val offlinePrefs: Sprint3OfflinePreferences,
    private val slotCache: ProfileSlotSparseCache = ProfileSlotSparseCache(),
    private val scheduleRepo: ScheduleRepository = ApiScheduleRepository()
) {
    constructor(context: Context) : this(
        slotDao = (context.applicationContext as App).database.profileFreeSlotDao(),
        localFiles = OfflineLocalFilesStore(context),
        offlinePrefs = Sprint3OfflinePreferences(context)
    )

    data class ProfileOfflineLoadResult(
        val slots: List<FreeSlotDto>,
        val fromLocalCache: Boolean,
        val lastSyncedMillis: Long,
        val hasPendingDraft: Boolean,
        val draftName: String?,
        val draftBio: String?
    )

    suspend fun loadFreeSlotsWithNestedIo(
        userId: String,
        date: String,
        online: Boolean,
        userSnapshot: UserDto?
    ): ProfileOfflineLoadResult = withContext(Dispatchers.IO) { // Corrutina externa en I/O
        if (online) {
            try {
                val remoteSlots = scheduleRepo.freeSlots(date)
                val now = System.currentTimeMillis()
                val entities = remoteSlots.mapIndexed { idx, slot ->
                    ProfileFreeSlotEntity(
                        userId = userId,
                        date = date,
                        slotIndex = idx,
                        startIso = slot.start,
                        endIso = slot.end,
                        updatedAt = now
                    )
                }

                // Múltiples corrutinas internas usando Dispatchers.IO dentro de la corrutina externa I/O:
                // persistimos en Room y en archivo local simultáneamente, y coroutineScope espera a ambas.
                coroutineScope {
                    val roomJob = launch(Dispatchers.IO) {
                        slotDao.replaceForDate(userId, date, entities)
                    }
                    val fileJob = launch(Dispatchers.IO) {
                        localFiles.writeProfileSchedule(
                            OfflineLocalFilesStore.ScheduleFileSnapshot(
                                userId = userId,
                                userName = userSnapshot?.name,
                                userBio = userSnapshot?.bio,
                                date = date,
                                slots = remoteSlots,
                                savedAtMillis = now
                            )
                        )
                    }
                    roomJob.join()
                    fileJob.join()
                }

                offlinePrefs.saveLastScheduleSync(userId, date, now)
                slotCache.replaceAll(remoteSlots)

                return@withContext ProfileOfflineLoadResult(
                    slots = slotCache.snapshotOrdered(),
                    fromLocalCache = false,
                    lastSyncedMillis = now,
                    hasPendingDraft = offlinePrefs.hasPendingProfileDraft(userId),
                    draftName = offlinePrefs.getPendingProfileDraftName(userId),
                    draftBio = offlinePrefs.getPendingProfileDraftBio(userId)
                )
            } catch (e: CancellationException) {
                // Nunca tragamos CancellationException: respeta cancelación cooperativa del lifecycleScope.
                throw e
            } catch (_: Exception) {
                // Si la red falla de verdad a mitad de camino, caemos al respaldo local abajo.
            }
        }

        // Modo Offline o fallo de red: leemos Room + Archivo JSON local en paralelo (corrutinas IO anidadas).
        coroutineScope {
            val roomSlotsDeferred = async(Dispatchers.IO) {
                slotDao.getSlotsForDate(userId, date).map { FreeSlotDto(it.startIso, it.endIso) }
            }
            val fileSnapshotDeferred = async(Dispatchers.IO) {
                localFiles.readProfileSchedule(userId)
            }

            val roomSlots = roomSlotsDeferred.await()
            val fileSnapshot = fileSnapshotDeferred.await()

            val resolvedSlots = when {
                roomSlots.isNotEmpty() -> roomSlots
                fileSnapshot != null && fileSnapshot.date == date -> fileSnapshot.slots
                slotCache.size() > 0 -> slotCache.snapshotOrdered()
                else -> emptyList()
            }

            if (resolvedSlots.isNotEmpty()) {
                slotCache.replaceAll(resolvedSlots)
            }

            val syncedMillis = offlinePrefs.getLastScheduleSyncMillis(userId).let { saved ->
                if (saved > 0L) saved else fileSnapshot?.savedAtMillis ?: 0L
            }

            ProfileOfflineLoadResult(
                slots = resolvedSlots,
                fromLocalCache = true,
                lastSyncedMillis = syncedMillis,
                hasPendingDraft = offlinePrefs.hasPendingProfileDraft(userId),
                draftName = offlinePrefs.getPendingProfileDraftName(userId),
                draftBio = offlinePrefs.getPendingProfileDraftBio(userId)
            )
        }
    }

    suspend fun saveOfflineProfileDraft(
        context: Context,
        currentUser: UserDto,
        newName: String,
        newBio: String,
        date: String
    ): UserDto = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val updatedUser = currentUser.copy(name = newName, bio = newBio)

        coroutineScope {
            val prefsJob = launch(Dispatchers.IO) {
                offlinePrefs.saveProfileDraft(currentUser.id, newName, newBio, now)
                ProfileCache.save(context, updatedUser)
            }
            val fileJob = launch(Dispatchers.IO) {
                val existingSlots = slotDao.getSlotsForDate(currentUser.id, date)
                    .map { FreeSlotDto(it.startIso, it.endIso) }
                    .ifEmpty { slotCache.snapshotOrdered() }
                localFiles.writeProfileSchedule(
                    OfflineLocalFilesStore.ScheduleFileSnapshot(
                        userId = currentUser.id,
                        userName = newName,
                        userBio = newBio,
                        date = date,
                        slots = existingSlots,
                        savedAtMillis = now
                    )
                )
            }
            prefsJob.join()
            fileJob.join()
        }

        updatedUser
    }

    /** Exporta explícitamente en `filesDir` un resumen JSON consultable offline desde Perfil. */
    suspend fun exportLocalSummaryFile(
        user: UserDto,
        date: String,
        slots: List<FreeSlotDto>
    ): File = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        localFiles.writeProfileSchedule(
            OfflineLocalFilesStore.ScheduleFileSnapshot(
                userId = user.id,
                userName = user.name,
                userBio = user.bio,
                date = date,
                slots = slots,
                savedAtMillis = now
            )
        )
    }

    /** Limpia el estado local del usuario saliente para aislar cuentas al cerrar sesión. */
    suspend fun clearUserOfflineState(userId: String) = withContext(Dispatchers.IO) {
        slotCache.clear()
        slotDao.deleteForUser(userId)
        offlinePrefs.clearProfileDraft(userId)
    }
}
