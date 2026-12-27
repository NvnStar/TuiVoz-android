package vn.tuivoz.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.screens.ReaderBottomSheet
import java.net.URI

private val LocalInspectLink = compositionLocalOf<(String) -> Unit> { {} }

// A split-pane Back preview can be passive inside an otherwise active entry.
@Composable
internal fun linkInspector(): (String) -> Unit = if (LocalEntryActive.current) LocalInspectLink.current else ({})

private class LinkInspection(private val repository: TuiVozRepository) {
    var destination by mutableStateOf<URI?>(null)
    var active = false

    fun inspect(value: String) {
        if (!active || repository.api.retired || destination != null) return
        val url = BBCodeRenderer.safeExternalUrl(value) ?: return
        destination = URI(url).takeIf { !it.rawAuthority.endsWith(':') && (it.port == -1 || it.port in 1..65535) }
    }

    fun owns(uri: URI) = active && !repository.api.retired && destination === uri
}

@Composable
internal fun ExternalLinkHost(
    repository: TuiVozRepository = endpointRepository(),
    owner: Any? = null,
    content: @Composable () -> Unit
) {
    val active = LocalEntryActive.current
    // Change the callback's lifetime without re-keying the reader or its saved state.
    val inspection = remember(repository, owner, active) { LinkInspection(repository) }
    DisposableEffect(inspection) {
        inspection.active = active
        onDispose {
            inspection.active = false
            inspection.destination = null
        }
    }
    CompositionLocalProvider(LocalInspectLink provides remember(inspection) { inspection::inspect }) { content() }
    val uri = inspection.destination ?: return
    val context = LocalContext.current
    val url = uri.toString()
    fun dismiss() { if (inspection.destination === uri) inspection.destination = null }
    fun feedback(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    ReaderBottomSheet("Liên kết bên ngoài", onDismiss = ::dismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(uri.host, style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr))
            Text(url, Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
            Text("Khi mở, trang web có thể thấy địa chỉ IP của bạn.", Modifier.padding(vertical = 8.dp))
        }
        ActionMenuItem(Icons.Default.ContentCopy, "Sao chép liên kết") {
            if (!inspection.owns(uri)) return@ActionMenuItem
            try {
                val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
                clipboard.setPrimaryClip(ClipData.newPlainText("Liên kết", url))
                dismiss()
                feedback("Đã sao chép liên kết")
            } catch (_: Exception) { feedback("Không thể sao chép liên kết.") }
        }
        ActionMenuItem(Icons.Default.Link, "Mở bằng…") {
            if (!inspection.owns(uri)) return@ActionMenuItem
            try {
                val view = Intent(Intent.ACTION_VIEW, url.toUri())
                context.startActivity(Intent.createChooser(view, null))
                dismiss()
            } catch (_: Exception) { feedback("Không thể mở liên kết. Hãy kiểm tra ứng dụng có sẵn.") }
        }
        ActionMenuItem(Icons.Default.Close, "Hủy", onClick = ::dismiss)
    }
}
