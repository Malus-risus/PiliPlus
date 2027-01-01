package com.example.piliplus.feature.browse

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.AlertDialog as PiliAlertDialog
import com.example.piliplus.core.designsystem.Dialog as PiliDialog
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal const val EDIT_PROFILE_STATISTICS =
    "{\"appId\":5,\"platform\":3,\"version\":\"2.0.1\",\"abtest\":\"\"}"
private const val EDIT_PROFILE_BUILD = "2001100"
private const val EDIT_PROFILE_APP = "android_hd"

internal data class EditProfileData(
    val mid: Long,
    val name: String,
    val sign: String,
    val coins: Double,
    val birthday: String,
    val face: String,
    val sex: Int,
)

internal enum class EditProfileType(val segment: String) {
    UNAME("uname"),
    SIGN("sign"),
    SEX("sex"),
    BIRTHDAY("birthday");

    val path: String get() = "/x/member/app/$segment/update"
}

internal fun parseEditProfile(data: JsonObject): EditProfileData = EditProfileData(
    mid = data.number("mid"),
    name = data.str("name"),
    sign = data.str("sign"),
    coins = data.str("coins").toDoubleOrNull()?.takeIf(Double::isFinite) ?: 0.0,
    birthday = data.str("birthday"),
    face = secureImage(data.str("face")),
    sex = data.str("sex").toIntOrNull() ?: -1,
)

internal fun editProfileSexLabel(sex: Int): String = when (sex) {
    0 -> "保密"
    1 -> "男"
    2 -> "女"
    else -> "未知"
}

internal fun editProfileBirthday(date: LocalDate): String =
    date.format(DateTimeFormatter.ISO_LOCAL_DATE)

internal fun parseEditProfileBirthday(value: String): LocalDate? =
    runCatching { LocalDate.parse(value) }.getOrNull()

internal fun editProfileMyInfoParameters(): Map<String, String> = mapOf(
    "build" to EDIT_PROFILE_BUILD,
    "c_locale" to "zh_CN",
    "channel" to "master",
    "mobi_app" to EDIT_PROFILE_APP,
    "platform" to "android",
    "s_locale" to "zh_CN",
    "statistics" to EDIT_PROFILE_STATISTICS,
)

internal fun editProfileUpdateParameters(
    type: EditProfileType,
    value: String,
    accessKey: String,
): Map<String, String> = buildMap {
    put("access_key", accessKey)
    put("build", EDIT_PROFILE_BUILD)
    put("c_locale", "zh_CN")
    put("channel", "master")
    put("mobi_app", EDIT_PROFILE_APP)
    put("platform", "android")
    put("s_locale", "zh_CN")
    put("statistics", EDIT_PROFILE_STATISTICS)
    when (type) {
        EditProfileType.UNAME -> put("uname", value)
        EditProfileType.SIGN -> put("user_sign", value)
        EditProfileType.SEX -> put("sex", value)
        EditProfileType.BIRTHDAY -> put("birthday", value)
    }
}

internal sealed interface EditProfileDialog {
    data class TextEdit(
        val type: EditProfileType,
        val title: String,
        val original: String,
        val draft: String,
    ) : EditProfileDialog

    data class Sex(val current: Int) : EditProfileDialog

    data class Birthday(val initialDate: LocalDate?) : EditProfileDialog
}

internal data class EditProfileState(
    val loading: Boolean = true,
    val error: String? = null,
    val profile: EditProfileData? = null,
    val dialog: EditProfileDialog? = null,
)

internal class ProfileEditor(
    val repository: BiliRepository,
    val onIdentity: suspend (Long, String, String) -> Unit,
) {
    val csrf = repository.api.session.csrf
}

internal class EditProfileViewModel(
    private var editor: ProfileEditor,
    private val expectedMid: Long?,
) : ViewModel() {
    private val renaming = AtomicBoolean()
    private val mutable = MutableStateFlow(EditProfileState())
    val state = mutable.asStateFlow()
    private val noticeChannel = Channel<String>(Channel.BUFFERED)
    val notices = noticeChannel.receiveAsFlow()

    init {
        load()
    }

    fun bind(next: ProfileEditor) {
        if (editor === next) return
        editor = next
        // Only restart an unfinished read. Keep drafts and never replay a paid edit.
        if (mutable.value.profile == null) load()
    }

    fun load() {
        mutable.value = EditProfileState()
        val request = editor
        viewModelScope.launch {
            try {
                check(expectedMid != null && expectedMid > 0) { "账号未登录" }
                val data = request.repository.api.get(
                    path = "${BiliHttp.appBaseUrl}/x/v2/account/myinfo",
                    parameters = editProfileMyInfoParameters(),
                    appSigned = true,
                )
                if (request !== editor) return@launch
                val profile = parseEditProfile(data)
                if (profile.mid != expectedMid) {
                    mutable.value = EditProfileState(loading = false, error = "用户信息异常")
                    return@launch
                }
                mutable.update { it.copy(loading = false, error = null, profile = profile) }
                request.syncIdentity(profile)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (request !== editor) return@launch
                mutable.update {
                    it.copy(loading = false, error = failure.message ?: "加载失败")
                }
            }
        }
    }

    fun openNickname() {
        val profile = mutable.value.profile ?: return
        if (profile.coins < 6) {
            notice("硬币不足")
            return
        }
        openText(EditProfileType.UNAME, "昵称", profile.name)
    }

    fun openSignature() {
        val profile = mutable.value.profile ?: return
        openText(EditProfileType.SIGN, "个性签名", profile.sign)
    }

    fun openSex() {
        val profile = mutable.value.profile ?: return
        mutable.update { it.copy(dialog = EditProfileDialog.Sex(profile.sex)) }
    }

    fun openBirthday() {
        val profile = mutable.value.profile ?: return
        mutable.update {
            it.copy(dialog = EditProfileDialog.Birthday(parseEditProfileBirthday(profile.birthday)))
        }
    }


    fun updateDraft(value: String) {
        mutable.update { current ->
            val dialog = current.dialog as? EditProfileDialog.TextEdit ?: return@update current
            val limit = if (dialog.type == EditProfileType.UNAME) 16 else 70
            current.copy(dialog = dialog.copy(draft = value.take(limit)))
        }
    }

    fun dismissDialog() {
        mutable.update { it.copy(dialog = null) }
    }

    private suspend fun ProfileEditor.syncIdentity(profile: EditProfileData) {
        if (profile.name.isBlank() || profile.face.isBlank()) return
        try {
            onIdentity(profile.mid, profile.name, profile.face)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A cache failure must not turn a successful account change into a failed edit.
        }
    }

    fun uploadAvatar(file: File) {
        viewModelScope.launch {
            try {
                if (mutable.value.profile == null) return@launch
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                check(bytes.isNotEmpty()) { "无法读取图片" }
                if (mutable.value.profile == null) return@launch
                val request = editor
                request.repository.api.upload(
                    path = "/x/member/web/face/update",
                    bytes = bytes, fileName = file.name, fieldName = "face",
                    parameters = mapOf("dopost" to "save", "DisplayRank" to "10000"),
                    expectedQueryCsrf = request.csrf.orEmpty(),
                )
                notice("修改成功")
                delay(500)
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice(failure.message ?: "修改失败")
            } finally {
                file.delete()
            }
        }
    }

    fun confirmEdit() {
        val current = mutable.value
        val dialog = current.dialog as? EditProfileDialog.TextEdit ?: return
        val profile = current.profile ?: return
        val rename = dialog.type == EditProfileType.UNAME
        when {
            dialog.draft == dialog.original || (rename && dialog.draft == profile.name) ->
                notice("与原${dialog.title}相同")
            rename && profile.coins < 6 -> notice("硬币不足")
            else -> update(dialog.type, dialog.draft, dialog)
        }
    }

    fun selectSex(sex: Int) {
        val current = mutable.value.profile?.sex
        dismissDialog()
        if (sex != current) update(EditProfileType.SEX, sex.toString())
    }

    fun selectBirthday(date: LocalDate) {
        dismissDialog()
        update(EditProfileType.BIRTHDAY, editProfileBirthday(date))
    }

    private fun openText(type: EditProfileType, title: String, original: String) {
        mutable.update {
            it.copy(dialog = EditProfileDialog.TextEdit(type, title, original, original))
        }
    }

    private fun update(type: EditProfileType, value: String, submitted: EditProfileDialog.TextEdit? = null) {
        if (mutable.value.profile == null) return
        val request = editor
        val accessKey = request.repository.api.session.accessKey?.takeIf(String::isNotBlank)
        if (accessKey == null) {
            notice("请退出账号后重新登录")
            return
        }
        // A second draft spends the same balance until the first rename settles.
        if (type == EditProfileType.UNAME && !renaming.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                request.repository.api.post(
                    path = type.path,
                    parameters = editProfileUpdateParameters(type, value, accessKey),
                    appSigned = true,
                )
                mutable.update { current ->
                    val profile = current.profile ?: return@update current
                    val updated = when (type) {
                        EditProfileType.UNAME -> profile.copy(
                            name = value,
                            coins = profile.coins - 6,
                        )
                        EditProfileType.SIGN -> profile.copy(sign = value)
                        EditProfileType.SEX -> profile.copy(sex = value.toIntOrNull() ?: profile.sex)
                        EditProfileType.BIRTHDAY -> profile.copy(birthday = value)
                    }
                    current.copy(
                        profile = updated,
                        dialog = if (current.dialog === submitted) null else current.dialog,
                    )
                }
                notice("修改成功")
                if (type == EditProfileType.UNAME) mutable.value.profile?.let { request.syncIdentity(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice(failure.message ?: "修改失败")
            } finally {
                if (type == EditProfileType.UNAME) renaming.set(false)
            }
        }
    }

    private fun notice(message: String) {
        noticeChannel.trySend(message)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProfileScreen(
    repository: BiliRepository,
    onBack: () -> Unit,
    expectedMid: Long?,
    onOpenWeb: (String) -> Unit,
    onIdentity: suspend (Long, String, String) -> Unit,
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val editor = remember(repository, onIdentity) { ProfileEditor(repository, onIdentity) }
    val model: EditProfileViewModel = viewModel { EditProfileViewModel(editor, expectedMid) }
    SideEffect { model.bind(editor) }
    val state by model.state.collectAsStateWithLifecycle()
    val notice by rememberUpdatedState(onNotice)
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val pickAvatar = rememberAvatarPicker(model, onNotice)
    LaunchedEffect(model) { model.notices.collect { notice(it) } }
    BackHandler(enabled = state.dialog == null) { onBack() }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("账号资料") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
            )
        },
    ) { padding ->
        val profile = state.profile
        when {
            state.loading -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(60.dp))
            }
            state.error != null -> Box(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            ) {
                BrowseFeedError(message = state.error, onRetry = model::load)
            }
            profile != null -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            ) {
                val colors = MaterialTheme.colorScheme
                val dividerColor = colors.outline.copy(alpha = 0.1f)
                HorizontalDivider(thickness = 16.dp, color = dividerColor)
                EditProfileRow(
                    title = "头像",
                    dense = false,
                    onClick = pickAvatar,
                    trailing = { BrowseAvatarImage(profile.face, Modifier.size(55.dp)) },
                )
                HorizontalDivider(color = dividerColor)
                EditProfileRow(title = "昵称", text = profile.name, onClick = model::openNickname)
                HorizontalDivider(color = dividerColor)
                EditProfileRow(title = "性别", text = editProfileSexLabel(profile.sex), onClick = model::openSex)
                HorizontalDivider(color = dividerColor)
                EditProfileRow(title = "出生年月", text = profile.birthday, onClick = model::openBirthday)
                HorizontalDivider(color = dividerColor)
                EditProfileRow(title = "个性签名", text = profile.sign, onClick = model::openSignature)
                HorizontalDivider(thickness = 16.dp, color = dividerColor)
                EditProfileRow("头像挂件") { onOpenWeb("https://www.bilibili.com/h5/mall/pendant/home") }
                HorizontalDivider(thickness = 16.dp, color = dividerColor)
                EditProfileRow("UID", text = profile.mid.toString(), showArrow = false) {
                    clipboard?.copyBrowseText(profile.mid.toString(), notice)
                }
                HorizontalDivider(thickness = 16.dp, color = dividerColor)
                EditProfileRow("哔哩哔哩认证") { onOpenWeb("https://account.bilibili.com/official/mobile/home") }
                HorizontalDivider(thickness = 16.dp, color = dividerColor)
                Spacer(Modifier.navigationBarsPadding())
                Spacer(Modifier.heightIn(min = 25.dp))
            }
        }
    }
    state.dialog?.let { dialog ->
        when (dialog) {
            is EditProfileDialog.TextEdit -> EditProfileTextDialog(
                dialog = dialog,
                onDraftChange = model::updateDraft,
                onDismiss = model::dismissDialog,
                onConfirm = model::confirmEdit,
            )
            is EditProfileDialog.Sex -> EditProfileSexDialog(
                current = dialog.current,
                onSelect = model::selectSex,
                onDismiss = model::dismissDialog,
            )
            is EditProfileDialog.Birthday -> EditProfileBirthdayDialog(
                initialDate = dialog.initialDate,
                onDismiss = model::dismissDialog,
                onSelect = model::selectBirthday,
            )
        }
    }
}

@Composable
private fun EditProfileRow(
    title: String,
    text: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    dense: Boolean = true,
    showArrow: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = if (dense) 48.dp else 64.dp)
            .padding(horizontal = 16.dp, vertical = if (dense) 0.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            color = colors.onSurface,
        )
        Row(
            modifier = Modifier.weight(1f).padding(start = 16.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (text != null) {
                Text(
                    text = text,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                    color = colors.outline,
                    textAlign = TextAlign.End,
                )
            } else {
                trailing?.invoke()
            }
            if (!showArrow) Spacer(Modifier.size(24.dp)) else Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = colors.outline,
            )
        }
    }
}

@Composable
private fun EditProfileTextDialog(
    dialog: EditProfileDialog.TextEdit,
    onDraftChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = remember(dialog.type, dialog.original) { FocusRequester() }
    PiliAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改${dialog.title}") },
        text = {
            OutlinedTextField(
                value = dialog.draft,
                onValueChange = onDraftChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = dialog.type == EditProfileType.UNAME,
                minLines = if (dialog.type == EditProfileType.UNAME) 1 else 4,
                maxLines = if (dialog.type == EditProfileType.UNAME) 1 else 4,
                placeholder = {
                    Text(dialog.original, fontSize = 14.sp, color = colors.outline)
                },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            )
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.outline)
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("确定")
            }
        },
    )
}

@Composable
private fun EditProfileSexDialog(
    current: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    PiliDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier.widthIn(min = 280.dp).padding(vertical = 12.dp),
            ) {
                listOf(1 to "男", 0 to "保密", 2 to "女").forEach { (sex, label) ->
                    val selected = current == sex
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable(enabled = !selected) { onSelect(sex) }
                            .padding(horizontal = 16.dp)
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            modifier = Modifier.padding(start = 10.dp).weight(1f),
                            fontSize = 14.sp,
                            color = if (selected) colors.onSurface.copy(alpha = 0.38f) else colors.onSurface,
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = colors.onSurface.copy(alpha = 0.38f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditProfileBirthdayDialog(
    initialDate: LocalDate?,
    onDismiss: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    val today = remember { LocalDate.now() }
    val initial = (initialDate ?: today).let { if (it.isAfter(today)) today else it }
    val initialMillis = remember(initial) {
        initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    val todayMillis = remember(today) {
        today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialMillis,
        yearRange = 1..today.year,
        selectableDates = remember(todayMillis) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= todayMillis
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val selected = pickerState.selectedDateMillis?.let { millis ->
                    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                }
                if (selected != null) onSelect(selected) else onDismiss()
            }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    ) {
        DatePicker(state = pickerState)
    }
}
