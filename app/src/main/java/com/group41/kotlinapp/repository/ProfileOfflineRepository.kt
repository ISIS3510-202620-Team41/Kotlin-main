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
 * Coordinates offline persistence and multi-threaded IO loading for ProfileActivity.
 *
 * Uses nested Dispatchers.IO coroutines inside an outer Dispatchers.IO scope to concurrently
 * access Room (relational DB), SharedPreferences, private local JSON files (filesDir), and
 * the Primitive-Int SparseArrayCompat cache without sharing any Sprint 4 components.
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

    /**
     * Loads today's free windows using nested Dispatchers.IO coroutines.
     *
     * If online, fetches from backend and concurrently persists into Room, private filesDir,
     * and SharedPreferences. If offline or network fails, merges Room, local file fallback,
     * and SharedPreferences metadata concurrently.
     */
    suspend fun loadFreeSlotsWithNestedIo(
        userId: String,
        date: String,
        online: Boolean,
        userSnapshot: UserDto?
    ): ProfileOfflineLoadResult = withContext(Dispatchers.IO) {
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

                // Nested concurrent IO coroutines inside outer Dispatchers.IO scope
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
                throw e
            } catch (_: Exception) {
                // Fall through to local sources below
            }
        }

        // Offline or network fallback: read Room + local JSON file concurrently in nested IO coroutines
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

    /**
     * Saves an offline profile edit (name & bio) locally across SharedPreferences, ProfileCache,
     * and the private local JSON snapshot using nested Dispatchers.IO coroutines.
     */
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

    data class ExportedSummaryResult(
        val internalFile: File,
        val downloadsFileName: String?
    )

    /**
     * Explicitly writes the current profile + free schedule summary to an offline local file
     * in filesDir and a readable copy in public Downloads.
     */
    suspend fun exportLocalSummaryFile(
        user: UserDto,
        date: String,
        slots: List<FreeSlotDto>
    ): ExportedSummaryResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val snapshot = OfflineLocalFilesStore.ScheduleFileSnapshot(
            userId = user.id,
            userName = user.name,
            userBio = user.bio,
            date = date,
            slots = slots,
            savedAtMillis = now
        )
        val internalFile = localFiles.writeProfileSchedule(snapshot)
        val downloadsName = localFiles.exportProfileScheduleToDownloads(snapshot)
        ExportedSummaryResult(internalFile = internalFile, downloadsFileName = downloadsName)
    }

    suspend fun clearUserOfflineState(userId: String) = withContext(Dispatchers.IO) {
        slotCache.clear()
        slotDao.deleteForUser(userId)
        offlinePrefs.clearProfileDraft(userId)
    }
}
