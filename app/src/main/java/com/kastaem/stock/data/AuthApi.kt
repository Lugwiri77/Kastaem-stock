package com.kastaem.stock.data

import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * Signing in on a stock device.
 *
 * The product's REST login. Everything after it is the shop's own routes ([ShopApi]).
 */
data class LoginRequest(
    val email_or_username: String,
    val password: String,
    val client_type: String = "mobile",
)

data class LoginResponse(
    val message: String?,
    val access_token: String?,
    val refresh_token: String?,
    val username: String?,
    val user_role: String?,
    val organization_id: String?,
    val organization_name: String?,
    val staff_role: String?,
)

interface AuthApi {
    /**
     * `X-Client-Type: mobile` is required, not decorative: the backend reads it to decide
     * whether the token comes back in the body or in a cookie, and a web-typed client gets
     * a cookie this app cannot use.
     */
    @POST("auth/login")
    suspend fun login(
        @Body body: LoginRequest,
        @Header("X-Client-Type") clientType: String = "mobile",
    ): LoginResponse
}
