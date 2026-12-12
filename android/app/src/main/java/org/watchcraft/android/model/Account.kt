package org.watchcraft.android.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * A signed-in account (`types.ts` `Account`).
 *
 * `role` is `admin` or `user`; it stays a String so a role the server adds later cannot break a parse.
 */
@Serializable
data class Account(
    val id: Long? = null,
    val public_id: String? = null,
    val username: String,
    val role: String,
)

/** One entry of `AuthStatus.accounts`: a session this device holds a cookie for. */
@Serializable
data class AuthAccount(
    val public_id: String,
    val username: String,
    val role: String,
    val active: Boolean,
)

/**
 * `GET /auth/status` (`types.ts` `AuthStatus`).
 *
 * `mode` is `open` (no accounts on this server) or `accounts`; `active` is the active account's public id,
 * `null` when nothing is signed in. The backend also sends `required` and `authenticated`, which the TS type
 * does not name and [HubJson] ignores.
 */
@Serializable
data class AuthStatus(
    val mode: String,
    val bootstrap: Boolean,
    val active: String? = null,
    val account: Account? = null,
    val accounts: List<AuthAccount>,
)

/** `POST /auth/device/start`: the code shown on the TV and the `link` the phone opens. */
@Serializable
data class DeviceStart(
    val code: String,
    val poll: String,
    val expires_in: Long,
    val link: String,
)

/**
 * A household profile (`types.ts` `Profile`).
 *
 * `role` is `admin`, `adult` or `child`. `prefs` is an open map of per-profile overrides;
 * `controls` and `safety_rails` only come back for child profiles.
 */
@Serializable
data class Profile(
    val id: Long,
    val role: String,
    val name: String,
    val emoji: String,
    val color: String,
    val prefs: JsonObject,
    val created_at: String? = null,
    val pin_required: Boolean? = null,
    val pin_locked: Boolean? = null,
    val safety_rails: String? = null,
    val controls: Map<String, Boolean>? = null,
)
