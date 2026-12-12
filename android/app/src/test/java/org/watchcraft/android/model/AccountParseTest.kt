package org.watchcraft.android.model

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads shaped like `GET /auth/status`, `POST /auth/device/start` and `GET /profiles`. */
class AccountParseTest {
    @Test
    fun authStatusInOpenModeHasNoAccounts() {
        val status = HubJson.decodeFromString(
            AuthStatus.serializer(),
            """
            {
              "mode": "open",
              "bootstrap": false,
              "required": false,
              "authenticated": true,
              "active": null,
              "account": null,
              "accounts": []
            }
            """.trimIndent()
        )

        assertEquals("open", status.mode)
        assertFalse(status.bootstrap)
        assertNull(status.active)
        assertNull(status.account)
        assertTrue(status.accounts.isEmpty())
    }

    @Test
    fun authStatusInAccountsModeCarriesTheSignedInAccount() {
        val status = HubJson.decodeFromString(
            AuthStatus.serializer(),
            """
            {
              "mode": "accounts",
              "bootstrap": false,
              "required": true,
              "authenticated": true,
              "active": "acct-public-1",
              "account": {"id": 7, "username": "ana", "role": "admin"},
              "accounts": [
                {"public_id": "acct-public-1", "username": "ana", "role": "admin", "active": true},
                {"public_id": "acct-public-2", "username": "bo", "role": "user", "active": false}
              ]
            }
            """.trimIndent()
        )

        assertEquals("accounts", status.mode)
        assertEquals("acct-public-1", status.active)
        assertEquals(7L, status.account?.id)
        // `_account_out` never sends public_id: it stays null.
        assertNull(status.account?.public_id)
        assertEquals("ana", status.account?.username)
        assertEquals("admin", status.account?.role)
        assertEquals(2, status.accounts.size)
        assertEquals("acct-public-2", status.accounts[1].public_id)
        assertEquals("bo", status.accounts[1].username)
        assertEquals("user", status.accounts[1].role)
        assertFalse(status.accounts[1].active)
    }

    @Test
    fun deviceStartCarriesTheCodeTheTvShows() {
        val start = HubJson.decodeFromString(
            DeviceStart.serializer(),
            """{"code": "ABCD-EFGH", "poll": "poll-token", "expires_in": 900, "link": "/link?code=ABCDEFGH"}"""
        )

        assertEquals("ABCD-EFGH", start.code)
        assertEquals("poll-token", start.poll)
        assertEquals(900L, start.expires_in)
        assertEquals("/link?code=ABCDEFGH", start.link)
    }

    @Test
    fun childProfileCarriesPinRailsAndControls() {
        val profile = HubJson.decodeFromString(
            Profile.serializer(),
            """
            {
              "id": 3,
              "name": "Milo",
              "emoji": "🦊",
              "color": "#7c5cff",
              "role": "child",
              "prefs": {"player": {"max_height": 720}},
              "safety_rails": "Nothing scary",
              "controls": {"search": false, "jellyfin": true},
              "created_at": "2026-01-02T03:04:05Z",
              "pin_required": true,
              "pin_locked": false,
              "account_id": 7
            }
            """.trimIndent()
        )

        assertEquals(3L, profile.id)
        assertEquals("child", profile.role)
        assertEquals("Milo", profile.name)
        assertEquals("🦊", profile.emoji)
        assertEquals("#7c5cff", profile.color)
        assertTrue(profile.prefs.containsKey("player"))
        assertEquals("Nothing scary", profile.safety_rails)
        assertEquals(false, profile.controls?.get("search"))
        assertEquals(true, profile.controls?.get("jellyfin"))
        assertEquals("2026-01-02T03:04:05Z", profile.created_at)
        assertEquals(true, profile.pin_required)
        assertEquals(false, profile.pin_locked)
    }

    @Test
    fun adultProfileLeavesTheChildOnlyFieldsNull() {
        val profile = HubJson.decodeFromString(
            Profile.serializer(),
            """{"id": 1, "role": "adult", "name": "Ana", "emoji": "🙂", "color": "#7c5cff", "prefs": {}}"""
        )

        assertEquals(1L, profile.id)
        assertEquals("adult", profile.role)
        assertTrue(profile.prefs.isEmpty())
        assertNull(profile.created_at)
        assertNull(profile.pin_required)
        assertNull(profile.pin_locked)
        assertNull(profile.safety_rails)
        assertNull(profile.controls)
    }

    @Test
    fun aRequiredFieldThePayloadDropsFailsTheParse() {
        // `prefs` is required in `types.ts`; a payload without it is a contract break, not a null.
        assertThrows(SerializationException::class.java) {
            HubJson.decodeFromString(
                Profile.serializer(),
                """{"id": 1, "role": "adult", "name": "Ana", "emoji": "🙂", "color": "#7c5cff"}"""
            )
        }
    }
}
