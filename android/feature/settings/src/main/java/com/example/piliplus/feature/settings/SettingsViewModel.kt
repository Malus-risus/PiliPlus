package com.example.piliplus.feature.settings

import android.content.Context
import android.view.Window
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsCatalog
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.PiliDynamicColors
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

internal data class SettingsUiState(
    val catalog: List<SettingDescriptor> = SettingsCatalog.normalize(emptyList()),
    val catalogError: String? = null,
    val message: String? = null,
    val messageId: Long = 0,
    val display: DisplayModeState = DisplayModeState(),
    val quickFavFolders: List<FavoriteFolder>? = null,
    val buvidTargets: List<BuvidTarget> = emptyList(),
)

internal class SettingsViewModel(
    context: Context,
    private val settings: SettingsRepository,
    providedSessions: SessionRepository? = null,
    providedOperationScope: CoroutineScope? = null,
    providedRepository: BiliRepository? = null,
) : ViewModel() {
    val operationScope = providedOperationScope ?: viewModelScope
    val sessions = providedSessions ?: SessionRepository(context.applicationContext, operationScope)
    val repository = providedRepository ?: BiliRepository(BiliApiClient(session = sessions))
    private val mutableState = MutableStateFlow(SettingsUiState())
    val state = mutableState.asStateFlow()
    private val applicationContext = context.applicationContext

    init {
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) { SettingsCatalog.read(applicationContext) }
                mutableState.update { it.copy(catalog = catalog, catalogError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(catalogError = "无法读取设置目录，请重新打开设置") }
            }
        }
    }

    private fun save(onSaved: () -> Unit = {}, edit: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                edit()
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage(error.message ?: "设置保存失败")
            }
        }

    fun set(descriptor: SettingDescriptor, value: JsonElement, onSaved: () -> Unit = {}) {
        save(onSaved) {
            settings.set(descriptor.key, value, descriptor.box)
            if (descriptor.needReboot) showMessage("重启生效")
        }
    }

    fun setFields(fields: Map<String, JsonElement>, onSaved: () -> Unit = {}) {
        save(onSaved) {
            settings.setAll(fields)
        }
    }

    fun reset(descriptor: SettingDescriptor, onSaved: () -> Unit = {}) {
        save(onSaved) { settings.reset(descriptor.key, descriptor.box) }
    }

    fun refreshBuvidTargets(onReady: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                sessions.awaitReady()
                val exported = runCatching { sessions.exportAccounts() }.getOrDefault("{}")
                val targets = buvidTargets(
                    globalBuvid = settings.deviceBuvid(),
                    accounts = sessions.accounts.value,
                    accountBuvids = parseAccountBuvids(exported),
                )
                mutableState.update { it.copy(buvidTargets = targets) }
                onReady()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage(error.message ?: "读取 buvid 失败")
                onReady()
            }
        }
    }

    fun saveBuvid(targets: List<BuvidTarget>, onSaved: () -> Unit = {}) {
        save(onSaved) {
            val updates = buvidUpdates(targets)
            updates.firstOrNull { it.accountId == null }?.let { target ->
                settings.set("buvid", JsonPrimitive(target.buvid))
            }
            updates.forEach { target ->
                val accountId = target.accountId ?: return@forEach
                sessions.setAccountBuvid(accountId, target.buvid)
            }
        }
    }

    fun theme(key: String, value: Number) {
        save { settings.set(key, JsonPrimitive(value)) }
    }

    fun dynamicColor(enabled: Boolean) {
        val available = enabled && PiliDynamicColors.initialize(applicationContext)
        if (enabled && !available) showMessage("设备可能不支持动态取色")
        save { settings.setBoolean("dynamicColor", available || (enabled && BuildConfig.DEBUG)) }
    }

    fun changeSpeed(change: SpeedChange, onSaved: () -> Unit = {}) {
        save(onSaved) {
            val box = if (change.key == "enableAutoLongPressSpeed") PreferenceBox.SETTING else PreferenceBox.VIDEO
            if (change.value == null) settings.reset(change.key, box)
            else settings.set(change.key, change.value, box)
        }
    }

    private var displayJob: Job? = null

    fun selectDisplayMode(window: Window, selected: ScreenMode? = null) {
        displayJob?.cancel()
        displayJob = save {
            settings.ready.first { it }
            val modes = window.screenModes()
            val preferred = selected ?: modes.restoreMode(settings.preferences.value.string("displayMode"))
            window.requestMode(preferred)
            delay(100)
            val display = window.displayState(modes)
            mutableState.update { it.copy(display = display) }
            settings.set("displayMode", JsonPrimitive(display.preferred.storageValue))
        }
    }

    fun showMessage(message: String) {
        mutableState.update { it.copy(message = message, messageId = it.messageId + 1) }
    }

    fun openQuickFav() {
        val account = sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin } ?: return
        viewModelScope.launch {
            try {
                val response = repository.api.get(BiliEndpoints.favFolder, mapOf("up_mid" to account.mid))
                val folders = parseFavoriteFolders(response)
                if (folders.isNotEmpty()) mutableState.update { it.copy(quickFavFolders = folders) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage(error.message ?: error.toString())
            }
        }
    }

    fun dismissQuickFav() {
        mutableState.update { it.copy(quickFavFolders = null) }
    }

    fun consumeMessage(messageId: Long) {
        mutableState.update { if (it.messageId == messageId) it.copy(message = null) else it }
    }
}
