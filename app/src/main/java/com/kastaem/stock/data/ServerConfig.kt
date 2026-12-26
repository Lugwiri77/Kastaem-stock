package com.kastaem.stock.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kastaem.stock.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Which Kastaem this device talks to.
 *
 * ---------------------------------------------------------------------------
 * Why this is changeable at runtime, and only in debug
 * ---------------------------------------------------------------------------
 *
 * A stock device in the field is set up once and handed over, so the server address belongs
 * in the APK — there is nobody in the storeroom who can edit it, and a wrong one looks exactly
 * like a broken scanner. That is what `BuildConfig.API_BASE_URL` is for, and in a release
 * build it is the only answer.
 *
 * Testing is the opposite problem. The emulator reaches the host at `10.0.2.2`, a phone on
 * the same wifi needs the machine's LAN address, and both change — a laptop that moves
 * between networks gets a new address every time. Rebuilding the app to chase that is a
 * minute lost each time and the sort of friction that stops people testing on a real
 * device at all.
 *
 * So debug builds may override it from the login screen, and the override is remembered.
 * The value is applied by an interceptor rewriting each request's host, which is why the
 * HTTP clients can stay singletons.
 */
@Singleton
class ServerConfig @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val keyBaseUrl = stringPreferencesKey("api_base_url")

    /** What the build was compiled against. The only value a release build will use. */
    val compiledDefault: String = BuildConfig.API_BASE_URL.trimEnd('/')

    /**
     * Read synchronously by the interceptor, which cannot suspend.
     *
     * Primed at startup so the first request already has the right host rather than one
     * unexplained failure on launch.
     */
    @Volatile
    var baseUrl: String = compiledDefault
        private set

    suspend fun prime() {
        if (!BuildConfig.DEBUG) return
        context.dataStore.data.first()[keyBaseUrl]
            ?.takeIf { it.isNotBlank() }
            ?.let { baseUrl = it.trimEnd('/') }
    }

    /**
     * Points this device at a different server. Debug builds only.
     *
     * Accepts `192.168.1.20`, `192.168.1.20:8000` or a full URL, because somebody reading
     * an address off `ifconfig` types the first of those — and being strict here would
     * only mean a typo that reads as "the server is down".
     */
    suspend fun set(value: String): String {
        val normalised = normalise(value)
        baseUrl = normalised
        if (BuildConfig.DEBUG) {
            context.dataStore.edit { it[keyBaseUrl] = normalised }
        }
        return normalised
    }

    suspend fun reset() {
        baseUrl = compiledDefault
        context.dataStore.edit { it.remove(keyBaseUrl) }
    }

    /** Whether the server may be changed from the UI at all. */
    val isEditable: Boolean get() = BuildConfig.DEBUG

    private companion object {
        /** Defaults to the port the backend runs on, so a bare IP is enough. */
        const val DEFAULT_PORT = 8000

        fun normalise(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""

            val withScheme =
                if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                    trimmed
                } else {
                    "http://$trimmed"
                }

            // A host with no port reaches nothing useful on a development machine, so one
            // is added rather than left to fail at 80.
            val afterScheme = withScheme.substringAfter("://")
            val hasPort = afterScheme.substringBefore('/').contains(':')
            return if (hasPort) withScheme else "$withScheme:$DEFAULT_PORT"
        }
    }
}

private val Context.dataStore by androidx.datastore.preferences.preferencesDataStore(
    name = "stock_server",
)
