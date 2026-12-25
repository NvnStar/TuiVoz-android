/** Native smilie and private sticker album picker with the existing Imgur relay. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.data.stickers.*

@Composable fun StickerPicker(onInsert: ((String) -> Unit)? = null) {
    val manage = onInsert == null
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val repository = endpointRepository()
    val stored by app.preferences.backup.collectAsState(initial = null)
    val backup = stored ?: PrivateBackup()
    val proxy = stored?.settings?.proxyImages
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(if (manage) "albums" else "smilies") }
    var smilies by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var albumUrl by remember { mutableStateOf("") }
    var albumName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<StickerAlbum?>(null) }
    fun loadSmilies() { if (smilies.isNotEmpty()) return; scope.launch {
        busy = true
        try {
            smilies = repository.smilies().toList().distinctBy { it.second }
            if (smilies.isEmpty()) error = "Máy chủ không cung cấp ký hiệu."
        } catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
        finally { busy = false }
    } }
    val openPicker = {
        open = true; error = null
        if (manage) tab = "albums" else if (tab == "smilies") loadSmilies()
    }
    if (manage) {
        ActionRow(Icons.Default.EmojiEmotions, "Quản lý sticker", onClick = openPicker,
            supporting = "Album và sticker gần đây", wrapLabel = true)
    } else {
        OutlinedButton(onClick = openPicker) { Text("Emoji và sticker") }
    }
    if (open) AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("Emoji và sticker", Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("smilies" to "Emoji", "recent" to "Gần đây", "albums" to "Album").forEach { (key, label) ->
                        if (!manage || key != "smilies") FilterChip(tab == key, { tab = key; error = null; if (key == "smilies") loadSmilies() }, enabled = !busy, label = { Text(label) })
                    }
                }
                if (tab == "albums") {
                    OutlinedTextField(albumName, { albumName = it.take(60) }, enabled = !busy, label = { Text("Tên album") })
                    OutlinedTextField(albumUrl, { albumUrl = it.take(500) }, enabled = !busy, label = { Text("Liên kết album Imgur") })
                    Button(enabled = !busy && albumName.isNotBlank(), onClick = {
                        val id = extractImgurAlbumId(albumUrl)
                        if (id == null) { error = "Nhập liên kết https://imgur.com/a/… hợp lệ."; return@Button }
                        busy = true; error = null
                        scope.launch {
                            try {
                                val album = withContext(Dispatchers.IO) { StickerRepository.imgurAlbum(id, albumName, repository.imgurAlbum(id)) }
                                app.preferences.update { value -> value.copy(stickers = value.stickers.withAlbum(album)) }
                                tab = "album:$id"; albumUrl = ""; albumName = ""; error = "Đã thêm ${album.images.size} ảnh."
                            } catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
                            finally { busy = false }
                        }
                    }) { Text(if (busy) "Đang tải…" else "Nhập album") }
                }
                val selected = backup.stickers.albums.firstOrNull { tab == "album:${it.id}" }
                if (selected != null) Text("${selected.name} · ${selected.images.size} ảnh")
                val images = when {
                    tab == "smilies" -> emptyList()
                    tab == "recent" -> backup.stickers.recent
                    tab == "albums" -> emptyList()
                    tab.startsWith("album:") -> selected?.images.orEmpty()
                    else -> emptyList()
                }
                if (tab == "albums") backup.stickers.albums.forEach { album ->
                    Row {
                        TextButton(enabled = !busy, modifier = Modifier.weight(1f), onClick = { tab = "album:${album.id}"; error = null }) { Text(album.name) }
                        if (manage) TextButton(enabled = !busy, onClick = { removing = album }) { Text("Xóa") }
                    }
                }
                if (tab == "smilies") LazyVerticalGrid(GridCells.Adaptive(72.dp), Modifier.heightIn(max = 320.dp)) {
                    items(smilies) { (code, url) -> TextButton(enabled = !busy, onClick = { onInsert?.invoke(code); open = false }) {
                        AsyncImage(rememberScopedImageRequest(ImageDisplayOptions.source(url, repository.origin, proxy), "smiley"),
                            code, Modifier.size(40.dp))
                    } }
                } else if (images.isNotEmpty()) LazyVerticalGrid(GridCells.Adaptive(80.dp), Modifier.heightIn(max = 320.dp)) {
                    items(images) { url -> TextButton(enabled = !busy && !manage, onClick = {
                        onInsert?.invoke("[IMG size=\"80x80\"]$url[/IMG]")
                        scope.launch {
                            try { app.preferences.update { it.copy(stickers = it.stickers.withRecent(url)) } }
                            catch (e: Exception) {
                                if (e is CancellationException) throw e
                                android.widget.Toast.makeText(app, "Không lưu được sticker gần đây.", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        open = false
                    }) { AsyncImage(rememberScopedImageRequest(ImageDisplayOptions.source(url, repository.origin, proxy), "sticker"),
                        "Sticker", Modifier.size(64.dp)) } }
                } else if (tab != "albums") Text("Chưa có sticker trong mục này.")
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = if (it.startsWith("Đã thêm")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("Đóng") } }
    )
    removing?.let { album ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Xóa album ${album.name}?") },
            text = { Text("Chỉ xóa album trên thiết bị. Ảnh gần đây vẫn được giữ.") },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Hủy") } },
            confirmButton = { TextButton(onClick = {
                removing = null
                scope.launch {
                    try {
                        app.preferences.update { value ->
                            value.copy(stickers = value.stickers.copy(albums = value.stickers.albums.filterNot { it.id == album.id }))
                        }
                    } catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
                }
            }) { Text("Xóa album") } })
    }
}

fun extractImgurAlbumId(value: String): String? = runCatching {
    val uri = java.net.URI(value.trim())
    if (uri.scheme != "https" || uri.host !in setOf("imgur.com", "www.imgur.com") || uri.userInfo != null) return null
    if (uri.port != -1 || !uri.path.startsWith("/a/")) return null
    val path = uri.path.removePrefix("/a/").removeSuffix("/")
    if ('/' in path) return null
    val id = path.substringAfterLast('-')
    id.takeIf { it.matches(Regex("[A-Za-z0-9]{1,32}")) }
}.getOrNull()
