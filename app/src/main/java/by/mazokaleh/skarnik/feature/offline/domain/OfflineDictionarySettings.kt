package by.mazokaleh.skarnik.feature.offline.domain

import by.mazokaleh.skarnik.core.model.Dictionary
import kotlinx.coroutines.flow.Flow

/** The small values offline downloads keep between launches. */
interface OfflineDictionarySettings {
    /**
     * The word id the last unfinished download of [dictionary] stopped after; null when none is unfinished. 0
     * for a download left unfinished by a version that downloaded from Supabase: it starts over.
     */
    fun cursor(dictionary: Dictionary): Flow<Long?>

    suspend fun setCursor(dictionary: Dictionary, wordId: Long)

    suspend fun clearCursor(dictionary: Dictionary)

    /** When downloads were started recently, in epoch milliseconds. */
    suspend fun recentDownloadAttempts(): List<Long>

    suspend fun setRecentDownloadAttempts(attempts: List<Long>)
}
