package com.example.piliplus.feature.browse

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.string
import com.yalantis.ucrop.UCrop
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.BreakIterator
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private const val FAV_TITLE_LIMIT = 20
private const val FAV_INTRO_LIMIT = 200
private const val FAV_COVER_LIMIT = 20 * 1024 * 1024

internal fun String.limitInputCharacters(maxLength: Int): String {
    if (length <= maxLength) return this
    // Android 8's regex engine can split a joined emoji at the field limit.
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT)
    characters.setText(this)
    val end = characters.next(maxLength)
    return if (end == BreakIterator.DONE) this else substring(0, end)
}

internal data class CreateFavCover(val bytes: ByteArray, val mimeType: String, val fileName: String)

internal data class FavoriteFolderInfo(
    val title: String = "",
    val intro: String = "",
    val isPublic: Boolean = true,
    val cover: String = "",
)

internal fun isPublicFavoriteFolder(attr: Int): Boolean = (attr and 1) == 0

internal fun parseFavoriteFolderInfo(data: JsonObject): FavoriteFolderInfo {
    val attr = data.int("attr")
    return FavoriteFolderInfo(
        title = data.string("title"),
        intro = data.string("intro"),
        isPublic = isPublicFavoriteFolder(attr),
        cover = data.string("cover"),
    )
}

internal data class FavoriteFolderRequest(val path: String, val fields: Map<String, Any>)

internal fun favoriteFolderRequest(
    mediaId: Long?, title: String, intro: String, isPublic: Boolean, cover: String,
): FavoriteFolderRequest {
    val encodedCover = cover.takeIf(String::isNotEmpty)?.let(::searchRefererKeyword).orEmpty()
    val fields = buildMap<String, Any> {
        if (mediaId != null) put("media_id", mediaId)
        put("title", title)
        put("intro", intro)
        put("privacy", if (isPublic) 0 else 1)
        put("cover", encodedCover)
    }
    // shortcut: BiliRepository folder helpers omit cover, use them when they accept it.
    return FavoriteFolderRequest(if (mediaId == null) BiliEndpoints.addFolder else BiliEndpoints.editFolder, fields)
}

internal suspend fun submitFavoriteFolder(
    repository: BiliRepository, mediaId: Long?, title: String, intro: String, isPublic: Boolean, cover: String,
): JsonObject {
    val request = favoriteFolderRequest(mediaId, title, intro, isPublic, cover)
    return repository.api.post(request.path, request.fields)
}

internal data class CreateFavState(
    val title: String = "",
    val intro: String = "",
    val isPublic: Boolean = false,
    val cover: String = "",
    val loading: Boolean = false,
    val saving: Boolean = false,
    val uploadingCover: Boolean = false,
    val loadError: String? = null,
    val notice: String? = null,
    val saved: String? = null,
)

internal class CreateFavViewModel(
    repository: BiliRepository,
    private val mediaId: Long?,
    private val readCover: suspend (String) -> CreateFavCover = { throw IllegalStateException("无法读取封面") },
) : ViewModel() {
    private val repository = BiliRepository(repository.api.boundTo(BiliEndpoints.favFolderInfo))
    private val mutableState = MutableStateFlow(CreateFavState(loading = mediaId != null))
    val state = mutableState.asStateFlow()
    private var loadJob: Job? = null
    private var coverJob: Job? = null

    init {
        if (mediaId != null) load()
    }

    private fun load() {
        loadJob?.cancel()
        mutableState.update { it.copy(loading = true, loadError = null) }
        loadJob = viewModelScope.launch {
            try {
                val id = mediaId ?: return@launch
                val info = parseFavoriteFolderInfo(repository.api.get(BiliEndpoints.favFolderInfo, mapOf("media_id" to id)))
                mutableState.update {
                    it.copy(
                        title = info.title,
                        intro = info.intro,
                        isPublic = info.isPublic,
                        cover = info.cover,
                        loading = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update {
                    it.copy(
                        loading = false,
                        loadError = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试",
                    )
                }
            }
        }
    }

    fun retry() {
        if (mediaId != null) load()
    }

    fun setTitle(value: String) = mutableState.update { it.copy(title = value.limitInputCharacters(FAV_TITLE_LIMIT)) }

    fun setIntro(value: String) = mutableState.update { it.copy(intro = value.limitInputCharacters(FAV_INTRO_LIMIT)) }

    fun setPublic(value: Boolean) = mutableState.update { it.copy(isPublic = value) }

    fun removeCover() {
        if (mutableState.value.saving || mutableState.value.uploadingCover) return
        mutableState.update { it.copy(cover = "") }
    }

    fun selectCover(uri: String, croppedFile: File? = null) {
        val current = mutableState.value
        if (current.saving || current.uploadingCover) {
            croppedFile?.delete()
            return
        }
        coverJob?.cancel()
        mutableState.update { it.copy(uploadingCover = true) }
        coverJob = viewModelScope.launch {
            try {
                val file = readCover(uri)
                require(file.bytes.isNotEmpty()) { "封面文件为空" }
                val response = repository.api.upload(
                    path = BiliEndpoints.uploadImage,
                    bytes = file.bytes,
                    fileName = file.fileName,
                    parameters = mapOf("bucket" to "medialist", "dir" to "cover"),
                    mimeType = file.mimeType,
                )
                val location = response.string("location")
                check(location.isNotEmpty()) { "封面上传失败" }
                mutableState.update { it.copy(cover = location) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update {
                    it.copy(notice = failure.message?.takeIf(String::isNotBlank) ?: "封面上传失败")
                }
            } finally {
                mutableState.update { it.copy(uploadingCover = false) }
            }
        }.also { job -> job.invokeOnCompletion { croppedFile?.delete() } }
    }

    fun save() {
        val current = mutableState.value
        if (current.saving) return
        if (current.title.isEmpty()) {
            notice("名称不能为空")
            return
        }
        mutableState.update { it.copy(saving = true, saved = null) }
        val id = mediaId
        viewModelScope.launch {
            try {
                val response = submitFavoriteFolder(
                    repository, id, current.title, current.intro, current.isPublic, current.cover,
                )
                val action = if (id == null) "创建" else "编辑"
                mutableState.update {
                    it.copy(saving = false, notice = "${action}成功", saved = response.toString())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update {
                    it.copy(saving = false, notice = failure.message?.takeIf(String::isNotBlank) ?: "保存失败")
                }
            }
        }
    }

    fun consumeEvents() {
        mutableState.update { it.copy(notice = null, saved = null) }
    }

    private fun notice(message: String) = mutableState.update { it.copy(notice = message) }

    companion object {
        fun factory(repository: BiliRepository, mediaId: Long?, context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return CreateFavViewModel(repository, mediaId) { raw ->
                        withContext(Dispatchers.IO) {
                            val uri = Uri.parse(raw)
                            val resolver = context.contentResolver
                            val bytes = checkNotNull(resolver.openInputStream(uri)) { "无法读取封面" }.use { input ->
                                val output = ByteArrayOutputStream()
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                var total = 0
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    require(total <= FAV_COVER_LIMIT) { "封面文件过大" }
                                    output.write(buffer, 0, count)
                                }
                                output.toByteArray()
                            }
                            val mimeType = resolver.getType(uri)?.substringBefore(';')?.takeIf {
                                it.startsWith("image/") && !it.contains('*')
                            } ?: "image/jpeg"
                            val fileName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank) ?: "cover"
                            CreateFavCover(bytes, mimeType, fileName)
                        }
                    } as T
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateFavScreen(
    repository: BiliRepository,
    mediaId: Long? = null,
    onBack: () -> Unit,
    onSaved: (String) -> Unit = { onBack() },
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val factory = remember(repository, mediaId, context) {
        CreateFavViewModel.factory(repository, mediaId, context)
    }
    val model: CreateFavViewModel = viewModel(
        key = "create-fav:${System.identityHashCode(repository)}:${mediaId}",
        factory = factory,
    )
    val state by model.state.collectAsStateWithLifecycle()
    val showNotice by rememberUpdatedState(onNotice)
    val handleSaved by rememberUpdatedState(onSaved)
    val pickCover = rememberFavoriteCoverPicker(model, showNotice)
    var coverMenu by remember { mutableStateOf(false) }
    var lastCoverTap by remember { mutableStateOf<Long?>(null) }
    BackHandler(onBack = onBack)
    LaunchedEffect(state.notice, state.saved) {
        val message = state.notice
        val result = state.saved
        if (message != null || result != null) {
            model.consumeEvents()
            if (message != null) showNotice(message)
            if (result != null) handleSaved(result)
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(if (mediaId == null) "创建" else "编辑") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = model::save, enabled = !state.saving) { Text("完成") }
                    Spacer(Modifier.width(16.dp))
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.loadError != null -> Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(state.loadError.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = model::retry) { Text("重试") }
            }
            else -> CreateFavForm(
                state = state,
                model = model,
                onEditCover = {
                    val now = SystemClock.elapsedRealtime()
                    val previousTap = lastCoverTap
                    if (previousTap == null || now - previousTap >= 500L) {
                        lastCoverTap = now
                        if (state.cover.isNotEmpty()) coverMenu = true else pickCover()
                    }
                },
                modifier = Modifier.padding(padding),
            )
        }
    }
    if (coverMenu) {
        Dialog(onDismissRequest = { coverMenu = false }) {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.widthIn(min = 280.dp).padding(vertical = 12.dp)) {
                    CoverMenuOption("替换封面") {
                        coverMenu = false
                        pickCover()
                    }
                    CoverMenuOption("移除封面") {
                        coverMenu = false
                        model.removeCover()
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberFavoriteCoverPicker(model: CreateFavViewModel, notice: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var outputName by rememberSaveable { mutableStateOf<String?>(null) }
    val crop = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val original = source
        val output = outputName?.let { File(context.cacheDir, it) }
        source = null
        outputName = null
        when {
            result.resultCode == Activity.RESULT_OK && output != null ->
                model.selectCover(Uri.fromFile(output).toString(), output)
            else -> {
                output?.delete()
                if (result.resultCode == Activity.RESULT_CANCELED && original != null) {
                    model.selectCover(original)
                } else {
                    notice(result.data?.let { UCrop.getError(it) }?.message ?: "裁剪失败")
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val output = File.createTempFile("fav-cover-", ".jpg", context.cacheDir)
            source = uri.toString()
            outputName = output.name
            val options = UCrop.Options().apply {
                setToolbarTitle("裁剪")
                setToolbarColor(colors.secondaryContainer.toArgb())
                setToolbarWidgetColor(colors.onSecondaryContainer.toArgb())
                setStatusBarLight(colors.surface.luminance() >= .5f)
                setFreeStyleCropEnabled(false)
                setHideBottomControls(true)
            }
            crop.launch(UCrop.of(uri, Uri.fromFile(output)).withAspectRatio(16f, 9f).withOptions(options).getIntent(context))
        } catch (failure: Exception) {
            outputName?.let { File(context.cacheDir, it).delete() }
            source = null
            outputName = null
            notice(failure.message ?: "裁剪失败")
        }
    }
    return {
        if (outputName == null) {
            try {
                picker.launch("image/*")
            } catch (failure: Exception) {
                notice(failure.message ?: "无法读取图片")
            }
        }
    }
}

@Composable
private fun CoverMenuOption(label: String, onClick: () -> Unit) {
    Text(
        label,
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
        fontSize = 14.sp,
    )
}

@Composable
private fun CreateFavForm(
    state: CreateFavState,
    model: CreateFavViewModel,
    onEditCover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 25.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().background(colors.inverseOnSurface)
                .clickable(enabled = !state.uploadingCover && !state.saving, onClick = onEditCover)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("封面", Modifier.weight(1f), fontSize = 14.sp)
            if (state.cover.isNotEmpty()) {
                AsyncImage(
                    model = secureImage(state.cover),
                    contentDescription = "封面",
                    modifier = Modifier.padding(end = 10.dp).size(88.dp, 55.dp).clip(RoundedCornerShape(6.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
            if (state.uploadingCover) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.outline)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(colors.inverseOnSurface).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.width(55.dp)) {
                Text("*", color = colors.error, fontSize = 14.sp)
                Text("名称", fontSize = 14.sp)
            }
            BasicTextField(
                value = state.title,
                onValueChange = model::setTitle,
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.title.isEmpty()) Text("名称", color = colors.outline, fontSize = 14.sp)
                        inner()
                    }
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().background(colors.inverseOnSurface).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text("简介", Modifier.width(55.dp), color = colors.onSurfaceVariant, fontSize = 14.sp)
            BasicTextField(
                value = state.intro,
                onValueChange = model::setIntro,
                modifier = Modifier.weight(1f),
                minLines = 6,
                maxLines = 6,
                textStyle = TextStyle(fontSize = 14.sp, color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.TopStart) {
                        if (state.intro.isEmpty()) Text("可填写简介", color = colors.outline, fontSize = 14.sp)
                        inner()
                    }
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().background(colors.inverseOnSurface)
                .clickable { model.setPublic(!state.isPublic) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("公开", Modifier.weight(1f), fontSize = 14.sp)
            Switch(checked = state.isPublic, onCheckedChange = model::setPublic)
        }
    }
}
