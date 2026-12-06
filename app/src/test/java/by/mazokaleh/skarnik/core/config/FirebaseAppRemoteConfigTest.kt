package by.mazokaleh.skarnik.core.config

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Without a Firebase app (FirebaseInitProvider did not run and the app cannot start one), the app runs on defaults. */
class FirebaseAppRemoteConfigTest {
    @Test
    fun `reads the defaults when Firebase is not available`() {
        val config = FirebaseAppRemoteConfig(StandardTestDispatcher()) { null }

        assertEquals(DictionaryLinkPlacement.DEFAULT, config.dictionaryLinkPlacement)
        assertEquals(0L, config.minSupportedVersionCode)
    }

    @Test
    fun `fetch fails when Firebase is not available`() = runTest {
        val config = FirebaseAppRemoteConfig(StandardTestDispatcher(testScheduler)) { null }

        assertFailsWith<IllegalStateException> { config.fetchAndActivate() }
    }
}
