package com.opentune.data.offline

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OfflineAccountStoreTest {
    private val dir: File = Files.createTempDirectory("offline-accounts").toFile()

    @Test fun followsLiveInTheSqliteDatabase() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        OfflineAccountStore.init(context)
        assertEquals(1, OfflineAccountStore.accounts.value.size)
        assertTrue(OfflineAccountStore.currentAccount.value?.name?.isNotBlank() == true)

        OfflineAccountStore.follow("MPREb_1", "Artist", "https://example.com/cover.jpg", setOf("MPREb_0"))
        assertTrue(OfflineAccountStore.isFollowed("MPREb_1"))

        OfflineAccountStore.unfollow("MPREb_1")
        assertFalse(OfflineAccountStore.isFollowed("MPREb_1"))
    }

    @Test fun theDatabaseFileIsTheOneTheBackupIsMadeOf() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        OfflineAccountStore.init(context)
        val db = OfflineAccountStore.databaseFile()
        assertTrue(db.exists())
        assertEquals("opentune_offline.db", db.name)

        val backup = File(dir, "opentune_offline_backup.db")
        assertTrue(OfflineAccountStore.backup(context, backup))
        assertTrue(backup.exists())
        backup.copyTo(File(dir, "opentune_offline_backup_copy.db"))
        assertTrue(OfflineAccountStore.restore(context, File(dir, "opentune_offline_backup_copy.db")))
        OfflineAccountStore.refresh()
        assertTrue(OfflineAccountStore.follows().isEmpty())
    }
}
