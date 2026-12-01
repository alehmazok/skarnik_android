package by.mazokaleh.skarnik.feature.offline.data

import by.mazokaleh.skarnik.core.model.Dictionary
import by.mazokaleh.skarnik.core.network.HttpException
import by.mazokaleh.skarnik.feature.offline.domain.DownloadedWord
import by.mazokaleh.skarnik.feature.translation.data.toBaseUrl
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Before
import org.junit.Test

class SkarnikAppOfflineDictionarySourceTest {
    private val server = MockWebServer()
    private lateinit var source: SkarnikAppOfflineDictionarySource

    private val manifest =
        """{"dicts":[""" +
            """{"dict":"belrus","words":3,"bytes":90,"shards":[""" +
            """{"n":0,"words":2,"bytes":50,"hash":"a","path":"/offline-data/apps/belrus/0.ndjson"},""" +
            """{"n":2,"words":1,"bytes":40,"hash":"b","path":"/offline-data/apps/belrus/2.ndjson"}]},""" +
            """{"dict":"tsbm","words":0,"bytes":0,"shards":[]}]}"""

    @Before
    fun setUp() {
        server.start()
        source = SkarnikAppOfflineDictionarySource(
            OkHttpClient(),
            Json { ignoreUnknownKeys = true },
            server.url("/").toString().toBaseUrl()
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun json(body: String) = MockResponse.Builder().body(body).build()

    /** As skarnik.app sends a shard: gzipped, which OkHttp unzips because it asked for gzip itself. */
    private fun gzipped(body: String): MockResponse {
        val zipped = Buffer()
        GzipSink(zipped).buffer().use { it.writeUtf8(body) }
        return MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(zipped).build()
    }

    @Test
    fun `counts a dictionary's words from the manifest`() = runTest {
        server.enqueue(json(manifest))

        assertEquals(3, source.countWords(Dictionary.BelRus))
        assertEquals("/offline-data/apps/manifest.json", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `fetches the first shard with words after the cursor, raw html and aliases kept`() = runTest {
        server.enqueue(json(manifest))
        server.enqueue(
            gzipped(
                """{"id":7,"stress":"буршты́н","translation":"$RAW","redirect_to":null}""" + "\n" +
                    """{"id":27,"stress":null,"translation":"","redirect_to":"/belrus/7"}""" + "\n"
            )
        )

        val page = source.fetchPage(Dictionary.BelRus, afterWordId = 0)!!

        assertEquals(
            listOf(
                DownloadedWord(7, "буршты́н", """<font color="#008000" data-word="x">янтарь</font>""", null),
                DownloadedWord(27, null, "", "/belrus/7")
            ),
            page.words
        )
        assertEquals(9_999L, page.cursor)
        server.takeRequest()
        assertEquals("/offline-data/apps/belrus/0.ndjson", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `the next page is the next listed shard`() = runTest {
        server.enqueue(json(manifest))
        server.enqueue(gzipped("""{"id":20001,"stress":null,"translation":"т","redirect_to":null}""" + "\n"))

        val page = source.fetchPage(Dictionary.BelRus, afterWordId = 9_999)!!

        assertEquals(listOf(20_001L), page.words.map { it.wordId })
        assertEquals(29_999L, page.cursor)
        server.takeRequest()
        assertEquals("/offline-data/apps/belrus/2.ndjson", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `words up to the cursor in the same shard are skipped`() = runTest {
        server.enqueue(json(manifest))
        server.enqueue(gzipped("""{"id":7,"translation":"a"}""" + "\n" + """{"id":27,"translation":"b"}""" + "\n"))

        assertEquals(listOf(27L), source.fetchPage(Dictionary.BelRus, afterWordId = 7)!!.words.map { it.wordId })
    }

    @Test
    fun `no shard after the cursor ends the download`() = runTest {
        server.enqueue(json(manifest))

        assertNull(source.fetchPage(Dictionary.BelRus, afterWordId = 29_999))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a cut-off shard is a network error, so it is retried`() = runTest {
        server.enqueue(json(manifest))
        server.enqueue(gzipped("""{"id":7,"transl"""))

        assertFailsWith<IOException> { source.fetchPage(Dictionary.BelRus, afterWordId = 0) }
    }

    @Test
    fun `a shard with fewer words than the manifest lists is a network error`() = runTest {
        server.enqueue(json(manifest))
        server.enqueue(gzipped("""{"id":7,"translation":"a"}""" + "\n"))

        assertFailsWith<IOException> { source.fetchPage(Dictionary.BelRus, afterWordId = 0) }
    }

    @Test
    fun `503 while the server builds the shards is a network error`() = runTest {
        server.enqueue(MockResponse.Builder().code(503).addHeader("Retry-After", "20").body("building").build())

        val error = assertFailsWith<HttpException> { source.countWords(Dictionary.Tsbm) }
        assertEquals(503, error.code)
    }

    private companion object {
        /** Raw html as JSON text: colours and `data-word` must reach the app. */
        const val RAW = """<font color=\"#008000\" data-word=\"x\">янтарь</font>"""
    }
}
