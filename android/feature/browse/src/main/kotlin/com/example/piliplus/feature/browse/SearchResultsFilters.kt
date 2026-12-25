package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchResultsFilters(filters: SearchResultFilters, onApply: (SearchResultFilters, String?) -> Unit) {
    val values = filters.values
    val type = values["type"]
    val video = type == "all"
    val user = type == "bili_user"
    if (!video && !user && type != "article") return
    val order = values["order"].orEmpty()
    val userOrder = userOrderValues.indexOf(order to values.getValue("order_sort")).coerceAtLeast(0)
    val userType = values.getValue("user_type").toInt()
    val articleOrder = order.ifEmpty { "totalrank" }
    val category = values.getValue("category_id").toInt()
    val colors = MaterialTheme.colorScheme
    var showSheet by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = if (video) 12.dp else 25.dp, end = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (video) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                videoOrders.forEach { (code, label) ->
                    Text(label, Modifier.clip(RoundedCornerShape(6.dp)).selectable(order == code) {
                        onApply(filters.change(mapOf("order" to code)), null)
                    }.padding(horizontal = 11.dp, vertical = 5.dp), fontSize = 13.sp,
                        color = if (code == order) colors.primary else colors.outline)
                }
            }
            VerticalDivider(Modifier.height(17.dp))
            Spacer(Modifier.width(3.dp))
        } else {
            val sort = if (user) userOrders[userOrder] else articleOrders.getValue(articleOrder)
            val group = if (user) "用户类型: ${userTypes[userType]}" else "分区: ${articleZones.getValue(category)}"
            Text("排序: $sort", color = colors.outline, maxLines = 1, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            Text(group, color = colors.outline, maxLines = 1, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
        }
        IconButton(onClick = { showSheet = true }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.FilterList, "筛选", Modifier.size(18.dp), tint = colors.primary)
        }
    }
    if (!showSheet) return
    fun choose(label: String, vararg options: Pair<String, String>) {
        showSheet = false
        onApply(filters.change(mapOf(*options)), label)
    }
    val size = LocalWindowInfo.current.containerSize
    ModalBottomSheet(
        onDismissRequest = { showSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = with(LocalDensity.current) { minOf(size.width, size.height).toDp().coerceAtMost(640.dp) },
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 100.dp)) {
            when {
                user -> {
                    SearchFilterGroup("用户粉丝数及等级排序顺序") {
                        userOrders.forEachIndexed { index, label ->
                            SearchOption(label, index == userOrder) {
                                val (key, sort) = userOrderValues[index]
                                choose(label, "order" to key, "order_sort" to sort)
                            }
                        }
                    }
                    SearchFilterGroup("用户分类") {
                        userTypes.forEachIndexed { index, label ->
                            SearchOption(label, index == userType) { choose(label, "user_type" to index.toString()) }
                        }
                    }
                }
                video -> {
                    SearchFilterGroup("发布时间") {
                        videoPubTimes.forEachIndexed { index, label ->
                            SearchOption(label, filters.pubTime == index) {
                                showSheet = false
                                onApply(filters.publication(index, LocalDate.now()), null)
                            }
                        }
                    }
                    SearchDates(filters) { onApply(it, null) }
                    SearchFilterGroup("内容时长") {
                        videoDurations.forEachIndexed { index, label ->
                            SearchOption(label, values["duration"] == index.toString()) {
                                choose(label, "duration" to index.toString())
                            }
                        }
                    }
                    SearchFilterGroup("内容分区") {
                        videoZones.forEach { (id, label) ->
                            SearchOption(label, values["tids"] == id.toString()) { choose(label, "tids" to id.toString()) }
                        }
                    }
                }
                else -> {
                    SearchFilterGroup("排序") {
                        articleOrders.forEach { (code, label) ->
                            SearchOption(label, code == articleOrder) { choose(label, "order" to code) }
                        }
                    }
                    SearchFilterGroup("分区") {
                        articleZones.forEach { (id, label) ->
                            SearchOption(label, id == category) { choose(label, "category_id" to id.toString()) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterGroup(title: String, content: @Composable () -> Unit) {
    Text(title, Modifier.padding(top = 20.dp, bottom = 10.dp), fontSize = 16.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }
}

@Composable
private fun SearchOption(label: String, selected: Boolean, modifier: Modifier = Modifier, date: Boolean = false,
    onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val background = when {
        selected -> colors.secondaryContainer
        date -> colors.outline.copy(alpha = .1f)
        else -> colors.inverseOnSurface
    }
    val color = when {
        selected -> colors.onSecondaryContainer
        date -> colors.outline.copy(alpha = .8f)
        else -> colors.onSurfaceVariant
    }
    Text(label, modifier.clip(RoundedCornerShape(6.dp)).background(background)
        .selectable(selected, onClick = onClick).padding(horizontal = 11.dp, vertical = 5.dp),
        fontSize = 14.sp, color = color, textAlign = TextAlign.Center)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchDates(filters: SearchResultFilters, onChange: (SearchResultFilters) -> Unit) {
    var pickingStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SearchOption(filters.begin.toString(), filters.pubTime == null && filters.customBegin, Modifier.weight(1f),
            date = true) { pickingStart = true }
        Text("至", fontSize = 13.sp)
        SearchOption(filters.end.toString(), filters.pubTime == null && filters.customEnd, Modifier.weight(1f),
            date = true) { pickingStart = false }
    }
    val first = pickingStart ?: return
    val today = LocalDate.now()
    val min = if (first) LocalDate.of(2009, 6, 26) else filters.begin
    val max = if (first) filters.end else today
    fun LocalDate.utcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = (if (first) filters.begin else filters.end).utcMillis(),
        yearRange = min.year..max.year,
        selectableDates = remember(min, max) {
            val range = min.utcMillis()..max.utcMillis()
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in range
            }
        },
    )
    DatePickerDialog(onDismissRequest = { pickingStart = null }, confirmButton = {
        TextButton(enabled = picker.selectedDateMillis != null, onClick = {
            picker.selectedDateMillis?.let { millis ->
                val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                pickingStart = null
                onChange(filters.date(first, date, today))
            }
        }) { Text("确定") }
    }, dismissButton = { TextButton(onClick = { pickingStart = null }) { Text("取消") } }) {
        DatePicker(state = picker)
    }
}
