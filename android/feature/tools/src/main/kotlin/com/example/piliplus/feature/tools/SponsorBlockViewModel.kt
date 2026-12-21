package com.example.piliplus.feature.tools

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SponsorBlockUiState(
    val server: String = SponsorBlockClient.DEFAULT_SERVER,
    val userId: String = "",
    val bvid: String = "",
    val cid: String = "",
    val duration: String = "",
    val start: String = "",
    val end: String = "",
    val category: String = "sponsor",
    val action: String = "skip",
    val youtubeId: String = "",
    val segments: List<SponsorSegment> = emptyList(),
    val message: String = "",
    val fetched: Boolean = false,
    val busy: Boolean = false,
) {
    val actionOptions: Map<String, String>
        get() = SponsorBlockClient.ACTIONS.filterKeys { it in allowedSponsorActions(category) }
}

internal class SponsorBlockViewModel(
    private val preferences: SharedPreferences,
    args: Map<String, String>,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        SponsorBlockUiState(
            server = savedStateHandle.get<String>("server") ?: args["server"]
                ?: preferences.getString("server", SponsorBlockClient.DEFAULT_SERVER).orEmpty(),
            userId = savedStateHandle.get<String>("userId") ?: args["userId"]
                ?: preferences.getString("userId", null) ?: createUserId(),
            bvid = savedStateHandle.get<String>("bvid") ?: args["bvid"].orEmpty(),
            cid = savedStateHandle.get<String>("cid") ?: args["cid"].orEmpty(),
            duration = savedStateHandle.get<String>("duration") ?: args["durationMs"]?.toLongOrNull()
                ?.let { (it / 1_000.0).toString() }.orEmpty(),
            start = savedStateHandle.get<String>("start") ?: args["startMs"]?.toLongOrNull()
                ?.let { (it / 1_000.0).toString() }.orEmpty(),
            end = savedStateHandle.get<String>("end").orEmpty(),
            category = savedStateHandle.get<String>("category") ?: "sponsor",
            action = savedStateHandle.get<String>("action") ?: "skip",
            youtubeId = savedStateHandle.get<String>("youtubeId").orEmpty(),
        )
    )
    val state = mutableState.asStateFlow()

    init {
        saveInputs(mutableState.value)
    }

    fun updateServer(value: String) = updateInputs { it.copy(server = value) }
    fun updateUserId(value: String) = updateInputs { it.copy(userId = value) }
    fun updateBvid(value: String) = updateInputs { it.copy(bvid = value.trim()) }
    fun updateCid(value: String) = updateInputs { it.copy(cid = value.trim()) }
    fun updateDuration(value: String) = updateInputs { it.copy(duration = value) }
    fun updateStart(value: String) = updateInputs { it.copy(start = value) }
    fun updateEnd(value: String) = updateInputs { it.copy(end = value) }
    fun updateYoutubeId(value: String) = updateInputs { it.copy(youtubeId = value.trim()) }
    fun updateAction(value: String) = updateInputs { it.copy(action = value) }
    fun updateCategory(value: String) = updateInputs {
        val allowed = allowedSponsorActions(value)
        it.copy(category = value, action = it.action.takeIf { action -> action in allowed } ?: allowed.first())
    }

    fun checkServer() = perform { _ -> ready(); OperationResult("服务器可用") }
    fun loadUserStats() = perform { input -> OperationResult(userInfo(input.userId).toString(2)) }
    fun fetchSegments() = perform { input ->
        val segments = getSkipSegments(input.bvid, requireCid(input))
        OperationResult("已读取 ${segments.size} 个片段", segments = segments, fetched = true)
    }
    fun vote(uuid: String, type: Int) = perform { input ->
        vote(uuid, input.userId, type = type)
        OperationResult(if (type == 1) "已赞同" else "已反对")
    }
    fun submitSegment() = perform { input ->
        val cid = requireCid(input)
        val submitted = submit(
            input.bvid, cid, input.userId, milliseconds(input.duration),
            listOf(SponsorSubmission(milliseconds(input.start), milliseconds(input.end), input.category, input.action)),
        )
        val segments = getSkipSegments(input.bvid, cid)
        OperationResult("已提交 ${submitted.size} 个片段", segments = segments, fetched = true)
    }
    fun fetchPortVideo() = perform { input ->
        val binding = getPortVideo(input.bvid, requireCid(input))
        if (binding == null) OperationResult("未找到关联")
        else OperationResult("已关联 ${binding.youtubeId} · ${binding.votes} 票", youtubeId = binding.youtubeId)
    }
    fun submitPortVideo() = perform { input ->
        OperationResult("关联已提交: ${postPortVideo(input.bvid, requireCid(input), input.userId, input.youtubeId, milliseconds(input.duration))}")
    }

    private fun perform(block: suspend SponsorBlockClient.(SponsorBlockUiState) -> OperationResult) {
        val input = mutableState.value
        if (input.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val client = SponsorBlockClient(input.server)
                    preferences.edit().putString("server", input.server).putString("userId", input.userId).apply()
                    client.block(input)
                }
                mutableState.update {
                    it.copy(
                        message = result.message,
                        segments = result.segments?.toList() ?: it.segments,
                        fetched = result.fetched ?: it.fetched,
                        youtubeId = result.youtubeId ?: it.youtubeId,
                    )
                }
                saveInputs(mutableState.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: "SponsorBlock 操作失败"
                mutableState.update { it.copy(message = message) }
                ToolLog.add("SponsorBlock", message)
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun updateInputs(update: (SponsorBlockUiState) -> SponsorBlockUiState) {
        mutableState.update(update)
        saveInputs(mutableState.value)
    }

    private fun saveInputs(value: SponsorBlockUiState) {
        savedStateHandle["server"] = value.server
        savedStateHandle["userId"] = value.userId
        savedStateHandle["bvid"] = value.bvid
        savedStateHandle["cid"] = value.cid
        savedStateHandle["duration"] = value.duration
        savedStateHandle["start"] = value.start
        savedStateHandle["end"] = value.end
        savedStateHandle["category"] = value.category
        savedStateHandle["action"] = value.action
        savedStateHandle["youtubeId"] = value.youtubeId
    }

    private fun createUserId(): String =
        MessageDigest.getInstance("SHA-256").digest(UUID.randomUUID().toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .also { preferences.edit().putString("userId", it).apply() }

    private fun requireCid(value: SponsorBlockUiState) =
        value.cid.toLongOrNull()?.takeIf { it > 0 } ?: error("请输入有效的 CID")

    private fun milliseconds(value: String) =
        value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it <= Long.MAX_VALUE / 1_000.0 }
            ?.times(1_000)?.toLong() ?: error("请输入有效的秒数")

    private data class OperationResult(
        val message: String,
        val segments: List<SponsorSegment>? = null,
        val fetched: Boolean? = null,
        val youtubeId: String? = null,
    )

    class Factory(context: Context, private val args: Map<String, String>) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(SponsorBlockViewModel::class.java))
            return SponsorBlockViewModel(
                appContext.getSharedPreferences("compose-sponsor-block", Context.MODE_PRIVATE),
                args,
                extras.createSavedStateHandle(),
            ) as T
        }
    }
}

private fun allowedSponsorActions(category: String): List<String> = when (category) {
    "exclusive_access" -> listOf("full")
    "poi_highlight" -> listOf("poi")
    "padding", "music_offtopic" -> listOf("skip")
    "jumpscare" -> listOf("mute")
    "sponsor", "selfpromo" -> listOf("skip", "mute", "full")
    else -> listOf("skip", "mute")
}
