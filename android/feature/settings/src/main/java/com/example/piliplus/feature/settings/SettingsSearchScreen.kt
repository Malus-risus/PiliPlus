package com.example.piliplus.feature.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingDescriptor
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun SettingsSearchScreen(
    catalog: List<SettingDescriptor>,
    preferences: AppPreferences,
    onBack: () -> Unit,
    onChange: (SettingDescriptor, JsonElement) -> Unit,
    onEdit: (SettingDescriptor) -> Unit,
    onOpenTool: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var appliedQuery by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val device = settingsDevice()
    val results = remember(catalog, appliedQuery, preferences, device) {
        searchSettings(catalog, appliedQuery, preferences, device)
    }
    LaunchedEffect(query) {
        delay(200)
        appliedQuery = query
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("搜索") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "搜索设置" },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    IconButton(onClick = {
                        if (query.isEmpty()) onBack() else {
                            query = ""
                            appliedQuery = ""
                        }
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = "清除")
                    }
                    Spacer(Modifier.width(10.dp))
                },
                expandedHeight = 56.dp,
            )
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).navigationBarsPadding().imePadding(),
        ) {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(settingsSearchColumnCount(maxWidth.value, preferences.double("smallCardWidth", 240.0))),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(results, key = ::settingId) { descriptor ->
                    SettingRow(descriptor, preferences, { onChange(descriptor, it) }, { onEdit(descriptor) }, onOpenTool)
                }
                if (results.isEmpty()) item(span = StaggeredGridItemSpan.FullLine) {
                    Column(Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(painterResource(R.drawable.settings_http_error), null,
                            Modifier.height(200.dp).aspectRatio(716.4612f / 606.00222f))
                        Spacer(Modifier.height(30.dp))
                        SelectionContainer(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                            Text("没有数据", style = MaterialTheme.typography.titleSmall)
                        }
                        Spacer(Modifier.height(40.dp))
                    }
                }
            }
        }
    }
}
