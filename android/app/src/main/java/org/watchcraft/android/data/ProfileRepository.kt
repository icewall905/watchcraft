package org.watchcraft.android.data

import org.watchcraft.android.model.Profile
import org.watchcraft.android.net.ApiResult
import org.watchcraft.android.net.HubApi
import org.watchcraft.android.net.OkOut
import org.watchcraft.android.net.UnlockIn
import org.watchcraft.android.net.apiCall

/**
 * The profile picker's data: who is in this household, and unlocking a profile that has a PIN.
 *
 * A wrong PIN never comes back as `401`: the server answers `403` with `Incorrect PIN. Try again.` and, after
 * five attempts, `429` with a retry wait (`profile_pins.unlock`). Both stay ordinary [ApiResult.HttpError]s
 * with the server's own message, which is what the keypad shows — so no call here needs the auth-exempt
 * mapping.
 */
class ProfileRepository(private val api: HubApi) {
    /** `GET /api/profiles`: the profiles this account can pick, with their emoji, colour and PIN state. */
    suspend fun profiles(): ApiResult<List<Profile>> = apiCall { api.profiles() }

    /** `POST /api/profiles/{id}/unlock`: unlock [id] for this session with [pin]. */
    suspend fun unlock(id: Long, pin: String): ApiResult<OkOut> =
        apiCall { api.unlock(id = id, body = UnlockIn(pin)) }
}
