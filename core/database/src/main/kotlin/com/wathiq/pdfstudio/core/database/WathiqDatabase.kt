package com.wathiq.pdfstudio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.wathiq.pdfstudio.core.database.dao.AuthorizedFolderDao
import com.wathiq.pdfstudio.core.database.dao.OperationHistoryDao
import com.wathiq.pdfstudio.core.database.dao.RecentDocumentDao
import com.wathiq.pdfstudio.core.database.entity.AuthorizedFolderEntity
import com.wathiq.pdfstudio.core.database.entity.OperationHistoryEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        RecentDocumentEntity::class,
        AuthorizedFolderEntity::class,
        OperationHistoryEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class WathiqDatabase : RoomDatabase() {
    abstract fun recentDocumentDao(): RecentDocumentDao
    abstract fun authorizedFolderDao(): AuthorizedFolderDao
    abstract fun operationHistoryDao(): OperationHistoryDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN mimeType TEXT NOT NULL DEFAULT 'application/pdf'")
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN addedAtEpochMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN lastModifiedEpochMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN isAvailable INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'SINGLE_FILE'")
                db.execSQL("ALTER TABLE recent_documents ADD COLUMN sourceFolderUri TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS authorized_folders (
                        uri TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        addedAtEpochMs INTEGER NOT NULL,
                        lastSyncedAtEpochMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): WathiqDatabase =
        Room.databaseBuilder(
            context,
            WathiqDatabase::class.java,
            "wathiq_pdf_studio.db"
        )
            .addMigrations(WathiqDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideRecentDocumentDao(db: WathiqDatabase): RecentDocumentDao = db.recentDocumentDao()

    @Provides
    fun provideAuthorizedFolderDao(db: WathiqDatabase): AuthorizedFolderDao = db.authorizedFolderDao()

    @Provides
    fun provideOperationHistoryDao(db: WathiqDatabase): OperationHistoryDao = db.operationHistoryDao()
}
