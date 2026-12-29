package com.wathiq.pdfstudio.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.wathiq.pdfstudio.core.database.dao.OperationHistoryDao
import com.wathiq.pdfstudio.core.database.dao.RecentDocumentDao
import com.wathiq.pdfstudio.core.database.entity.OperationHistoryEntity
import com.wathiq.pdfstudio.core.database.entity.RecentDocumentEntity
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [RecentDocumentEntity::class, OperationHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class WathiqDatabase : RoomDatabase() {
    abstract fun recentDocumentDao(): RecentDocumentDao
    abstract fun operationHistoryDao(): OperationHistoryDao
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
        ).build()

    @Provides
    fun provideRecentDocumentDao(db: WathiqDatabase): RecentDocumentDao = db.recentDocumentDao()

    @Provides
    fun provideOperationHistoryDao(db: WathiqDatabase): OperationHistoryDao = db.operationHistoryDao()
}
