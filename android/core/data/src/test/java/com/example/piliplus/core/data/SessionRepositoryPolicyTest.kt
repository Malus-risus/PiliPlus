package com.example.piliplus.core.data

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRepositoryPolicyTest {
    @Test fun temporarySelectionOverridesOnlyTheRequestedRoleIncludingAnonymous() {
        val accounts = listOf(storedAccount(1), storedAccount(2))
        val persisted = mapOf<AccountRole, String?>(
            AccountRole.MAIN to "1",
            AccountRole.VIDEO to "2",
        )
        val anonymous = temporaryRoleSelection(emptyMap(), accounts, null, AccountRole.MAIN)
        assertTrue(AccountRole.MAIN in anonymous)
        assertNull(effectiveRoleId(AccountRole.MAIN, persisted, anonymous))
        assertEquals("2", effectiveRoleId(AccountRole.VIDEO, persisted, anonymous))
        val switched = temporaryRoleSelection(anonymous, accounts, "1", AccountRole.VIDEO)
        assertEquals("1", effectiveRoleId(AccountRole.VIDEO, persisted, switched))
        assertNull(effectiveRoleId(AccountRole.MAIN, persisted, switched))
    }

    @Test fun temporarySelectionRejectsUnknownAccountWithoutChangingExistingOverrides() {
        val accounts = listOf(storedAccount(1))
        val current = mutableMapOf<AccountRole, String?>(AccountRole.MAIN to "1")
        val error = assertThrows(IllegalArgumentException::class.java) {
            temporaryRoleSelection(current, accounts, "404", AccountRole.VIDEO)
        }
        assertEquals("账号不存在", error.message)
        assertEquals(mapOf<AccountRole, String?>(AccountRole.MAIN to "1"), current)
    }

    @Test fun accountBuvidUpdateNormalizesBlankAndLeavesOtherAccountsUntouched() {
        val original = StoredSessions(accounts = listOf(storedAccount(1, "old-1"), storedAccount(2, "keep-2")))
        val blanked = original.withAccountBuvid("1", "  \t  ")
        assertNull(blanked.accounts.first { it.id == "1" }.buvid)
        assertEquals("keep-2", blanked.accounts.first { it.id == "2" }.buvid)
        assertEquals("old-1", original.accounts.first().buvid)
        val named = blanked.withAccountBuvid("1", "custom-buvid")
        assertEquals("custom-buvid", named.accounts.first().buvid)
        assertNull(named.withAccountBuvid("1", null).accounts.first().buvid)
    }

    @Test fun accountBuvidUpdateRejectsMissingAccountWithClearError() {
        val original = StoredSessions(accounts = listOf(storedAccount(1)))
        val snapshot = original.copy()
        val error = assertThrows(IllegalArgumentException::class.java) {
            original.withAccountBuvid("404", "custom")
        }
        assertEquals("账号不存在", error.message)
        assertEquals(snapshot, original)
    }

    @Test fun nullableBuvidSurvivesSessionSerialization() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val sessions = StoredSessions(accounts = listOf(storedAccount(1, null)))
        val decoded = json.decodeFromString<StoredSessions>(json.encodeToString(sessions))
        assertNull(decoded.accounts.single().buvid)
        assertEquals(sessions, decoded)
    }

    private fun storedAccount(mid: Long, buvid: String? = "buvid-$mid") = StoredAccount(
        mid = mid,
        name = "用户 $mid",
        cookies = emptyList(),
        buvid = buvid,
    )
}
