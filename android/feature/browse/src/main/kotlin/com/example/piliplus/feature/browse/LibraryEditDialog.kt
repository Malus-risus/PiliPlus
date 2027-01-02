package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.AlertDialog

@Composable
internal fun LibraryEditDialog(
    route: String,
    selection: LibrarySelection,
    onDismiss: () -> Unit,
    onConfirm: (Long?) -> Unit,
) {
    val edit = selection.edit ?: return
    var target by rememberSaveable(edit) { mutableStateOf<Long?>(null) }
    val deleting = edit == LibraryEdit.DELETE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (deleting) "提示" else edit.label + "到") },
        text = {
            if (deleting) Text(when (route) {
                "history", "historySearch" -> "确认删除所选历史记录吗？"
                "later", "laterSearch" -> "确认删除所选稍后再看吗？"
                else -> "确认删除所选收藏吗？"
            }) else Column(Modifier.verticalScroll(rememberScrollState())) {
                selection.folders.forEach { folder ->
                    val id = folder.id.toLongOrNull() ?: return@forEach
                    Row(Modifier.fillMaxWidth().clickable { target = id }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = target == id, onClick = { target = id })
                        Text(folder.title)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (deleting) onConfirm(null) else target?.let(onConfirm) }) { Text("确认") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) }
        },
    )
}
