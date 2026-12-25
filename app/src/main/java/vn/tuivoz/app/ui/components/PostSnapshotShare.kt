/** Captures native post content to a private PNG and shares it through Android. */
package vn.tuivoz.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumPalette

@Composable
internal fun MemberAuthorLabel(
    name: String, avatar: String?, userId: Long?, modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleSmall
) {
    val id = userId?.takeIf { it > 0 }
    val openMember = LocalOpenMember.current
    if (id == null) {
        Box(modifier) { MemberLabel(name, avatar, style) }
        return
    }
    val label = name.ifBlank { "Thành viên" }
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(role = Role.Button, onClickLabel = "Mở hồ sơ $label") { openMember(id) },
        contentAlignment = Alignment.CenterStart) {
        MemberLabel(name, avatar, style)
    }
}

@Composable
internal fun PostAuthorBody(
    author: String, avatar: String?, message: String, gutter: Dp, modifier: Modifier = Modifier,
    authorId: Long? = null
) {
    val palette = LocalForumPalette.current
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().background(palette.quote).padding(horizontal = gutter, vertical = 6.dp)) {
            MemberAuthorLabel(author, avatar, authorId)
        }
        HorizontalDivider(color = palette.divider)
        Box(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)) { PostContent(message) }
    }
}

internal data class ShareLinkTarget(val label: String, val url: String)

internal fun postShareTargets(permalink: String, postId: Long): List<ShareLinkTarget> = listOf(
    ShareLinkTarget("TuiVoz · ${permalink.toUri().host ?: "liên kết máy chủ"}", permalink),
    ShareLinkTarget("Voz · voz.vn", "https://voz.vn/posts/$postId/")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PostShareSheet(
    postId: Long,
    targets: List<ShareLinkTarget>,
    selectedUrl: String,
    onSelect: (String) -> Unit,
    snapshotEnabled: Boolean,
    busy: Boolean,
    onCopy: (String) -> Unit,
    onSend: (String) -> Unit,
    onSnapshot: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val wide = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { 600.dp.roundToPx() }
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            ActionSheetContainer("Chia sẻ bài viết", subtitle = "Chọn đích liên kết") {
                targets.forEachIndexed { index, target ->
                    ActionRow(
                        icon = Icons.Default.Link,
                        label = target.label,
                        selected = target.url == selectedUrl,
                        onClick = { onSelect(target.url) }
                    )
                    if (index != targets.lastIndex) ActionDivider()
                }
                ActionGroupHeading("Thao tác")
                ActionRow(Icons.Default.ContentCopy, "Sao chép liên kết", enabled = !busy,
                    onClick = { onCopy(selectedUrl) })
                ActionRow(Icons.Default.Share, "Chia sẻ…", enabled = !busy,
                    onClick = { onSend(selectedUrl) })
                if (snapshotEnabled) {
                    ActionRow(Icons.Default.Image,
                        if (busy) "Đang tạo ảnh…" else "Chia sẻ dưới dạng ảnh",
                        enabled = !busy, onClick = { onSnapshot(selectedUrl) })
                }
            }
        }
    }
    if (wide) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                Modifier.padding(24.dp).fillMaxWidth().heightIn(max = 560.dp),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface
            ) { content() }
        }
    } else {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state,
            containerColor = MaterialTheme.colorScheme.surface) { content() }
    }
}

/**
 * Wraps arbitrary post content for PNG snapshots and the share/copy-link sheet.
 * [content] receives the snapshot modifier and an action that opens the share sheet.
 */
@Composable fun PostSnapshotShare(
    postId: Long, permalink: String, gutter: Dp = 0.dp,
    content: @Composable (snapshotModifier: Modifier, share: () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    val snapshotEnabled = LocalDisplayPreferences.current.postScreenshot
    val targets = remember(permalink, postId) { postShareTargets(permalink, postId) }
    var selectedUrl by remember(postId) { mutableStateOf(targets.first().url) }
    var sheetOpen by remember(postId) { mutableStateOf(false) }
    var busy by remember(postId) { mutableStateOf(false) }
    var error by remember(postId) { mutableStateOf<String?>(null) }
    fun snapshot(link: String) {
        busy = true; error = null
        scope.launch {
            try {
                val bitmap = layer.toImageBitmap().asAndroidBitmap()
                val uri = withContext(Dispatchers.IO) { writePostSnapshot(context, postId, bitmap) }
                context.startActivity(Intent.createChooser(createPostSnapshotIntent(uri, link), "Chia sẻ ảnh bài viết"))
                sheetOpen = false
            } catch (e: Exception) {
                error = e.message ?: "Không tạo được ảnh bài viết."
            } finally { busy = false }
        }
    }
    fun copy(link: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) {
            Toast.makeText(context, "Thiết bị không có bộ nhớ tạm.", Toast.LENGTH_SHORT).show()
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("Liên kết bài viết", link))
            Toast.makeText(context, "Đã sao chép liên kết", Toast.LENGTH_SHORT).show()
            sheetOpen = false
        }
    }
    fun send(link: String) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        context.startActivity(Intent.createChooser(intent, "Chia sẻ bài viết"))
        sheetOpen = false
    }
    val capture = Modifier.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }
    content(capture) { sheetOpen = true }
    if (sheetOpen) {
        PostShareSheet(
            postId = postId,
            targets = targets,
            selectedUrl = selectedUrl,
            onSelect = { selectedUrl = it },
            snapshotEnabled = snapshotEnabled,
            busy = busy,
            onCopy = ::copy,
            onSend = ::send,
            onSnapshot = ::snapshot,
            onDismiss = { sheetOpen = false }
        )
    }
    error?.let { Text(it, Modifier.padding(horizontal = gutter), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

/** Backward-compatible wrapper for inbox/profile and existing snapshot callers. */
@Composable fun PostSnapshotShare(
    postId: Long, author: String, message: String, permalink: String, avatar: String? = null,
    gutter: Dp = 0.dp, authorId: Long? = null,
    actions: @Composable (@Composable () -> Unit) -> Unit = { share -> share() }
) {
    PostSnapshotShare(postId, permalink, gutter) { snapshotModifier, openShare ->
        PostAuthorBody(author, avatar, message, gutter, snapshotModifier, authorId = authorId)
        Column(Modifier.fillMaxWidth().padding(horizontal = gutter)) {
            actions {
                TextButton(enabled = true, contentPadding = PaddingValues(horizontal = 6.dp),
                    onClick = openShare, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Share, contentDescription = null, Modifier.sizeIn(minWidth = 18.dp, minHeight = 18.dp))
                    Text("Chia sẻ")
                }
            }
        }
    }
}

internal fun createPostSnapshotIntent(uri: Uri, permalink: String): Intent = Intent(Intent.ACTION_SEND).apply {
    type = "image/png"
    putExtra(Intent.EXTRA_STREAM, uri)
    putExtra(Intent.EXTRA_TEXT, permalink)
    clipData = ClipData.newRawUri("Ảnh bài viết", uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun writePostSnapshot(context: Context, postId: Long, bitmap: Bitmap): Uri {
    require(postId > 0 && bitmap.width > 0 && bitmap.height > 0) { "Nội dung bài viết chưa sẵn sàng." }
    val directory = File(context.cacheDir, "shared-posts").apply { mkdirs() }
    directory.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 24 * 60 * 60 * 1000L }?.forEach(File::delete)
    val file = File(directory, "post-$postId-${System.currentTimeMillis()}.png")
    FileOutputStream(file).use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Không ghi được ảnh bài viết." } }
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
