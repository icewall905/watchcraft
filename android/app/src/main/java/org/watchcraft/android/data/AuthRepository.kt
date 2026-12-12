package org.watchcraft.android.data

import org.watchcraft.android.model.AuthStatus
import org.watchcraft.android.model.DeviceStart
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.DevicePollIn
import org.watchcraft.android.net.DevicePollOut
import org.watchcraft.android.net.DeviceStartIn
import org.watchcraft.android.net.Health
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.LoginIn
import org.watchcraft.android.net.LoginOk
import org.watchcraft.android.net.LogoutIn
import org.watchcraft.android.net.SwitchIn
import org.watchcraft.android.net.SwitchOk
import org.watchcraft.android.net.apiCall

/**
 * Signed-in state of this device: is the server there, is it in open or accounts mode, who is signed in, and
 * the two ways in (a password on the phone, a device code on the TV).
 *
 * The `authEndpoint` flag on [login] and [devicePoll] is the contract that keeps a typo on the sign-in screen
 * an ordinary error: those two answer `401` when the password or the device code is wrong, and turning that
 * into [ApiResult.Unauthorized] would bounce the user to the very screen they are on, without the server's
 * message. Every other `/auth/` call here keeps the default mapping, because their `401` really is a session
 * that went away. (`request()` in `frontend/src/lib/api.ts` exempts all of `/auth/` from its 401 handler;
 * `switch` and `logout` are the two where a lost session is exactly what the caller has to react to.)
 *
 * Signing in also changes whose account this device acts as, which is app state rather than API state: a
 * caller stores `public_id`/`account` from [LoginOk] (N-10, through the container's settings).
 */
class AuthRepository(private val api: HubApi) {
    /** `GET /api/health`: the setup screen's "does this address answer" check. */
    suspend fun health(): ApiResult<Health> = apiCall { api.health() }

    /** `GET /api/auth/status`: the mode of this server and the account session, if any. */
    suspend fun status(): ApiResult<AuthStatus> = apiCall { api.authStatus() }

    /**
     * `POST /api/auth/login`: sign in with a username and password.
     *
     * [deviceLabel] is what the account's device list shows for this session; the server falls back to the
     * User-Agent's `WatchCraftAndroid/…` label when it is left out.
     */
    suspend fun login(
        username: String,
        password: String,
        deviceLabel: String? = null,
    ): ApiResult<LoginOk> = apiCall(authEndpoint = true) {
        api.login(LoginIn(username = username, password = password, device_label = deviceLabel))
    }

    /** `POST /api/auth/switch`: act as another account this device already holds a cookie for. */
    suspend fun switchAccount(publicId: String): ApiResult<SwitchOk> =
        apiCall { api.switchAccount(SwitchIn(publicId)) }

    /**
     * `POST /api/auth/logout`: drop the active session — or, with [all], every session of the account.
     *
     * [publicId] names the account to sign out; leaving it out signs out whatever is active.
     */
    suspend fun logout(publicId: String? = null, all: Boolean? = null): ApiResult<AuthStatus> =
        apiCall { api.logout(LogoutIn(public_id = publicId, all = all)) }

    /** `POST /api/auth/device/start`: the code a TV shows and the `link` the phone opens. */
    suspend fun deviceStart(deviceLabel: String? = null): ApiResult<DeviceStart> =
        apiCall { api.deviceStart(DeviceStartIn(deviceLabel)) }

    /**
     * `POST /api/auth/device/poll`: ask whether the code was approved.
     *
     * A `401` here is a bad token, not a lost session, so it stays an error the link screen can show — the
     * caller polls every `interval` seconds until `status` is `approved`.
     */
    suspend fun devicePoll(poll: String): ApiResult<DevicePollOut> =
        apiCall(authEndpoint = true) { api.devicePoll(DevicePollIn(poll)) }
}
