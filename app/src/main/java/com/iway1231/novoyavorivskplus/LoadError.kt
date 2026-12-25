package com.iway1231.novoyavorivskplus

import androidx.annotation.StringRes
import com.google.gson.stream.MalformedJsonException
import com.iway1231.novoyavorivskplus.api.isScheduleNotPublished
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import retrofit2.HttpException

/** Why data could not be loaded, in words for the user instead of the exception text. */
internal enum class LoadError(@param:StringRes val message: Int) {
    OFFLINE(R.string.error_offline),
    TIMEOUT(R.string.error_timeout),
    NO_CONNECTION(R.string.error_no_connection),
    /** Nothing answers behind the public address, so the wait for an API update did not help. */
    SERVER_DOWN(R.string.error_server),
    SERVER(R.string.error_server),
    /** Not a failure: the operator has not published a schedule for today yet. */
    SCHEDULE_NOT_PUBLISHED(R.string.error_schedule_not_published),
    UNEXPECTED(R.string.error_unexpected);

    /** The next request to the same server would fail in the same way. */
    val affectsAllRequests: Boolean get() = this == OFFLINE || this == NO_CONNECTION || this == SERVER_DOWN
}

internal fun loadErrorOf(error: Throwable): LoadError = when (error) {
    is HttpException -> when {
        error.isScheduleNotPublished() -> LoadError.SCHEDULE_NOT_PUBLISHED
        error.code() == 502 -> LoadError.SERVER_DOWN
        error.code() >= 500 -> LoadError.SERVER
        else -> LoadError.UNEXPECTED
    }
    // Without a network the address of the server cannot be looked up.
    is UnknownHostException, is NoRouteToHostException -> LoadError.OFFLINE
    is InterruptedIOException -> LoadError.TIMEOUT
    // The server did answer, but not with the expected JSON.
    is EOFException, is MalformedJsonException -> LoadError.UNEXPECTED
    is IOException -> LoadError.NO_CONNECTION
    else -> LoadError.UNEXPECTED
}
