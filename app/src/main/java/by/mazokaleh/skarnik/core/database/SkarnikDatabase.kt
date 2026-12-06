package by.mazokaleh.skarnik.core.database

import android.content.Context
import by.mazokaleh.skarnik.core.common.IoDispatcher
import by.mazokaleh.skarnik.core.common.suspendRunCatching
import by.mazokaleh.skarnik.core.crash.logError
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Entry point to local storage. Stores are opened lazily, once, off the main thread. */
interface SkarnikDatabase {
    suspend fun stores(): ObjectBoxStores
}

@Singleton
class ObjectBoxSkarnikDatabase internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    /** Blocking; opens all three stores or none ([ObjectBoxStoreOpener.open]). */
    private val openStores: () -> ObjectBoxStores
) : SkarnikDatabase {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ) : this(ioDispatcher, {
        ObjectBoxStoreOpener(
            documentsDir = context.getDir(FLUTTER_DOCUMENTS_DIR, Context.MODE_PRIVATE),
            openSeed = { context.assets.open(ObjectBoxStoreOpener.SEED_ASSET) }
        ).open()
    })

    private val mutex = Mutex()

    @Volatile
    private var stores: ObjectBoxStores? = null

    override suspend fun stores(): ObjectBoxStores = stores ?: mutex.withLock {
        stores ?: withContext(ioDispatcher) {
            suspendRunCatching { openStores() }
                // Callers may turn it into an error state without logging; report the root cause here.
                .onFailure { logError(TAG, "Cannot open ObjectBox stores", it) }
                .getOrThrow()
                // Kept inside the block: if the caller is cancelled while the stores open, withContext throws
                // and drops the block's result. Stores dropped unclosed made the next call open the same
                // directories again, and ObjectBox deadlocked in finalize() (Sentry SKARNIK_ANDROID-4).
                .also { stores = it }
        }
    }

    private companion object {
        const val TAG = "SkarnikDatabase"

        /** Becomes `app_flutter`: where Flutter's path_provider put the documents directory. */
        const val FLUTTER_DOCUMENTS_DIR = "flutter"
    }
}
