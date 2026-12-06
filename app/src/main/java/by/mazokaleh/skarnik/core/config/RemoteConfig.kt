package by.mazokaleh.skarnik.core.config

import android.content.Context
import android.util.Log
import by.mazokaleh.skarnik.core.common.IoDispatcher
import by.mazokaleh.skarnik.core.common.await
import com.google.firebase.FirebaseApp
import com.google.firebase.remoteconfig.ConfigUpdate
import com.google.firebase.remoteconfig.ConfigUpdateListener
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigException
import com.google.firebase.remoteconfig.FirebaseRemoteConfigSettings
import com.google.firebase.remoteconfig.FirebaseRemoteConfigValue
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Values the app takes from Firebase Remote Config (parity 8.8, 8.13). Reads never fail and fall back to the built-in
 * defaults. Flutter's `http_cache_duration_in_hours` is not read: the HTTP cache lifetime is a constant
 * ([by.mazokaleh.skarnik.core.network.NetworkModule]).
 */
interface RemoteConfig {
    /** Where a translation shows the link to the same word in the other dictionary (Бел-Рус ⇄ ТСБМ); an A/B test. */
    val dictionaryLinkPlacement: DictionaryLinkPlacement

    /**
     * Builds below this `versionCode` get Play's immediate (blocking) update flow instead of the flexible one
     * (docs/adr/0016). 0, the default, never blocks.
     */
    val minSupportedVersionCode: Long

    /**
     * Fetches new values and activates them at once, as Flutter did, and from then on activates values published in
     * the console as they arrive (real-time updates), so they don't wait for the 12-hour throttle and a cold start.
     * Throws when the fetch fails or Firebase is not available; real-time updates are registered even when the fetch
     * fails.
     */
    suspend fun fetchAndActivate()
}

@Singleton
class FirebaseAppRemoteConfig internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    /** Null when Firebase cannot start; called once. */
    private val remoteConfig: () -> FirebaseRemoteConfig?
) : RemoteConfig {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ) : this(ioDispatcher, { defaultRemoteConfig(context) })

    // getInstance reads Firebase's metadata from disk, so it is created on first use, never at injection.
    private val config by lazy { remoteConfig() }

    /** Read when a translation loads, so a new value applies from the next word opened. */
    override val dictionaryLinkPlacement: DictionaryLinkPlacement
        get() = config?.let { dictionaryLinkPlacementOf(it.getValue(DICTIONARY_LINK_PLACEMENT)) }
            ?: DictionaryLinkPlacement.DEFAULT

    /** Read each time the app checks for an update, when it comes to the front. */
    override val minSupportedVersionCode: Long
        get() = config?.let { minSupportedVersionCodeOf(it.getValue(MIN_SUPPORTED_VERSION_CODE)) } ?: 0L

    private val listening = AtomicBoolean(false)

    override suspend fun fetchAndActivate() {
        withContext(ioDispatcher) {
            val config = checkNotNull(config) { "Firebase is not available" }
            config.setConfigSettingsAsync(SETTINGS).await()
            config.listenForUpdates()
            config.fetchAndActivate().await()
        }
    }

    /** Once per process: the backend pushes a change as soon as it is published, and it applies at once. */
    private fun FirebaseRemoteConfig.listenForUpdates() {
        if (!listening.compareAndSet(false, true)) return
        addOnConfigUpdateListener(object : ConfigUpdateListener {
            override fun onUpdate(configUpdate: ConfigUpdate) {
                activate()
            }

            override fun onError(error: FirebaseRemoteConfigException) {
                Log.w(TAG, "Remote Config real-time updates failed", error)
            }
        })
    }

    companion object {
        private const val TAG = "RemoteConfig"

        /**
         * Starts the default Firebase app if FirebaseInitProvider has not, then returns its Remote Config. On some
         * users' phones the provider does not run, and FirebaseRemoteConfig.getInstance() then threw on every
         * translation and update check (Sentry SKARNIK_ANDROID-6, -9, -A). Null when Firebase still cannot start:
         * the app then runs on the defaults.
         */
        private fun defaultRemoteConfig(context: Context): FirebaseRemoteConfig? {
            val app = FirebaseApp.initializeApp(context)
            if (app == null) Log.w(TAG, "Firebase is not available; Remote Config uses its defaults")
            return app?.let { FirebaseRemoteConfig.getInstance(it) }
        }

        /** New in the native apps (skarnik_ios reads the same parameter): `header`, `footer` or `none`. */
        const val DICTIONARY_LINK_PLACEMENT = "dictionary_link_placement"

        /** Android only (the App Store has no in-app updates): a `versionCode`, such as `171`. */
        const val MIN_SUPPORTED_VERSION_CODE = "min_supported_version_code"

        // Flutter's settings: a fetch waits up to a minute and runs at most every 12 hours.
        private val SETTINGS = FirebaseRemoteConfigSettings.Builder()
            .setFetchTimeoutInSeconds(1.minutes.inWholeSeconds)
            .setMinimumFetchIntervalInSeconds(12.hours.inWholeSeconds)
            .build()
    }
}

/** The variants of the `dictionary_link_placement` experiment, by their Remote Config value. */
enum class DictionaryLinkPlacement(val configValue: String) {
    /** A chip under the headword, beside «На́ціск». */
    Header("header"),

    /** A row after the translation. */
    Footer("footer"),

    /** No link: the experiment's control group. */
    None("none");

    companion object {
        /**
         * What the app shows before the first fetch, without an experiment, or for a value it does not know: the
         * footer, which won the A/B test (ADR 0013).
         */
        val DEFAULT = Footer
    }
}

/** The placement from the parameter's value; a missing (static), empty or unknown value means the default. */
internal fun dictionaryLinkPlacementOf(value: FirebaseRemoteConfigValue): DictionaryLinkPlacement {
    if (value.source == FirebaseRemoteConfig.VALUE_SOURCE_STATIC) return DictionaryLinkPlacement.DEFAULT
    val raw = value.asString().trim().lowercase()
    return DictionaryLinkPlacement.entries.firstOrNull { it.configValue == raw } ?: DictionaryLinkPlacement.DEFAULT
}

/** The minimum `versionCode`; a missing (static), empty or non-numeric value means 0, so nothing is blocked. */
internal fun minSupportedVersionCodeOf(value: FirebaseRemoteConfigValue): Long {
    if (value.source == FirebaseRemoteConfig.VALUE_SOURCE_STATIC) return 0L
    return value.asString().trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
}

@Module
@InstallIn(SingletonComponent::class)
interface RemoteConfigModule {
    @Binds
    fun bindRemoteConfig(impl: FirebaseAppRemoteConfig): RemoteConfig
}
