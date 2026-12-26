package com.kastaem.stock.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "stock_session")

/**
 * Who is signed in on this scanner, and which branch it's working in.
 *
 * As in Kastaem Guard: the device is the shop's, shared between staff, so only the token,
 * the names to show and the branch are kept (plain DataStore; nothing here is worth more
 * than using the unlocked app).
 */
data class Session(
    val accessToken: String,
    val refreshToken: String?,
    val username: String,
    val userRole: String,
    val organizationName: String?,
)

@Singleton
class StockSession @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val keyAccess = stringPreferencesKey("access_token")
    private val keyRefresh = stringPreferencesKey("refresh_token")
    private val keyUsername = stringPreferencesKey("username")
    private val keyRole = stringPreferencesKey("user_role")
    private val keyOrg = stringPreferencesKey("organization_name")
    private val keyBranch = stringPreferencesKey("branch_id")

    val session: Flow<Session?> = context.dataStore.data.map { prefs ->
        val token = prefs[keyAccess] ?: return@map null
        Session(
            accessToken = token,
            refreshToken = prefs[keyRefresh],
            username = prefs[keyUsername].orEmpty(),
            userRole = prefs[keyRole].orEmpty(),
            organizationName = prefs[keyOrg],
        )
    }

    /** The branch this device works in, once picked */
    val branchId: Flow<String?> = context.dataStore.data.map { it[keyBranch] }

    /** Read synchronously by the network interceptor, which can't suspend */
    @field:Volatile
    var cachedToken: String? = null
        private set

    /** Read by the token refresher ([com.kastaem.stock.di.TokenRefresher]), on OkHttp's thread */
    @field:Volatile
    var cachedRefresh: String? = null
        private set

    /** A refreshed pair: the old refresh token no longer works once this is called */
    suspend fun replaceTokens(access: String, refresh: String?) {
        cachedToken = access
        refresh?.let { cachedRefresh = it }
        context.dataStore.edit { prefs ->
            prefs[keyAccess] = access
            refresh?.let { prefs[keyRefresh] = it }
        }
    }

    suspend fun save(session: Session) {
        cachedToken = session.accessToken
        cachedRefresh = session.refreshToken
        context.dataStore.edit { prefs ->
            prefs[keyAccess] = session.accessToken
            session.refreshToken?.let { prefs[keyRefresh] = it }
            prefs[keyUsername] = session.username
            prefs[keyRole] = session.userRole
            session.organizationName?.let { prefs[keyOrg] = it }
        }
    }

    suspend fun setBranch(id: String) {
        context.dataStore.edit { it[keyBranch] = id }
    }

    suspend fun prime() {
        val prefs = context.dataStore.data.first()
        cachedToken = prefs[keyAccess]
        cachedRefresh = prefs[keyRefresh]
    }

    /** Signing out keeps the branch: the device stays in the same storeroom. */
    suspend fun clear() {
        cachedToken = null
        cachedRefresh = null
        context.dataStore.edit { prefs ->
            val branch = prefs[keyBranch]
            prefs.clear()
            branch?.let { prefs[keyBranch] = it }
        }
    }
}
