package com.example.piliplus.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.WebDavDevice
import com.example.piliplus.core.data.WebDavRepository
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WebDavScreen(
    settings: SettingsRepository,
    onBack: () -> Unit,
    operationScope: CoroutineScope,
    modifier: Modifier = Modifier,
    showTopBar: Boolean = true,
) {
    val repository = remember(settings) { WebDavRepository(settings) }
    val configuration = LocalConfiguration.current
    val defaultDevice = if (min(configuration.screenWidthDp, configuration.screenHeightDp) >= 600) {
        WebDavDevice.TABLET
    } else WebDavDevice.PHONE
    val factory = remember(repository, operationScope, defaultDevice) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                WebDavViewModel(repository, operationScope, defaultDevice) as T
        }
    }
    val model: WebDavViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    var showPassword by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val viewPadding = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val safeLeft = with(density) { viewPadding.getLeft(density, direction).toDp() }
    val safeRight = with(density) { viewPadding.getRight(density, direction).toDp() }
    val safeBottom = with(density) { viewPadding.getBottom(density).toDp() }
    val keyboardBottom = with(density) { WindowInsets.ime.getBottom(density).toDp() }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (showTopBar) {
                TopAppBar(
                    title = { Text("WebDAV 设置") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    expandedHeight = 56.dp,
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = model::save,
                modifier = Modifier.padding(end = if (showTopBar) safeRight else 0.dp, bottom = safeBottom + keyboardBottom),
            ) {
                Icon(Icons.Filled.Save, contentDescription = "保存")
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(bottom = keyboardBottom)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 20.dp + if (showTopBar) safeLeft else 0.dp,
                    end = 20.dp + if (showTopBar) safeRight else 0.dp,
                    top = 20.dp,
                    bottom = 100.dp + safeBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            OutlinedTextField(
                value = state.configuration.uri,
                onValueChange = model::setUri,
                label = { Text("地址") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.configuration.username,
                onValueChange = model::setUsername,
                label = { Text("用户") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.configuration.password,
                onValueChange = model::setPassword,
                label = { Text("密码") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = if (showPassword) KeyboardType.Text else KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = null,
                        )
                    }
                },
            )
            OutlinedTextField(
                value = state.configuration.directory,
                onValueChange = model::setDirectory,
                label = { Text("路径") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                FilledTonalButton(onClick = model::backup, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                    Text("备份设置")
                }
                FilledTonalButton(onClick = model::restore, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                    Text("恢复设置")
                }
            }
        }
    }
}
