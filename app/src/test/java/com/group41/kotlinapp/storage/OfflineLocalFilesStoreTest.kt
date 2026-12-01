package com.group41.kotlinapp.storage

import com.group41.kotlinapp.network.FreeSlotDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineLocalFilesStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `writes and reads profile schedule json snapshot in private folder`() {
        val store = OfflineLocalFilesStore(tempFolder.newFolder("offline_files"))
        val snapshot = OfflineLocalFilesStore.ScheduleFileSnapshot(
            userId = "user-123",
            userName = "Tomas",
            userBio = "Ingenieria",
            date = "2026-12-01",
            slots = listOf(FreeSlotDto("2026-12-01T10:00:00-05:00", "2026-12-01T12:00:00-05:00")),
            savedAtMillis = 1_700_000_000_000L
        )

        val file = store.writeProfileSchedule(snapshot)
        assert(file.exists())

        val loaded = store.readProfileSchedule("user-123")
        assertNotNull(loaded)
        assertEquals("Tomas", loaded?.userName)
        assertEquals("2026-12-01", loaded?.date)
        assertEquals(1, loaded?.slots?.size)
        assertEquals("2026-12-01T10:00:00-05:00", loaded?.slots?.first()?.start)
    }

    @Test
    fun `writes and reads step2 category draft file`() {
        val store = OfflineLocalFilesStore(tempFolder.newFolder("offline_drafts"))
        assertNull(store.readStep2Draft())

        store.writeStep2Draft(
            OfflineLocalFilesStore.Step2DraftFile(
                category = "DEPORTES",
                cardId = 42,
                title = "Partido",
                savedAtMillis = 1_700_000_123_000L
            )
        )

        val restored = store.readStep2Draft()
        assertNotNull(restored)
        assertEquals("DEPORTES", restored?.category)
        assertEquals(42, restored?.cardId)
        assertEquals("Partido", restored?.title)
    }
}
