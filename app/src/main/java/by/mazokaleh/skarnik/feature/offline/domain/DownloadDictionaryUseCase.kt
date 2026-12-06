package by.mazokaleh.skarnik.feature.offline.domain

import by.mazokaleh.skarnik.core.model.Dictionary
import by.mazokaleh.skarnik.core.network.HttpException
import java.io.IOException
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Downloads a whole dictionary page by page (shard by shard) into the translation store, resuming after the last
 * saved page (Flutter's `DownloadDictionaryUseCase`; Flutter read Supabase, the native app reads skarnik.app).
 *
 * The cursor is saved after each page is written, so a download stopped at any point loses at most one page,
 * and rewriting a page is harmless (stored words are replaced). Each request is retried a few times on network
 * and server errors: one transient failure in a few hundred requests must not abort the whole download.
 */
class DownloadDictionaryUseCase @Inject constructor(
    private val source: OfflineDictionarySource,
    private val store: OfflineDictionaryStore,
    private val settings: OfflineDictionarySettings
) {
    operator fun invoke(dictionary: Dictionary): Flow<DownloadProgress> = flow {
        val total = withRetry { source.countWords(dictionary) }
        val stored = store.count(dictionary)
        var cursor = settings.cursor(dictionary).first() ?: 0
        // A cursor with nothing stored (storage wiped outside the app) would skip the gap forever.
        if (cursor > 0 && stored == 0L) {
            settings.clearCursor(dictionary)
            cursor = 0
        }
        // Starting from the first page rewrites everything, so words already stored are not counted as done.
        var done = if (cursor > 0) stored else 0
        emit(DownloadProgress(done, total))

        while (true) {
            val page = withRetry { source.fetchPage(dictionary, afterWordId = cursor) } ?: break
            store.putAll(dictionary, page.words)
            done += page.words.size
            cursor = page.cursor
            settings.setCursor(dictionary, cursor)
            emit(DownloadProgress(done, total))
        }
        settings.clearCursor(dictionary)
    }

    private suspend fun <T> withRetry(block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (e: IOException) {
                if (attempt >= MAX_ATTEMPTS) throw e
                delay(retryDelay(e, attempt))
                attempt++
            }
        }
    }

    /**
     * A growing step, or the server's `Retry-After` when it is longer (skarnik.app answers 503 with 20 s while it
     * builds the shards after a deploy), capped at [MAX_RETRY_AFTER] so a broken header cannot stall a download.
     */
    private fun retryDelay(error: IOException, attempt: Int): Duration {
        val step = RETRY_STEP * attempt
        val retryAfter = (error as? HttpException)?.retryAfterSeconds?.seconds ?: return step
        return maxOf(step, minOf(retryAfter, MAX_RETRY_AFTER))
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        private val RETRY_STEP = 500.milliseconds
        val MAX_RETRY_AFTER = 30.seconds
    }
}
