package com.photovault.multidrive.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.photovault.multidrive.data.local.entity.AccountEntity
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.media.DuplicateCheckResult
import com.photovault.multidrive.domain.media.DuplicateDetector
import com.photovault.multidrive.domain.media.MediaAnalyzer
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.MediaType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DuplicateAndDatabaseIntegrityTest {

    private lateinit var context: Context
    private lateinit var db: PhotoVaultDatabase
    private lateinit var duplicateDetector: DuplicateDetector

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PhotoVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        duplicateDetector = DuplicateDetector(
            cloudFileDao = db.cloudFileDao(),
            uploadTaskDao = db.uploadTaskDao(),
            mediaItemDao = db.mediaItemDao(),
            uploadHistoryDao = db.uploadHistoryDao(),
            accountDao = db.accountDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `SHA-256 duplicate detection relies on file content rather than filename`() = runTest {
        val bytesA = "identical-photo-binary-payload-12345".toByteArray()
        val bytesB = "different-photo-binary-payload-99999".toByteArray()

        val hash1 = MediaAnalyzer.computeSha256(ByteArrayInputStream(bytesA))
        val hash2 = MediaAnalyzer.computeSha256(ByteArrayInputStream(bytesA))
        val hash3 = MediaAnalyzer.computeSha256(ByteArrayInputStream(bytesB))

        assertEquals(hash1.sha256Hex, hash2.sha256Hex)
        assertNotEquals(hash1.sha256Hex, hash3.sha256Hex)
        assertEquals(bytesA.size.toLong(), hash1.totalBytes)

        val account = AccountEntity("acc1", "one@gmail.com", "One", provider = CloudProvider.GOOGLE_DRIVE)
        db.accountDao().upsertAccount(account)

        val mediaOriginal = MediaItemEntity(
            mediaId = "m1",
            contentUri = "content://media/1",
            displayName = "IMG_001.jpg",
            mimeType = "image/jpeg",
            mediaType = MediaType.PHOTO,
            sizeBytes = hash1.totalBytes,
            sha256Hash = hash1.sha256Hex,
            dateTaken = 1000L,
            backupStatus = BackupStatus.BACKED_UP,
            destinationAccountId = "acc1",
            destinationProvider = CloudProvider.GOOGLE_DRIVE,
            remoteFileId = "drive_file_1"
        )
        db.mediaItemDao().upsert(mediaOriginal)
        db.cloudFileDao().insertStrict(
            CloudFileEntity(
                cloudFileId = "cf1",
                mediaId = "m1",
                sha256Hash = hash1.sha256Hex,
                accountId = "acc1",
                provider = CloudProvider.GOOGLE_DRIVE,
                remoteFileId = "drive_file_1",
                remoteFileName = "IMG_001.jpg",
                mimeType = "image/jpeg",
                sizeBytes = hash1.totalBytes
            )
        )

        // Renamed copy with SAME content -> detected as verified duplicate!
        val checkRenamedSameContent = duplicateDetector.checkBeforeUpload(hash2.sha256Hex)
        assertTrue(checkRenamedSameContent is DuplicateCheckResult.VerifiedCloudDuplicate)

        // Different file even with SAME filename -> allowed (Unique)!
        val checkSameNameDifferentContent = duplicateDetector.checkBeforeUpload(hash3.sha256Hex)
        assertTrue(checkSameNameDifferentContent is DuplicateCheckResult.Unique)
    }

    @Test
    fun `database enforces UNIQUE sha256Hash on cloud_files and foreign key cascades`() = runTest {
        val acc1 = AccountEntity("acc1", "a@gmail.com", "A", provider = CloudProvider.GOOGLE_DRIVE)
        val acc2 = AccountEntity("acc2", "b@gmail.com", "B", provider = CloudProvider.GOOGLE_PHOTOS)
        db.accountDao().upsertAccount(acc1)
        db.accountDao().upsertAccount(acc2)
        db.storageInfoDao().upsert(StorageInfoEntity("acc1", totalBytes = 1000, usedBytes = 200, availableBytes = 800, isCapacityKnown = true))
        db.albumDao().upsert(AlbumEntity("alb1", "Vacation", accountId = "acc1"))
        db.appSettingsDao().upsert(AppSettingsEntity(languageCode = "bn"))

        val media = MediaItemEntity(
            mediaId = "m1",
            contentUri = "content://media/10",
            displayName = "sunset.jpg",
            mimeType = "image/jpeg",
            mediaType = MediaType.PHOTO,
            sizeBytes = 5000L,
            sha256Hash = "deadbeef0123456789",
            dateTaken = 2000L,
            albumId = "alb1"
        )
        db.mediaItemDao().upsert(media)
        db.uploadTaskDao().upsert(
            UploadTaskEntity("t1", "m1", media.sha256Hash, assignedAccountId = "acc1", totalBytes = 5000L)
        )

        db.cloudFileDao().insertStrict(
            CloudFileEntity("cf1", "m1", media.sha256Hash, "acc1", CloudProvider.GOOGLE_DRIVE, "remote_1", null, "sunset.jpg", "image/jpeg", 5000L)
        )

        // Attempting to insert a second managed cloud destination for the same SHA-256 MUST fail
        var constraintViolated = false
        try {
            db.cloudFileDao().insertStrict(
                CloudFileEntity("cf2", "m1", media.sha256Hash, "acc2", CloudProvider.GOOGLE_PHOTOS, "remote_2", null, "sunset.jpg", "image/jpeg", 5000L)
            )
        } catch (_: SQLiteConstraintException) {
            constraintViolated = true
        }
        assertTrue("UNIQUE sha256Hash constraint must block duplicate cloud_files", constraintViolated)
        assertEquals(1, db.cloudFileDao().countBySha256(media.sha256Hash))

        // Deleting acc1 must CASCADE delete storage_info and cloud_files while preserving media_items (SET_NULL)
        db.accountDao().deleteAccount("acc1")
        assertNull(db.storageInfoDao().getByAccountId("acc1"))
        assertNull(db.cloudFileDao().findBySha256(media.sha256Hash))
        assertNotNull(db.mediaItemDao().getById("m1"))
        assertEquals("bn", db.appSettingsDao().getSettings()?.languageCode)
    }

    @Test
    fun `MIGRATION_1_2 upgrades schema cleanly without losing existing rows`() {
        val dbName = "migration_test.db"
        context.deleteDatabase(dbName)

        // Create a minimal v1 SQLite database manually with accounts + upload_tasks tables missing v2 columns
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE accounts (accountId TEXT PRIMARY KEY NOT NULL, email TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE upload_tasks (taskId TEXT PRIMARY KEY NOT NULL, mediaId TEXT NOT NULL)")
                    db.execSQL("INSERT INTO accounts (accountId, email) VALUES ('a1', 'migrated@gmail.com')")
                    db.execSQL("INSERT INTO upload_tasks (taskId, mediaId) VALUES ('t1', 'm1')")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        val sqliteDb = helper.writableDatabase
        PhotoVaultDatabase.MIGRATION_1_2.migrate(sqliteDb)

        // Verify both v2 columns exist and original rows are intact
        sqliteDb.query("SELECT accountId, email, driveRootFolderId FROM accounts WHERE accountId = 'a1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("migrated@gmail.com", cursor.getString(1))
            assertTrue(cursor.isNull(2))
        }
        sqliteDb.query("SELECT taskId, selectionReason FROM upload_tasks WHERE taskId = 't1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("t1", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        helper.close()
        context.deleteDatabase(dbName)
    }
}
