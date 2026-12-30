package com.wathiq.pdfstudio.core.storage.di

import com.wathiq.pdfstudio.core.common.preferences.DefaultDispatcherProvider
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.storage.repository.DefaultDocumentRepository
import com.wathiq.pdfstudio.core.storage.repository.DefaultOperationHistoryRepository
import com.wathiq.pdfstudio.core.storage.preferences.DefaultUserPreferencesRepository
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import com.wathiq.pdfstudio.core.storage.repository.DocumentRepository
import com.wathiq.pdfstudio.core.storage.repository.OperationHistoryRepository
import com.wathiq.pdfstudio.core.storage.uri.SafStorageGateway
import com.wathiq.pdfstudio.core.storage.uri.SafeStorageManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class StorageModule {

    @Binds
    @Singleton
    abstract fun bindSafStorageGateway(impl: SafeStorageManager): SafStorageGateway

    @Binds
    @Singleton
    abstract fun bindDocumentRepository(impl: DefaultDocumentRepository): DocumentRepository

    @Binds
    @Singleton
    abstract fun bindOperationHistoryRepository(impl: DefaultOperationHistoryRepository): OperationHistoryRepository

    @Binds
    @Singleton
    abstract fun bindUserPreferencesRepository(
        impl: DefaultUserPreferencesRepository
    ): UserPreferencesRepository

    companion object {
        @Provides
        @Singleton
        fun provideDispatcherProvider(): DispatcherProvider = DefaultDispatcherProvider()
    }
}
