package com.kryptow.epub.reader.bookreader.domain.repository

import com.kryptow.epub.reader.bookreader.domain.model.LibrarySortOrder
import com.kryptow.epub.reader.bookreader.domain.model.ReaderBehaviorPreferences
import com.kryptow.epub.reader.bookreader.domain.model.ReadingPreferences
import kotlinx.coroutines.flow.Flow

interface PreferencesRepository {
    fun getReadingPreferences(): Flow<ReadingPreferences>
    suspend fun updateReadingPreferences(preferences: ReadingPreferences)

    fun getBehaviorPreferences(): Flow<ReaderBehaviorPreferences>
    suspend fun updateBehaviorPreferences(preferences: ReaderBehaviorPreferences)

    fun getLibrarySort(): Flow<LibrarySortOrder>
    suspend fun setLibrarySort(order: LibrarySortOrder)

    /** Kullanıcının bu kitap için elle seçtiği okuma dili; seçmediyse null. */
    suspend fun getTtsLanguage(bookId: Long): String?
    suspend fun setTtsLanguage(bookId: Long, language: String)

    /** Kullanıcının bu dil için seçtiği ses; null = otomatik. */
    suspend fun getTtsVoice(language: String): String?
    suspend fun setTtsVoice(language: String, voiceId: String?)
}
