package org.watchcraft.android.model

import kotlinx.serialization.json.Json

/**
 * The one [Json] the app decodes and encodes API payloads with (`net/HubApi.kt` and the `data` repositories).
 *
 * - `ignoreUnknownKeys`: the DTOs name only what `frontend/src/lib/types.ts` names, so a field the server
 *   grew (the `/auth/status` payload already carries `required` and `authenticated`) must not fail a parse.
 * - `explicitNulls = false`: a nullable property left out of the payload decodes to `null`, exactly like an
 *   optional TypeScript property, and `null` optional fields are omitted when a request body is encoded
 *   (the TS client sends `undefined` the same way).
 */
val HubJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}
