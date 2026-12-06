package com.photovault.multidrive.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.photovault.multidrive.data.local.dao.AccountDao
import com.photovault.multidrive.data.local.dao.AlbumDao
import com.photovault.multidrive.data.local.dao.AppSettingsDao
import com.photovault.multidrive.data.local.dao.CloudFileDao
import com.photovault.multidrive.data.local.dao.MediaItemDao
import com.photovault.multidrive.data.local.dao.StorageInfoDao
import com.photovault.multidrive.data.local.dao.UploadHistoryDao
import com.photovault.multidrive.data.local.dao.UploadTaskDao
import com.photovault.multidrive.data.local.entity.AccountEntity
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.StorageInfoEntity
import com.photovault.multidrive.data.local.entity.UploadHistoryEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity

@Database(
    entities = [
        AccountEntity::class,
        StorageInfoEntity::class,
        AlbumEntity::class,
        MediaItemEntity::class,
        UploadTaskEntity::class,
        CloudFileEntity::class,
        UploadHistoryEntity::class,
        AppSettingsEntity::class
    ],
    version = 2,
    exportSchema = false
)
@TypeConverters(PhotoVaultConverters::class)
abstract class PhotoVaultDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun storageInfoDao(): StorageInfoDao
    abstract fun albumDao(): AlbumDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun uploadTaskDao(): UploadTaskDao
    abstract fun cloudFileDao(): CloudFileDao
    abstract fun uploadHistoryDao(): UploadHistoryDao
    abstract fun appSettingsDao(): AppSettingsDao

    companion object {
        const val DATABASE_NAME = "photovault_multidrive.db"

        /**
         * Example production schema migration (v1 -> v2): adds selectionReason diagnostic column
         * to upload_tasks and driveRootFolderId to accounts without losing user records.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN selectionReason TEXT")
                db.execSQL("ALTER TABLE accounts ADD COLUMN driveRootFolderId TEXT")
            }
        }

        @Volatile
        private var INSTANCE: PhotoVaultDatabase? = null

        fun getInstance(context: Context): PhotoVaultDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PhotoVaultDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
