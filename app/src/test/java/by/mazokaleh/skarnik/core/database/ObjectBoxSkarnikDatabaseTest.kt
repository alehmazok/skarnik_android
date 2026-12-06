package by.mazokaleh.skarnik.core.database

import by.mazokaleh.skarnik.core.database.entity.MyObjectBox
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ObjectBoxSkarnikDatabaseTest {
    @get:Rule
    val tmp = TemporaryFolder()

    // A real thread, so the test can cancel the caller while the stores are opening.
    private val io: ExecutorCoroutineDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val opened = mutableListOf<ObjectBoxStores>()

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        io.close()
    }

    private fun openEmptyStores(): ObjectBoxStores {
        val dir = tmp.root
        fun store(name: String) = MyObjectBox.builder().directory(File(dir, name)).build()
        return ObjectBoxStores(store("search"), store("history"), store("translation")).also(opened::add)
    }

    @Test
    fun `opens the stores once`() = runTest {
        val opens = AtomicInteger()
        val database = ObjectBoxSkarnikDatabase(io) {
            opens.incrementAndGet()
            openEmptyStores()
        }

        val first = database.stores()
        val second = database.stores()

        assertSame(first, second)
        assertEquals(1, opens.get())
    }

    @Test
    fun `keeps the stores when the caller is cancelled while they open`() = runTest {
        val opens = AtomicInteger()
        val opening = CompletableDeferred<Unit>()
        val cancelled = CountDownLatch(1)
        val database = ObjectBoxSkarnikDatabase(io) {
            opens.incrementAndGet()
            opening.complete(Unit)
            cancelled.await()
            openEmptyStores()
        }

        val caller = launch { database.stores() }
        opening.await()
        caller.cancel()
        cancelled.countDown()
        caller.join()

        val stores = database.stores()

        assertEquals(1, opens.get())
        assertSame(opened.single(), stores)
    }
}
