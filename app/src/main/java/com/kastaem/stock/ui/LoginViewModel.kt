package com.kastaem.stock.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kastaem.stock.data.AuthApi
import com.kastaem.stock.data.StockSession
import com.kastaem.stock.data.LoginRequest
import com.kastaem.stock.data.ServerConfig
import com.kastaem.stock.data.Session
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import timber.log.Timber
import javax.inject.Inject

/**
 * Signing in on a stock device.
 *
 * Organisations only: a shop's, school's or hospital's administrators and staff (the
 * server then checks they may keep or issue stock). A personal account is refused by name rather than
 * silently: somebody who typed their own details deserves to be told that is not what this
 * app is for, instead of landing on an empty screen.
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authApi: AuthApi,
    private val session: StockSession,
    private val server: ServerConfig,
) : ViewModel() {

    /** Shown on the login screen so a wrong server is visible before it looks like a bug. */
    private val _serverUrl = MutableStateFlow(server.baseUrl)
    val serverUrl: StateFlow<String> = _serverUrl.asStateFlow()

    /** False in a release build, where the compiled-in address is the only one. */
    val canChangeServer: Boolean = server.isEditable

    fun setServer(value: String) {
        viewModelScope.launch {
            _serverUrl.value = server.set(value)
            _error.value = null
        }
    }

    fun resetServer() {
        viewModelScope.launch {
            server.reset()
            _serverUrl.value = server.baseUrl
        }
    }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun signIn(identifier: String, password: String, onDone: () -> Unit) {
        if (identifier.isBlank() || password.isBlank()) {
            _error.value = "Enter your work email and password."
            return
        }
        // Staff sign in with the work email their shop gave them, not a username
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(identifier.trim()).matches()) {
            _error.value = "Enter your work email, like name@yourshop.com."
            return
        }

        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                val response = authApi.login(
                    LoginRequest(
                        email_or_username = identifier.trim(),
                        password = password,
                    )
                )

                val token = response.access_token
                if (token.isNullOrBlank()) {
                    _error.value = response.message ?: "Those details were not accepted."
                    return@launch
                }

                val role = response.user_role.orEmpty()
                if (role.equals("Personal", ignoreCase = true)) {
                    _error.value =
                        "Those are personal account details. This app is for an organisation's staff — " +
                            "use the Kastaem app for your own account."
                    return@launch
                }

                session.save(
                    Session(
                        accessToken = token,
                        refreshToken = response.refresh_token,
                        username = response.username.orEmpty(),
                        userRole = role,
                        organizationName = response.organization_name,
                    )
                )
                onDone()
            } catch (e: HttpException) {
                Timber.w(e, "Sign-in failed")
                _error.value = if (e.code() == 401) {
                    "Those details were not accepted. Check them and try again."
                } else {
                    "Sign-in failed (${e.code()})."
                }
            } catch (e: Exception) {
                Timber.w(e, "Sign-in failed")
                // The commonest failure on a scanner in a storeroom by a wide margin.
                _error.value = "Could not reach Kastaem. Check the signal and try again."
            } finally {
                _busy.value = false
            }
        }
    }
}
