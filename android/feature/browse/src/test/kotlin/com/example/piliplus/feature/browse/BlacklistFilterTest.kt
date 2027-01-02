package com.example.piliplus.feature.browse

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BlacklistFilterTest {
    @get:Rule val temporary = TemporaryFolder()

    private suspend fun withSettings(block: suspend SettingsRepository.() -> Unit) {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) {
                temporary.root.resolve("settings.preferences_pb")
            }
            val settings = SettingsRepository(store, scope)
            withTimeout(10_000) {
                settings.ready.first { it }
                assertNull(settings.storageError.value)
                settings.block()
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun guestBlocksLocallyAndOnlySuccessfulCurrentRelationsSurviveReopening() = runBlocking {
        val actions = mutableListOf<String>()
        var current = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = request.body as FormBody
            actions += body.value((0 until body.size).single { body.name(it) == "act" })
            if (actions.size == 3) current = false
            val result = if (actions.size == 1) """{"code":-500,"message":"移除失败"}""" else """{"code":0,"data":{}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(result.toResponseBody()).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(AnonymousSession, client))
        val block = BrowseAction("block", "member", emptyMap(), item = BrowseItem("42", "甲"))
        val unblock = block.copy(name = "unblock", route = "blacklist", currentMid = 100L)
        val missing = runCatching { BrowseMemberSource(repository).perform(block) }.exceptionOrNull()
        assertTrue(missing is IllegalStateException)
        withSettings {
            val source = BrowseMemberSource(repository, this)
            assertFalse(source.perform(block).refresh)
            assertTrue(actions.isEmpty())
        }
        withSettings {
            val source = BrowseMemberSource(repository, this) { current }
            assertEquals(setOf(42L), preferences.value.blackMids)
            assertTrue(runCatching { source.perform(unblock) }.exceptionOrNull() is ApiException)
            assertEquals(setOf(42L), preferences.value.blackMids)
            editBlockedUsers(blacklistGeneration.value, add = setOf(99L))
            source.perform(unblock)
            assertEquals(setOf(99L), preferences.value.blackMids)
            source.perform(block.copy(currentMid = 100L))
            assertEquals(setOf(99L), preferences.value.blackMids)
            val stale = runCatching { source.perform(unblock) }.exceptionOrNull()
            assertTrue(stale is IllegalStateException)
            assertEquals(3, actions.size)
        }
        withSettings {
            assertEquals(setOf(99L), preferences.value.blackMids)
            BrowseMemberSource(repository, this).perform(block.copy(currentMid = 200L))
        }
        withSettings { assertEquals(listOf(99L, 42L), preferences.value.blackMids.toList()) }
        assertEquals(listOf("6", "6", "5", "5"), actions)
    }

    @Test fun webRecommendationsKeepFeedOrderAfterUnblockingAndMergeOnlineBlocksOnClose() = runBlocking {
        val feed = Json.parseToJsonElement("""{"item":[
            {"goto":"av","id":303,"title":"A","owner":{"mid":73,"name":"甲"},"stat":{"view":100,"like":10}},
            {"goto":"av","id":202,"title":"B","owner":{"mid":99,"name":"乙"},"stat":{"view":100,"like":10}},
            {"goto":"av","id":101,"title":"C","owner":{"mid":42,"name":"丙"},"stat":{"view":100,"like":10}}
        ]}""").jsonObject
        fun SettingsRepository.visibleOwners() = BrowseParsers.recommendWeb(
            feed, BrowsePreferences(blackMids = preferences.value.blackMids),
        ).map { it.metadata.ownerMid }

        withSettings {
            assertEquals(listOf(73L, 99L, 42L), visibleOwners())
            blockUser(42)
            blockUser(99)
            assertEquals(listOf(73L), visibleOwners())
            val owner = blacklistGeneration.value
            editBlockedUsers(owner, remove = 42)
            assertEquals(listOf(73L, 42L), visibleOwners())
            finishBlacklist(owner, setOf(73L)) { true }
            assertEquals(listOf(42L), visibleOwners())
        }
        withSettings {
            assertEquals(listOf(99L, 73L), preferences.value.blackMids.toList())
            assertEquals(listOf(42L), visibleOwners())
        }
    }
}
