package by.mazokaleh.skarnik.feature.offline.domain

import by.mazokaleh.skarnik.core.model.Dictionary

/** One word of a downloaded dictionary, keyed by its word id (`main_word.external_id`). */
data class DownloadedWord(
    val wordId: Long,
    val stress: String?,
    val translation: String,
    val redirectTo: String?
)

/** Where whole dictionaries are downloaded from (skarnik.app's app shards, ADR 0017). */
interface OfflineDictionarySource {
    /** How many words [dictionary] has. */
    suspend fun countWords(dictionary: Dictionary): Long

    /**
     * The next page of [dictionary] after the cursor [afterWordId] (0 to start): words with a word id above it,
     * in word id order. Null when there are no more pages.
     */
    suspend fun fetchPage(dictionary: Dictionary, afterWordId: Long): DownloadPage?
}

/** One page of a download. [cursor] is the word id the next page starts after; [words] may be empty. */
data class DownloadPage(val words: List<DownloadedWord>, val cursor: Long)
