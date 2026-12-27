package vn.tuivoz.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.screens.ReaderBottomSheet
import java.net.URI

private val LocalLinks = compositionLocalOf<LinkInspection?> { null }

// A split-pane Back preview can be passive inside an otherwise active entry.
@Composable
internal fun linkInspector(): (String) -> Unit {
    val links = LocalLinks.current.takeIf { LocalEntryActive.current }
    return remember(links) { { links?.inspect(it) } }
}

@Composable
internal fun externalLinkOpener(): (String) -> Unit {
    val links = LocalLinks.current.takeIf { LocalEntryActive.current }
    val context = LocalContext.current
    return remember(links, context) { { links?.open(context, it) } }
}

// Observe only link hits. Leave short taps to the existing clickable and drags to the list.
internal fun Modifier.inspectOnHold(inspect: (String) -> Unit, urlAt: (Offset) -> String?) =
    pointerInput(inspect, urlAt) {
        awaitEachGesture {
            // Text links and buttons consume down during Main. Start timing after that pass.
            val down = awaitFirstDown(requireUnconsumed = false)
            val url = urlAt(down.position) ?: return@awaitEachGesture
            awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            inspect(url)
            // Consume release before the child link can turn it into a click.
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }

@Composable
internal fun LinkButton(url: String?, content: @Composable () -> Unit) {
    val open = postLinkHandler()
    val inspect = linkInspector()
    TextButton(
        onClick = { url?.let(open) }, enabled = url != null,
        modifier = if (url == null) Modifier else Modifier.heightIn(min = 48.dp)
            .inspectOnHold(inspect) { url }
            .semantics { onLongClick("Xem liên kết") { inspect(url); true } }
    ) { content() }
}

private class LinkInspection(private val repository: TuiVozRepository) {
    var destination by mutableStateOf<URI?>(null)
    var active = false

    private fun validated(value: String): URI? {
        if (!active || repository.api.retired || destination != null) return null
        val url = BBCodeRenderer.safeExternalUrl(value) ?: return null
        return URI(url).takeIf { !it.rawAuthority.endsWith(':') && (it.port == -1 || it.port in 1..65535) }
    }

    fun inspect(value: String) {
        destination = validated(value) ?: return
    }

    fun open(context: Context, value: String) {
        val uri = validated(value) ?: return
        try {
            CustomTabsIntent.Builder().build().launchUrl(context, uri.toString().toUri())
        } catch (_: Exception) {
            Toast.makeText(context, "Không thể mở liên kết.", Toast.LENGTH_SHORT).show()
        }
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
    CompositionLocalProvider(LocalLinks provides inspection) { content() }
    val uri = inspection.destination ?: return
    val focus = LocalFocusManager.current
    LaunchedEffect(uri) { focus.clearFocus() }
    val context = LocalContext.current
    val url = uri.toString()
    fun dismiss() { if (inspection.destination === uri) inspection.destination = null }
    fun feedback(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    ReaderBottomSheet("Liên kết bên ngoài", onDismiss = ::dismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(uri.host, style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr))
            Text(url, Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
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
        ActionMenuItem(Icons.AutoMirrored.Filled.OpenInNew, "Mở") {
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
