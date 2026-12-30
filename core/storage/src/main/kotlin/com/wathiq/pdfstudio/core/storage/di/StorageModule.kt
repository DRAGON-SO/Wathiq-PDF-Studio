package com.wathiq.pdfstudio.core.storage.di

import com.wathiq.pdfstudio.core.common.preferences.DefaultDispatcherProvider
import com.wathiq.pdfstudio.core.common.preferences.DispatcherProvider
import com.wathiq.pdfstudio.core.storage.annotations.AnnotationRepository
import com.wathiq.pdfstudio.core.storage.annotations.DefaultAnnotationRepository
import com.wathiq.pdfstudio.core.storage.bookmarks.BookmarkRepository
import com.wathiq.pdfstudio.core.storage.bookmarks.DefaultBookmarkRepository
import com.wathiq.pdfstudio.core.storage.readingsession.DefaultReadingSessionRepository
import com.wathiq.pdfstudio.core.storage.readingsession.ReadingSessionRepository
import com.wathiq.pdfstudio.core.storage.repository.DefaultDocumentRepository
import com.wathiq.pdfstudio.core.storage.repository.DefaultOperationHistoryRepository
import com.wathiq.pdfstudio.core.storage.preferences.DefaultUserPreferencesRepository
import com.wathiq.pdfstudio.core.storage.preferences.UserPreferencesRepository
import com.wathiq.pdfstudio.core.storage.repository.DocumentRepository
import com.wathiq.pdfstudio.core.storage.signatures.DefaultSignatureRepository
import com.wathiq.pdfstudio.core.storage.signatures.SignatureRepository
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

    @Binds
    @Singleton
    abstract fun bindAnnotationRepository(
        impl: DefaultAnnotationRepository
    ): AnnotationRepository

    @Binds
    @Singleton
    abstract fun bindBookmarkRepository(impl: DefaultBookmarkRepository): BookmarkRepository

    @Binds
    @Singleton
    abstract fun bindSignatureRepository(
        impl: DefaultSignatureRepository
    ): SignatureRepository

    @Binds
    @Singleton
    abstract fun bindReadingSessionRepository(
        impl: DefaultReadingSessionRepository
    ): ReadingSessionRepository

    companion object {
        @Provides
        @Singleton
        fun provideDispatcherProvider(): DispatcherProvider = DefaultDispatcherProvider()
    }
}
