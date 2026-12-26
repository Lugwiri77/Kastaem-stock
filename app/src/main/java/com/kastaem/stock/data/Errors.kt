package com.kastaem.stock.data

import com.google.gson.JsonParser
import retrofit2.HttpException
import java.io.IOException

/** Whether a failure was the network (worth queuing or retrying) rather than an answer */
fun Throwable.isOffline(): Boolean = this is IOException

/**
 * What to tell the person: the server's own words (`{"error": "..."}`) when it answered,
 * else that it couldn't be reached.
 */
fun Throwable.say(): String = when (this) {
    is HttpException -> {
        val text = runCatching { response()?.errorBody()?.string() }.getOrNull()
        val said = text?.let { runCatching { JsonParser.parseString(it).asJsonObject.get("error")?.asString }.getOrNull() }
        when {
            !said.isNullOrBlank() -> said
            code() == 401 -> "Signed out: sign in again."
            code() == 403 -> "You need the \"Manage stock\" permission for this. Ask your administrator."
            else -> "Kastaem answered ${code()}."
        }
    }
    is IOException -> "Can't reach Kastaem. Check the signal and try again."
    else -> localizedMessage ?: "Something went wrong."
}

/** 401: the token is no good any more */
fun Throwable.isSignedOut(): Boolean = this is HttpException && code() == 401
