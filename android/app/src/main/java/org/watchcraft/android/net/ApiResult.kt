package org.watchcraft.android.net

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.watchcraft.android.model.HubJson
import retrofit2.HttpException
import java.io.IOException

/**
 * What one API call did, in the shape screens and repositories switch over: the decoded payload, an HTTP
 * error carrying the server's own message, no answer at all, or `401` for a session that is gone.
 *
 * Mirrors `request()` in `frontend/src/lib/api.ts`, including its `401` rule: a `401` on a session-scoped
 * call is [Unauthorized] — that is what opens the sign-in screen — while an answer from `/auth/` keeps its
 * code, because a wrong password there is an ordinary error to show, not a lost session.
 *
 * That rule is also the app's one place to *record* a lost session: [onUnauthorized] is the native twin of
 * `onUnauthorized(fn)` in `api.ts`, called from [apiCall] the moment a `401` becomes [Unauthorized].
 */
sealed interface ApiResult<out T> {
    /** The call succeeded and [value] is the decoded payload. */
    data class Ok<out T>(val value: T) : ApiResult<T>

    /** The server answered [code] with [message]: FastAPI's `detail`, else the HTTP reason phrase. */
    data class HttpError(val code: Int, val message: String) : ApiResult<Nothing>

    /** No answer: no network, DNS, a refused connection, or one of the client's 15 s timeouts. */
    data object Network : ApiResult<Nothing>

    /** `401` on a session-scoped call: the cookie is gone, so the app has to ask who is watching again. */
    data object Unauthorized : ApiResult<Nothing>

    companion object {
        @Volatile
        private var unauthorizedHandler: (() -> Unit)? = null

        /**
         * Installs the app's listener for "the session this device was using is gone" — [apiCall] calls it the
         * moment it turns a `401` into [Unauthorized], before the screen that made the call ever sees the result.
         *
         * It lives here because this file is the only place that knows a `401` means a lost session rather than a
         * wrong password ([apiCall]'s `authEndpoint`), and because the object that has to hear about it is the
         * session itself (`data/ActiveProfile.markUnauthorized`), which no repository holds — the repositories only
         * ever see `HttpException`. `app/MainActivity` installs `AppContainer.activeProfile::markUnauthorized`
         * once; `null` clears the listener, which is what a unit test does so one case cannot leak into the next.
         */
        fun onUnauthorized(handler: (() -> Unit)?) {
            unauthorizedHandler = handler
        }

        /** Tells the installed listener (if any) that a session-scoped call just answered `401`. */
        internal fun notifyUnauthorized() {
            unauthorizedHandler?.invoke()
        }
    }
}

/**
 * Runs [block] — a Retrofit `suspend` call, normally one repository call — and turns its outcome into an
 * [ApiResult], so callers never see an [HttpException] or an [IOException].
 *
 * [authEndpoint] keeps a `401` from `/auth/login` and `/auth/device/poll` an ordinary [ApiResult.HttpError]:
 * the sign-in and link screens show the server's message themselves instead of bouncing to sign-in, the same
 * way `request()` exempts paths under `/auth/`. Every other `401` is recorded through [ApiResult.onUnauthorized]
 * as well as answered with [ApiResult.Unauthorized].
 */
suspend fun <T> apiCall(authEndpoint: Boolean = false, block: suspend () -> T): ApiResult<T> {
    return try {
        ApiResult.Ok(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (http: HttpException) {
        if (http.code() == HTTP_UNAUTHORIZED && !authEndpoint) {
            // Recorded before the caller sees it: the shell's auth gate has to know by the next frame, whatever
            // the screen does with the result (a retry strip, a cached row, nothing at all).
            ApiResult.notifyUnauthorized()
            ApiResult.Unauthorized
        } else {
            ApiResult.HttpError(http.code(), messageOf(http))
        }
    } catch (io: IOException) {
        ApiResult.Network
    }
}

/** The payload of a successful call, or `null` for every error — for a repository keeping its cached rows. */
fun <T> ApiResult<T>.getOrNull(): T? = when (this) {
    is ApiResult.Ok -> value
    else -> null
}

/**
 * The message an HTTP error is shown with: FastAPI's `{"detail": ...}` when the body carries one (a string, or
 * the validation list of `{"msg": ...}` it returns for a rejected body), else [fallback].
 *
 * The same wording `request()` derives in `frontend/src/lib/api.ts`, so a screen can show the server's "profile
 * PIN required" instead of "HTTP 403".
 */
internal fun detailOf(body: String?, fallback: String): String {
    val root = body?.let { runCatching { HubJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
    val detail = root?.get("detail") ?: return fallback
    val message = when (detail) {
        is JsonPrimitive -> detail.contentOrNull
        is JsonArray -> detail.mapNotNull {
            when (it) {
                is JsonObject -> (it["msg"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> it.contentOrNull
                is JsonArray -> null
            }
        }.joinToString("; ").ifEmpty { null }
        is JsonObject -> null
    }
    return message ?: fallback
}

/** The reason phrase for [http], or what Retrofit built ("HTTP 500 Server Error") when the server sent none. */
private fun messageOf(http: HttpException): String {
    val body = runCatching { http.response()?.errorBody()?.string() }.getOrNull()
    val reason = http.response()?.message().orEmpty().ifBlank { "HTTP ${http.code()}" }
    return detailOf(body, reason)
}

private const val HTTP_UNAUTHORIZED = 401
