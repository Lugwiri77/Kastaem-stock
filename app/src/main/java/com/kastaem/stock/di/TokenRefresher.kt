package com.kastaem.stock.di

import com.google.gson.Gson
import com.kastaem.stock.data.ServerConfig
import com.kastaem.stock.data.StockSession
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * On a 401, trades the refresh token for a new pair (`POST auth/refresh_token`, the refresh
 * token as the Bearer, as the Kastaem app does) and tries the call again, once. The server
 * rotates refresh tokens, so only one refresh runs at a time; a call that failed with a
 * token already replaced just retries with the new one. If the refresh itself is refused,
 * the 401 goes through and the app signs out as before.
 */
class TokenRefresher(
    private val session: StockSession,
    private val server: ServerConfig,
    private val gson: Gson,
) : Authenticator {

    private data class Tokens(val access_token: String?, val refresh_token: String?)

    /** Its own client: no authenticator, so a refused refresh can't loop */
    private val plain = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    override fun authenticate(route: Route?, response: Response): Request? {
        val request = response.request
        // Signing in is answered as it is; and one retry per call is enough
        if (request.url.encodedPath.contains("/auth/") || response.priorResponse != null) return null
        val sent = request.header("Authorization")?.removePrefix("Bearer ")?.trim()
        synchronized(this) {
            val now = session.cachedToken ?: return null
            if (sent != null && sent != now) return request.withToken(now)
            val refresh = session.cachedRefresh ?: return null
            val fresh = refresh(refresh) ?: return null
            runBlocking { session.replaceTokens(fresh.first, fresh.second) }
            return request.withToken(fresh.first)
        }
    }

    private fun refresh(token: String): Pair<String, String?>? = try {
        val url = server.baseUrl.trimEnd('/') + "/auth/refresh_token"
        val call = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("X-Client-Type", "mobile")
            .post("""{"client_type":"mobile"}""".toRequestBody("application/json".toMediaType()))
            .build()
        plain.newCall(call).execute().use { r ->
            if (!r.isSuccessful) {
                Timber.w("Token refresh refused (%d)", r.code)
                null
            } else {
                val t = gson.fromJson(r.body?.string(), Tokens::class.java)
                t?.access_token?.takeIf { it.isNotBlank() }?.let { it to t.refresh_token }
            }
        }
    } catch (e: Exception) {
        // No signal: keep the session, the call fails as any offline call does
        Timber.w(e, "Token refresh failed")
        null
    }

    private fun Request.withToken(t: String) = newBuilder().header("Authorization", "Bearer $t").build()
}
