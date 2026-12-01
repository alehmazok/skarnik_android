package by.mazokaleh.skarnik.feature.offline.data

import by.mazokaleh.skarnik.core.model.Dictionary
import by.mazokaleh.skarnik.core.network.fetchString
import by.mazokaleh.skarnik.feature.offline.domain.DownloadPage
import by.mazokaleh.skarnik.feature.offline.domain.DownloadedWord
import by.mazokaleh.skarnik.feature.offline.domain.OfflineDictionarySource
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
internal data class AppManifestDto(val dicts: List<AppDictionaryDto>)

@Serializable
internal data class AppDictionaryDto(val dict: String, val words: Long, val shards: List<AppShardDto>)

/** One shard: the words with `external_id` in `[n * 10000, (n + 1) * 10000)`. */
@Serializable
internal data class AppShardDto(val n: Int, val words: Long, val path: String)

/** One line of an app shard (skarnik.app `encodeAppShard`): the `main_word` columns the app stores. */
@Serializable
internal data class AppWordDto(
    val id: Long,
    val stress: String? = null,
    val translation: String? = null,
    @SerialName("redirect_to") val redirectTo: String? = null
) {
    fun toWord() = DownloadedWord(
        wordId = id,
        stress = stress,
        translation = translation.orEmpty(),
        redirectTo = redirectTo
    )
}

/**
 * skarnik.app's app shards (`/offline-data/apps/`, ADR 0017): each dictionary is cut into gzipped NDJSON shards
 * of 10,000 word ids, built on the server from `main_word`, so a download costs no Supabase egress. A page is
 * one shard; OkHttp unzips it.
 */
class SkarnikAppOfflineDictionarySource(
    private val client: OkHttpClient,
    private val json: Json,
    private val baseUrl: HttpUrl
) : OfflineDictionarySource {
    override suspend fun countWords(dictionary: Dictionary): Long = manifestOf(dictionary).words

    /**
     * The first listed shard whose id range ends after [afterWordId]. The cursor moves to the end of that range,
     * so the next call takes the next shard; words up to [afterWordId] are left out (a resumed legacy download).
     */
    override suspend fun fetchPage(dictionary: Dictionary, afterWordId: Long): DownloadPage? {
        val shard = manifestOf(dictionary).shards
            .sortedBy { it.n }
            .firstOrNull { it.lastId() > afterWordId }
            ?: return null
        val url = baseUrl.resolve(shard.path) ?: throw IOException("Bad shard path ${shard.path}")
        val words = decodeLines(client.fetchString(get(url))) { line ->
            json.decodeFromString<AppWordDto>(line).toWord()
        }
        // A cut-off body that still parses would silently lose words: the manifest says how many there are.
        if (words.size.toLong() != shard.words) {
            throw IOException("${shard.path}: ${words.size} of ${shard.words} words")
        }
        return DownloadPage(
            words = words.filter { it.wordId > afterWordId }.sortedBy { it.wordId },
            cursor = shard.lastId()
        )
    }

    private fun AppShardDto.lastId(): Long = (n + 1L) * SHARD_SPAN - 1

    private suspend fun manifestOf(dictionary: Dictionary): AppDictionaryDto {
        val body = client.fetchString(get(baseUrl.resolve(MANIFEST_PATH)!!))
        val manifest = decode(body) { json.decodeFromString<AppManifestDto>(it) }
        return manifest.dicts.firstOrNull { it.dict == dictionary.path }
            ?: throw IOException("No ${dictionary.path} in the offline manifest")
    }

    /**
     * Bad JSON from a cut-off or broken response is a network error, so the download retries it
     * (`SerializationException` is an `IllegalArgumentException`).
     */
    private fun <T> decode(body: String, parse: (String) -> T): T = try {
        parse(body)
    } catch (e: IllegalArgumentException) {
        throw IOException("Bad offline data", e)
    }

    private fun decodeLines(body: String, parseLine: (String) -> DownloadedWord): List<DownloadedWord> =
        decode(body) { text -> text.lineSequence().filter { it.isNotBlank() }.map(parseLine).toList() }

    private fun get(url: HttpUrl): Request = Request.Builder().url(url).build()

    companion object {
        const val MANIFEST_PATH = "/offline-data/apps/manifest.json"
        const val SHARD_SPAN = 10_000L
    }
}
