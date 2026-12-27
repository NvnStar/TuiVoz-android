/** Server-backed account switcher and native personal destinations. */
package vn.tuivoz.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import vn.tuivoz.app.ui.components.ActionRow
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.SessionStatus
import vn.tuivoz.app.data.preferences.AnonymousIdentity
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.ui.components.AvatarImage
import vn.tuivoz.app.ui.components.ImageDisplayOptions
import vn.tuivoz.app.ui.components.SignInFeedback
import vn.tuivoz.app.ui.components.LoadingSkeleton
import vn.tuivoz.app.ui.components.RetainedProgress
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.endpointSessions

@Composable
fun AccountScreen(onSettings: () -> Unit = {}, onProfile: (Long) -> Unit = {}, onLogin: () -> Unit = {}, authRevision: Int = 0, authBusy: Boolean = false, authMessage: String? = null, onRecovery: (() -> Unit)? = null, onFilters: () -> Unit = {}, onBookmarks: () -> Unit = {}, onWatched: () -> Unit = {}, onAccountChanged: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val repository = endpointRepository()
    val sessions = endpointSessions(repository)
    val stored by app.preferences.backup.collectAsState(initial = null)
    val backup = stored ?: PrivateBackup()
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<SessionStatus?>(null) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    suspend fun perform(operation: () -> SessionStatus) {
        busy = true
        error = null
        try {
            val previous = status
            status = withContext(Dispatchers.IO) { operation() }.also { session ->
                check(!session.loggedIn || session.me?.userId?.let { it > 0 } == true)
            }
            if (previous != null && previous.me?.userId != status?.me?.userId) onAccountChanged()
        }
        catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Không cập nhật được tài khoản."
        } finally { busy = false }
    }
    LaunchedEffect(sessions, authRevision, refresh) { perform { sessions.current() } }
    val initialLoading = busy && status == null
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Máy chủ API: ${repository.origin.value}", style = MaterialTheme.typography.bodySmall)
        if (!repository.origin.isHttps) GuestEndpointNotice(repository.origin)
        if (initialLoading) LoadingSkeleton(SkeletonKind.Identity)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        status?.let { session ->
            if (!session.verified) Text("Không thể xác minh tài khoản lúc này. Hãy thử lại; thông tin đăng nhập vẫn được giữ.", color = MaterialTheme.colorScheme.error)
            else Text(if (session.loggedIn) "Tài khoản đã xác minh" else "Khách đã xác minh", style = MaterialTheme.typography.labelLarge)
            val me = session.me
            val displayName = me?.let { AnonymousIdentity.displayName(backup.settings.anonMode, it.username, backup.settings.anonName) }.orEmpty()
            val avatar = if (backup.settings.anonMode == "mimic") AnonymousIdentity.safeAvatarUrl(backup.settings.anonAvatar) else null
            val image = avatar?.let { ImageDisplayOptions.source(it, repository.origin, stored?.settings?.proxyImages) }
            if (session.loggedIn && image != null) AvatarImage(image, backup.settings.staticAvatars, Modifier.size(48.dp).clip(CircleShape))
            Text(if (session.loggedIn) displayName else "Chưa đăng nhập", style = MaterialTheme.typography.titleLarge)
            if (!session.loggedIn) Text("Xác nhận trên voz.vn rồi chọn mở lại TuiVoz.")
            session.me?.takeIf { session.loggedIn && session.verified && it.userId > 0 }?.let { me -> TextButton(onClick = { onProfile(me.userId) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hồ sơ") } }
            Button(enabled = session.verified && repository.origin.isHttps && !busy && !authBusy && session.accounts.size < 8, onClick = onLogin, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (session.loggedIn) "Thêm tài khoản" else "Đăng nhập với voz.vn")
            }
        }
        SignInFeedback(authMessage, onRecovery.takeUnless { authBusy })
        Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
            Column {
                AccountDestination("Cài đặt", Icons.Default.Settings, onSettings)
                HorizontalDivider()
                AccountDestination("Bộ lọc", Icons.Default.FilterList, onFilters)
                HorizontalDivider()
                AccountDestination("Đã lưu", Icons.Default.Bookmark, onBookmarks, enabled = status?.loggedIn == true && status?.verified == true)
                HorizontalDivider()
                AccountDestination("Đang theo dõi", Icons.Default.Star, onWatched, enabled = status?.loggedIn == true && status?.verified == true)
            }
        }
        TextButton(onClick = { refresh++ }, enabled = !busy && !authBusy) { Text(if (error == null) "Tải lại tài khoản" else "Thử lại") }
        status?.takeIf { it.accounts.isNotEmpty() }?.let { session ->
            val me = session.me
            Text("Tài khoản đã thêm", style = MaterialTheme.typography.titleMedium)
            session.accounts.forEach { account ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (account.userId == me?.userId) Text("Đang dùng", Modifier.weight(1f))
                    else TextButton(enabled = session.verified && !busy && !authBusy, onClick = { scope.launch { perform { sessions.switchAccount(account.userId) } } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(account.username) }
                    TextButton(enabled = session.verified && !busy && !authBusy, onClick = { scope.launch { perform { sessions.logout(account.userId) } } }) {
                        Text("Đăng xuất", color = if (!busy && !authBusy) MaterialTheme.colorScheme.error else LocalContentColor.current)
                    }
                }
            }
            TextButton(enabled = session.verified && !busy && !authBusy, onClick = { scope.launch { perform { sessions.logout() } } }) {
                Text("Đăng xuất tất cả", color = if (!busy && !authBusy) MaterialTheme.colorScheme.error else LocalContentColor.current)
            }
        }
    }
    RetainedProgress(!initialLoading && status != null && (busy || authBusy), Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun AccountDestination(label: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true) {
    ActionRow(icon, label, onClick, enabled = enabled, showChevron = true, wrapLabel = true)
}
