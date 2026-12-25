/** Private ordered filter editor with complete validated JSON rule import. */
package vn.tuivoz.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.filters.*
import vn.tuivoz.app.data.preferences.PrivateBackup

@Composable fun FilterEditorScreen() {
    val store = (LocalContext.current.applicationContext as TuiVozApplication).preferences
    val backup by store.backup.collectAsState(initial = PrivateBackup())
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(backup.filters) { text = Json { prettyPrint = true; encodeDefaults = true }.encodeToString(ListSerializer(FilterRule.serializer()), backup.filters) }
    fun change(update: (List<FilterRule>) -> List<FilterRule>) { scope.launch {
        try { store.update { it.copy(filters = update(it.filters)) }; error = null }
        catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "Quy tắc không hợp lệ." }
    } }
    val actionLabel = mapOf("hide" to "Ẩn", "delete" to "Xóa", "highlight" to "Tô sáng")
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Quy tắc khớp đầu tiên được áp dụng. Chỉ thay đổi nội dung hiển thị trên máy.")
        backup.filters.forEachIndexed { index, rule ->
            Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${index + 1}. ${rule.name}", style = MaterialTheme.typography.titleMedium)
                    Text("${actionLabel[rule.action] ?: rule.action} · ${if (rule.enabled) "Bật" else "Tắt"}",
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Switch(rule.enabled, { enabled -> change { list -> list.map { if (it.id == rule.id) it.copy(enabled = enabled) else it } } },
                            modifier = Modifier.semantics { contentDescription = "Bật quy tắc ${rule.name}" })
                        TextButton(enabled = index > 0, modifier = Modifier.heightIn(min = 48.dp),
                            onClick = { change { it.toMutableList().apply { add(index - 1, removeAt(index)) } } }) { Text("Lên") }
                        TextButton(modifier = Modifier.heightIn(min = 48.dp),
                            onClick = { change { list -> list.filterNot { it.id == rule.id } } }) { Text("Xóa") }
                    }
                }
            }
        }
        OutlinedTextField(author, { author = it.take(120) }, label = { Text("Tên người đăng cần ẩn") }, modifier = Modifier.fillMaxWidth())
        Button(enabled = author.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp), onClick = {
            change { it + FilterRule(name = author, conditions = listOf(FilterCondition("username", value = author))) }
        }) { Text("Thêm quy tắc ẩn") }
        if (!advanced) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (advanced) "Ẩn JSON nâng cao" else "JSON nâng cao")
        }
        if (advanced) {
            Text("JSON nâng cao: scopes posts/threads/custom; action hide/delete/highlight; join all/any; conditions và customUrls.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(text, { text = it.take(1_000_000) }, label = { Text("Danh sách quy tắc JSON") }, minLines = 8, modifier = Modifier.fillMaxWidth())
            Button(onClick = { change { FilterRepository.decode(text) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Kiểm tra và lưu quy tắc") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
