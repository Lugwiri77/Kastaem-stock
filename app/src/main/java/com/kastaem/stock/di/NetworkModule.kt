package com.kastaem.stock.di

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.kastaem.stock.BuildConfig
import com.kastaem.stock.data.AuthApi
import com.kastaem.stock.data.ServerConfig
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.StockSession
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    /**
     * Every call carries the token and the mobile client type, and goes to the server
     * [ServerConfig] says (debug builds can change it on the sign-in screen), as in Guard.
     */
    @Provides
    @Singleton
    fun okHttp(session: StockSession, server: ServerConfig, gson: Gson): OkHttpClient =
        OkHttpClient.Builder()
            // An expired access token is swapped for a new one and the call tried again,
            // so a scanner left on a shelf isn't signed out every few minutes
            .authenticator(TokenRefresher(session, server, gson))
            .addInterceptor(Interceptor { chain ->
                val request = chain.request()
                val target = server.baseUrl.toHttpUrlOrNull()
                val url = if (target == null) {
                    request.url
                } else {
                    request.url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
                }
                val builder = request.newBuilder().url(url).header("X-Client-Type", "mobile")
                session.cachedToken?.let { builder.header("Authorization", "Bearer $it") }
                chain.proceed(builder.build())
            })
            // Short: a scan that hasn't answered in a few seconds is better queued (counts)
            // or retried than left hanging in someone's hand.
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun gson(): Gson = GsonBuilder().create()

    private fun retrofit(client: OkHttpClient, gson: Gson): Retrofit =
        Retrofit.Builder()
            .baseUrl(BuildConfig.API_BASE_URL.trimEnd('/') + "/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()

    @Provides
    @Singleton
    fun authApi(client: OkHttpClient, gson: Gson): AuthApi = retrofit(client, gson).create(AuthApi::class.java)

    @Provides
    @Singleton
    fun shopApi(client: OkHttpClient, gson: Gson): ShopApi = retrofit(client, gson).create(ShopApi::class.java)
}
