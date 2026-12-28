package com.example.piliplus.feature.tools

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.SettingsRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DanmakuRulesViewModelTest {
    @get:Rule val temporary = TemporaryFolder()
    private val server = MockWebServer()
    private val store = ViewModelStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operationScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    private lateinit var settings: SettingsRepository
    private val saved = listOf(DanmakuRule("legacy", DanmakuRuleType.WORD, "saved", enabled = false))
    private val old = DanmakuRule("cloud:7", DanmakuRuleType.WORD, "old", cloud = true)
    private val added = DanmakuRule("cloud:9", DanmakuRuleType.WORD, "server", cloud = true)

    @Before fun prepare() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server.start()
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) {
            temporary.root.resolve("video.preferences_pb")
        }, scope)
        runBlocking { settings.replaceVideoDanmakuRules(settings.videoDanmakuRulesGeneration, saved) }
    }

    @After fun cleanup() {
        store.clear()
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        server.close()
        Dispatchers.resetMain()
    }

    private fun reply(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
    private fun nextRequest() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)).requestLine

    private fun session() = VideoDanmakuRules(
        DanmakuCloudClient({ "bili_jct=test" }, server.url("/").toString()), settings, operationScope,
    )

    private suspend fun open(): DanmakuRulesViewModel {
        val model = ViewModelProvider.create(store, viewModelFactory {
            initializer { DanmakuRulesViewModel(session()) }
        })[DanmakuRulesViewModel::class]
        model.loading.first { it == null }
        return model
    }

    @Test fun repeatedFetchAppendsAndDeletingOneDuplicateKeepsTheOtherUntilExit() = runBlocking {
        withTimeout(10_000) {
            val page = """{"code":0,"data":{"toast":"同步提示","rule":[
                {"id":7,"type":0,"filter":"old"},{"id":9,"type":0,"filter":"server"}]}}"""
            val session = session()
            assertTrue(session.rules.value.isEmpty())
            repeat(2) {
                reply(page)
                assertEquals("同步提示", session.synchronize())
            }
            assertEquals(listOf(old, added, old, added), session.rules.value)
            reply("""{"code":0}""")
            session.remove(session.rules.value[2])
            assertEquals(listOf(old, added, added), session.rules.value)
            assertEquals(saved, settings.videoDanmakuRules.value)
            session.close()
            settings.videoDanmakuRules.first { it == listOf(old, added, added) }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun failedFetchShowsErrorAndOnlyClearingTheEntryCommitsAnEmptySnapshot() = runBlocking {
        withTimeout(10_000) {
            reply("""{"code":-101,"message":"请登录"}""")
            val model = open()
            assertEquals("请登录", model.messages.first())
            assertTrue(model.rules.value.isEmpty())
            assertEquals(saved, settings.videoDanmakuRules.value)
            store.clear()
            settings.videoDanmakuRules.first { it.isEmpty() }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun editCommitsEachSuccessfulStepAndNeverRefetches() = runBlocking {
        withTimeout(20_000) {
            for (deleted in listOf(true, false)) for (accepted in listOf(true, false)) {
                settings.replaceVideoDanmakuRules(settings.videoDanmakuRulesGeneration, saved)
                reply("""{"code":0,"data":{"rule":[{"id":7,"type":0,"filter":"old"}]}}""")
                val model = open()
                assertEquals(listOf(old), model.rules.value)
                assertEquals("GET /x/dm/filter/user HTTP/1.1", nextRequest())
                reply(if (deleted) """{"code":0}""" else """{"code":-1,"message":"删除被拒绝"}""")
                reply(if (accepted) """{"code":0,"data":{"id":9,"type":0,"filter":"server"}}"""
                    else """{"code":-2,"message":"添加被拒绝"}""")
                model.submit(DanmakuRuleType.WORD, "draft", model.rules.value.single())
                model.loading.first { it == null }
                assertEquals("POST /x/dm/filter/user/del HTTP/1.1", nextRequest())
                assertEquals("POST /x/dm/filter/user/add HTTP/1.1", nextRequest())
                assertEquals(listOf(if (deleted) "删除成功" else "删除被拒绝", if (accepted) "添加成功" else "添加被拒绝"),
                    model.messages.take(2).toList())
                val expected = listOfNotNull(old.takeUnless { deleted }, added.takeIf { accepted })
                assertEquals(expected, model.rules.value)
                assertEquals(saved, settings.videoDanmakuRules.value)
                store.clear()
                settings.videoDanmakuRules.first { it == expected }
            }
            assertEquals(12, server.requestCount)
        }
    }

    @Test fun cancelledDeleteDoesNotStartAnAddOrRemoveTheDisabledRow() = runBlocking {
        withTimeout(10_000) {
            val disabled = old.copy(enabled = false)
            settings.replaceVideoDanmakuRules(settings.videoDanmakuRulesGeneration, listOf(disabled, added))
            reply("""{"code":0,"data":{"rule":[{"id":7,"type":0,"filter":"old"}]}}""")
            val model = open()
            assertEquals("GET /x/dm/filter/user HTTP/1.1", nextRequest())
            assertEquals(listOf(disabled), model.rules.value)
            model.submit(old.type, "draft", model.rules.value.single())
            assertEquals("POST /x/dm/filter/user/del HTTP/1.1", nextRequest())
            store.clear()
            reply("""{"code":0}""")
            settings.videoDanmakuRules.first { it == listOf(disabled) }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun invalidEditNeverDeletesTheOriginalRegex() = runBlocking {
        withTimeout(10_000) {
            reply("""{"code":0,"data":{"rule":[{"id":7,"type":1,"filter":"old"}]}}""")
            val model = open()
            val previous = model.rules.value.single()
            model.submit(previous.type, "[", previous)
            model.loading.first { it == null }
            assertEquals(listOf(previous), model.rules.value)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun closingAPreResetEntryCannotReplaceFreshRules() = runBlocking {
        withTimeout(10_000) {
            reply("""{"code":0,"data":{"rule":[{"id":7,"type":0,"filter":"old"}]}}""")
            assertEquals(listOf(old), open().rules.value)
            settings.resetAll()
            settings.replaceVideoDanmakuRules(settings.videoDanmakuRulesGeneration, listOf(added))
            store.clear()
            operationScope.coroutineContext.job.children.toList().joinAll()
            assertEquals(listOf(added), settings.videoDanmakuRules.value)
        }
    }
}
