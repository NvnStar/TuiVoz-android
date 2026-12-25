/** Native persisted display preferences and validated document backup controls. */
package vn.tuivoz.app.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clipToBounds
import vn.tuivoz.app.ui.navigation.BackPreview
import vn.tuivoz.app.ui.navigation.BackLayers
import vn.tuivoz.app.ui.navigation.inactiveLayer
import vn.tuivoz.app.ui.navigation.rememberBackPreview
import vn.tuivoz.app.ui.theme.ForumMotion
import vn.tuivoz.app.ui.theme.LocalForumMotion
import vn.tuivoz.app.ui.theme.glyphSpring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.LocalReadingHistory
import vn.tuivoz.app.ui.LocalEntryIsCurrent
import vn.tuivoz.app.ui.components.ActionDivider
import vn.tuivoz.app.ui.components.ActionRow
import vn.tuivoz.app.ui.components.StickerPicker
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.theme.forumProseStyle
import vn.tuivoz.app.ui.theme.rememberForumMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.LocalEndpointServices
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.preferences.*

private enum class Category(val label: String, val summary: String, val icon: ImageVector) {
    Display("Hiển thị", "Giao diện, màu sắc, thanh công cụ và chuyển động", Icons.Default.Palette),
    Type("Kiểu và cỡ chữ", "Phông chữ, cỡ chữ giao diện và bài viết", Icons.Default.FormatSize),
    Browsing("Duyệt diễn đàn", "Cuộn trang, hiển thị số và thông tin thành viên", Icons.Default.Forum),
    Data("Dữ liệu và hình ảnh", "Tiết kiệm dữ liệu, ảnh và bộ nhớ đệm", Icons.Default.Storage),
    Privacy("Quyền riêng tư", "Danh tính trên máy và hoạt động đọc", Icons.Default.Person),
    Backup("Sao lưu", "Xuất hoặc nhập tệp JSON", Icons.Default.Backup),
    Server("Máy chủ API", "Kiểm tra hoặc đổi máy chủ", Icons.Default.Dns)
}

@Composable fun SettingsScreen(onUp: (() -> Unit)? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as TuiVozApplication
    val store = app.preferences
    val observedBackup by store.backup.collectAsState(initial = null)
    val backup = observedBackup ?: PrivateBackup()
    val systemDark = isSystemInDarkTheme()
    val motion = rememberForumMotion(observedBackup?.settings?.motion)
    val scope = rememberCoroutineScope()
    val indexScroll = rememberScrollState()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val notices = remember { mutableStateMapOf<Category, SettingsNotice>() }
    var cacheStats by remember { mutableStateOf<vn.tuivoz.app.data.cache.ReadCacheRepository.Stats?>(null) }
    var cacheClearing by remember { mutableStateOf(false) }
    var cacheRefresh by remember { mutableIntStateOf(0) }
    val endpoint = LocalEndpointServices.current
    LaunchedEffect(endpoint?.origin?.namespace, cacheRefresh) {
        cacheStats = withContext(Dispatchers.IO) {
            val origin = endpoint?.origin?.namespace ?: app.defaultOrigin.namespace
            app.readCacheOrNull()?.stats(origin)
        }
    }
    val active = LocalEntryActive.current
    val categories = Category.entries.filter { it != Category.Server || endpoint != null }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val category = categories.find { it.name == selected }
    var returning by remember { mutableStateOf<Category?>(null) }
    var avatarDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var address by rememberSaveable(endpoint?.origin) { mutableStateOf<String?>(null) }

    var previewCommitted by remember { mutableStateOf(false) }
    fun navigate(target: Category?) {
        previewCommitted = false
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        returning = if (target == null) category else null
        selected = target?.name
    }
    fun backToIndex() {
        val state = app.endpoint.value
        when {
            state.committing -> Unit
            state.checking -> app.cancelEndpointCheck()
            else -> navigate(null)
        }
    }
    val server by app.endpoint.collectAsState()
    val preview = rememberBackPreview(endpoint to category, LocalEntryIsCurrent.current && category != null,
        eligible = !server.checking && !server.committing) { previewed ->
        backToIndex()
        previewCommitted = previewed
    }
    fun run(section: Category, operation: suspend () -> Unit) { scope.launch {
        try { operation(); notices[section] = SettingsNotice("Đã lưu", false) }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            notices[section] = SettingsNotice(e.message ?: "Không lưu được dữ liệu.", true)
        }
    } }
    fun update(section: Category, change: (DisplayPreferences) -> DisplayPreferences) =
        run(section) { store.update { it.copy(settings = change(it.settings)) } }
    @Composable fun SectionNotice(section: Category) {
        notices[section]?.let { current ->
            Text(current.message, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                color = if (current.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run(Category.Backup) { withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(PreferencesCodec.encode(backup)) } } }
    }
    var importing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            notices.remove(Category.Backup)
            try {
                val saved = withContext(Dispatchers.IO) {
                    val data = requireNotNull(context.contentResolver.openInputStream(uri)).use(BackupDocument::read)
                    store.update { current -> data(current) }
                    store.backup.first()
                }
                result = "Đã nhập ${saved.stickers.albums.size} album và ${saved.filters.size} bộ lọc."
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                result = "Không thể nhập. " + (e.message?.takeIf { it.startsWith("Tệp") } ?: "Kiểm tra định dạng JSON và dữ liệu sao lưu.")
                notices[Category.Backup] = SettingsNotice(requireNotNull(result), true)
            } finally { importing = false }
        }
    }
    result?.let { message ->
        AlertDialog(onDismissRequest = { result = null }, title = { Text("Nhập JSON") }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { result = null }) { Text("Đóng") } })
    }
    @Composable fun Index(passive: Boolean) {
            Column(Modifier.fillMaxSize().verticalScroll(indexScroll)) {
                categories.forEach { item ->
                    val returnFocus = remember(item) { FocusRequester() }
                    val failure = notices[item]?.takeIf { it.error }
                    val restore = returning == item
                    ActionRow(item.icon, item.label, onClick = { navigate(item) },
                        modifier = Modifier.focusRequester(returnFocus),
                        supporting = failure?.message ?: item.summary, showChevron = true, wrapLabel = true)
                    if (restore && active && !passive) LaunchedEffect(item) {
                        withFrameNanos { }
                        returnFocus.requestFocus()
                        returning = null
                    }
                    if (item == Category.Browsing) ActionDivider()
                    if (item == Category.Data) {
                        StickerPicker()
                        ActionDivider()
                    }
                }
            }
    }
    SettingsPages(category, preview, previewCommitted) { page, passive ->
      Column(Modifier.fillMaxSize().semantics {
        if (active && !passive && page != null) paneTitle = page.label
      }) {
        ForumTopBar(title = page?.label ?: "Cài đặt", onUp = if (page == null) onUp else ::backToIndex)
        if (page == null) {
            Index(passive)
            return@Column
        }
        val category = page
        // The default form can be shorter and clamp a restored offset before DataStore emits.
        val detailScroll = rememberScrollState()
        if (observedBackup != null) {
            Column(Modifier.fillMaxSize().imePadding().padding(16.dp).verticalScroll(detailScroll),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (category) {
                    Category.Display -> {
                        val appearance = backup.settings.appearance
                        val savedColor = backup.settings.color
                        val materialYouSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        val catppuccinAvailable = appearance == "dark" || appearance == "amoled" ||
                            (appearance == "system" && systemDark)
                        PreferenceChoices("Giao diện", appearance,
                            listOf("system" to "Hệ thống", "light" to "Sáng", "dark" to "Tối", "amoled" to "Tối AMOLED")) { value ->
                            update(category) {
                                it.copy(appearance = value,
                                    color = if (value == "light" && it.color == "catppuccin_mocha") "voz" else it.color)
                            }
                        }
                        val colorChoices = buildList {
                            add("voz" to "Voz-style")
                            if (materialYouSupported) add("material_you" to "Material You")
                            if (catppuccinAvailable) add("catppuccin_mocha" to "Catppuccin Mocha")
                        }
                        val effectiveColor = when {
                            savedColor == "material_you" && !materialYouSupported -> "voz"
                            savedColor == "catppuccin_mocha" && !catppuccinAvailable -> "voz"
                            else -> savedColor
                        }
                        PreferenceChoices("Màu sắc", effectiveColor, colorChoices) { value ->
                            update(category) { it.copy(color = value) }
                        }
                        val colorHelp = buildList {
                            if (!catppuccinAvailable) add("Catppuccin Mocha chỉ khả dụng khi giao diện đang ở chế độ tối.")
                            if (savedColor == "material_you" && !materialYouSupported) {
                                add("Material You cần Android 12 trở lên; đang dùng Voz-style.")
                            } else if (savedColor == "material_you" && materialYouSupported) {
                                add("Material You lấy màu nhấn từ hình nền.")
                            }
                        }
                        if (colorHelp.isNotEmpty()) {
                            Text(colorHelp.joinToString(" "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SettingsHeading("Thanh công cụ")
                        PreferenceToggle("Ẩn thanh trạng thái", backup.settings.hideStatusBar,
                            "Ẩn đồng hồ, sóng và pin. Vuốt từ mép trên để xem tạm thời.") { value -> update(category) { it.copy(hideStatusBar = value) } }
                        PreferenceToggle("Tự ẩn thanh tiêu đề khi cuộn", backup.settings.autoHideTopBar,
                            "Cuộn xuống để ẩn thanh tiêu đề, thanh phân trang và thanh điều hướng dưới cùng. Cuộn lên để hiện lại.") { value -> update(category) { it.copy(autoHideTopBar = value) } }
                        val savedMotion = backup.settings.motion
                        PreferenceChoices("Chuyển động", savedMotion,
                            listOf("standard" to "Mặc định", "minimal" to "Tối giản", "off" to "Tắt")) { value ->
                            update(category) { it.copy(motion = value) }
                        }
                        Text(when (savedMotion) {
                            "minimal" -> "Khi chuyển trang, chỉ dùng hiệu ứng mờ nhẹ."
                            "off" -> "Chuyển trang ngay lập tức. Một số nút và trình đơn vẫn có hiệu ứng riêng."
                            else -> "Trang mới trượt vào, biểu tượng phản hồi khi chạm. Trên màn hình và thiết bị hỗ trợ, vuốt từ cạnh để xem trước khi quay lại."
                        }, style = MaterialTheme.typography.bodySmall)
                        if (observedBackup != null && savedMotion != "off" && !motion.enabled) {
                            Text("Hệ thống đang tắt hiệu ứng chuyển động.",
                            style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Category.Type -> {
                        PreferenceChoices("Phông chữ", backup.settings.font, listOf("system" to "Hệ thống", "serif" to "Serif", "monospace" to "Đơn cách")) { value -> update(category) { it.copy(font = value) } }
                        Text("Cỡ chữ giao diện: ${backup.settings.uiSize}%")
                        Slider(backup.settings.uiSize.toFloat(), { value -> update(category) { it.copy(uiSize = value.toInt()) } }, valueRange = 80f..200f, steps = 23)
                        Text("Cỡ chữ bài viết: ${backup.settings.postSize}%")
                        Slider(backup.settings.postSize.toFloat(), { value -> update(category) { it.copy(postSize = value.toInt()) } }, valueRange = 80f..200f, steps = 23)
                        Surface(color = vn.tuivoz.app.ui.theme.LocalForumPalette.current.content,
                            shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Diễn đàn", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text("Tiếng Việt có dấu, đọc lâu vẫn rõ.", style = forumProseStyle())
                            }
                        }
                    }
                    Category.Browsing -> {
                        PreferenceChoices("Cuộn trang", backup.settings.infiniteScroll, listOf("on" to "Tự động", "manual" to "Tải thêm", "off" to "Phân trang")) { value -> update(category) { it.copy(infiniteScroll = value) } }
                        PreferenceChoices("Số đầy đủ", backup.settings.fullNumbers, listOf("off" to "Tắt", "thread" to "Chủ đề", "all" to "Tất cả")) { value -> update(category) { it.copy(fullNumbers = value) } }
                        SettingsHeading("Thông tin thành viên")
                        PreferenceChoices("Thành viên bị cấm", backup.settings.bannedUsers, listOf("off" to "Tắt", "smart" to "Khi xem hồ sơ", "all" to "Tất cả")) { value -> update(category) { it.copy(bannedUsers = value) } }
                        PreferenceToggle("Tên người thả cảm xúc", backup.settings.reactorNames) { value -> update(category) { it.copy(reactorNames = value) } }
                        Text("Mặc định tắt. Khi bật, ứng dụng tải người thả cảm xúc qua API v1 khi bạn mở danh sách.", style = MaterialTheme.typography.bodySmall)
                        SettingsHeading("Thông báo")
                        PreferenceToggle("Tự đánh dấu đã đọc khi mở thông báo", backup.settings.autoMarkAlertsRead,
                            "Khi mở một thông báo chưa đọc trong Hộp thư hoặc từ thông báo hiện trên màn hình, ứng dụng sẽ đánh dấu thông báo đó là đã đọc trên máy chủ."
                        ) { value -> update(category) { it.copy(autoMarkAlertsRead = value) } }
                    }
                    Category.Data -> {
                        PreferenceChoices("Tiết kiệm dữ liệu", backup.settings.dataSaving, listOf("auto" to "Tự động", "on" to "Bật", "off" to "Tắt")) { value -> update(category) { it.copy(dataSaving = value) } }
                        SettingsHeading("Hình ảnh")
                        PreferenceToggle("Ảnh qua proxy", backup.settings.proxyImages,
                            "Khi bật, máy chủ API nhận địa chỉ ảnh được yêu cầu. Khi tắt, máy chủ ảnh có thể thấy IP của bạn."
                        ) { value -> update(category) { it.copy(proxyImages = value) } }
                        PreferenceToggle("Tối ưu ảnh", backup.settings.imageOptimize) { value -> update(category) { it.copy(imageOptimize = value) } }
                        PreferenceToggle("Avatar tĩnh", backup.settings.staticAvatars) { value -> update(category) { it.copy(staticAvatars = value) } }
                        PreferenceToggle("Tải ảnh", backup.settings.imageDownload) { value -> update(category) { it.copy(imageDownload = value) } }
                        PreferenceToggle("Chia sẻ ảnh bài viết", backup.settings.postScreenshot) { value -> update(category) { it.copy(postScreenshot = value) } }
                        SettingsHeading("Bộ nhớ đệm")
                        Text(
                            "Đã lưu ${formatCacheBytes(cacheStats?.sizeBytes ?: 0L)} · ${cacheStats?.count ?: 0} mục. " +
                                "Nội dung diễn đàn/chủ đề và ảnh được lưu theo máy chủ và tài khoản; không gồm bản nháp hay hộp thư.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(
                            enabled = !cacheClearing,
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = {
                                cacheClearing = true
                                scope.launch {
                                    try {
                                        app.clearAllCaches()
                                        cacheRefresh++
                                        notices[category] = SettingsNotice("Đã xóa bộ nhớ đệm", false)
                                    } catch (e: Exception) {
                                        if (e is CancellationException) throw e
                                        notices[category] = SettingsNotice(e.message ?: "Không xóa được bộ nhớ đệm.", true)
                                    } finally { cacheClearing = false }
                                }
                            }
                        ) { Text(if (cacheClearing) "Đang xóa…" else "Xóa bộ nhớ đệm") }
                    }
                    Category.Privacy -> {
                        SettingsHeading("Danh tính trên máy")
                        Text("Ẩn danh chỉ thay đổi hiển thị trên máy; bài gửi vẫn dùng tài khoản đăng nhập.")
                        PreferenceChoices("Hiển thị danh tính", backup.settings.anonMode, listOf("off" to "Bình thường", "hide" to "Ẩn", "mimic" to "Thay tên")) { value -> update(category) { it.copy(anonMode = value) } }
                        if (backup.settings.anonMode == "mimic") {
                            OutlinedTextField(backup.settings.anonName, { value -> if (value.length <= 120) update(category) { it.copy(anonName = value) } }, label = { Text("Tên hiển thị cục bộ") })
                            OutlinedTextField(avatarDraft ?: backup.settings.anonAvatar, { value ->
                                if (value.length <= 2048) {
                                    avatarDraft = value
                                    if (value.isBlank() || AnonymousIdentity.safeAvatarUrl(value) != null) {
                                        update(category) { it.copy(anonAvatar = value.trim()) }
                                    }
                                }
                            }, label = { Text("Ảnh đại diện HTTPS (không bắt buộc)") })
                            Text("Chỉ dùng để hiển thị trên thiết bị này; tài khoản gửi bài không đổi.", style = MaterialTheme.typography.bodySmall)
                        }
                        PreferenceToggle("Ẩn trả lời khi ngụy trang", backup.settings.anonHideReply) { value -> update(category) { it.copy(anonHideReply = value) } }
                        SettingsHeading("Hoạt động đọc")
                        LocalReadingHistory.current?.let { history ->
                            key(history) {
                                val state by history.state.collectAsState(initial = null)
                                var confirmClear by remember { mutableStateOf(false) }
                                state?.let { current ->
                                    PreferenceToggle("Lưu lịch sử đọc", current.enabled,
                                        "Lưu tối đa 50 chủ đề và vị trí đọc trên máy cho tài khoản và máy chủ này. Tắt để ngừng lưu và ẩn Đọc tiếp.",
                                        history::setEnabled)
                                    TextButton(onClick = { confirmClear = true }) { Text("Xóa lịch sử đọc") }
                                }
                                if (confirmClear) AlertDialog(
                                    onDismissRequest = { confirmClear = false },
                                    title = { Text("Xóa lịch sử đọc?") },
                                    text = { Text("Xóa cả vị trí đọc đã lưu cho tài khoản này trên máy chủ hiện tại. Không thể hoàn tác.") },
                                    confirmButton = { TextButton(onClick = {
                                        history.clear()
                                        confirmClear = false
                                    }) { Text("Xóa") } },
                                    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Hủy") } }
                                )
                            }
                        }
                        PreferenceToggle("Gửi hoạt động đọc bài", backup.settings.readingSignals) { value -> update(category) { it.copy(readingSignals = value) } }
                        Text("Mặc định tắt. Khi bật và đã đăng nhập, ứng dụng gửi hoạt động mở/đọc chủ đề đến máy chủ TuiVoz đang dùng để xét nâng bậc tài khoản. Bỏ qua khi bật tiết kiệm dữ liệu.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Category.Backup -> {
                        Text("Tệp JSON không mã hóa chứa cài đặt hiển thị, chế độ ẩn danh, bộ lọc và dữ liệu sticker, kể cả sticker gần đây. " +
                            (if (backup.settings.navShortcuts.isNotEmpty()) "Tệp cũng chứa các liên kết đã lưu từ phiên bản cũ. " else "") +
                            "Không chứa máy chủ, phiên đăng nhập, bản nháp, vị trí đọc hoặc trạng thái chưa đọc. " +
                            "Cấu hình điều hướng, ghim và lịch sử đọc được lưu trên thiết bị này theo từng máy chủ và tài khoản; " +
                            "chúng không được xuất khẩu và không bị thay đổi khi nhập tệp.", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { export.launch("tuivoz-android.json") }) { Text("Xuất cài đặt, bộ lọc và sticker") }
                        Button(enabled = !importing, onClick = { import.launch(arrayOf("application/json", "text/plain")) }) { Text("Nhập và thay thế từ JSON") }
                        if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Category.Server -> endpoint?.let { EndpointSettings(app, it.origin, address) { address = it } }
                }
                SectionNotice(category)
            }
        }
      }
    }
}

@Composable
private fun SettingsPages(
    category: Category?, preview: BackPreview, previewCommitted: Boolean,
    content: @Composable (Category?, Boolean) -> Unit
) {
    // A completed predictive gesture has already moved the foreground off screen.
    val motion = if (previewCommitted) ForumMotion.Off else LocalForumMotion.current
    AnimatedContent(category, Modifier.fillMaxSize().clipToBounds(), transitionSpec = {
        val pop = targetState == null
        (motion.enter(this, pop) togetherWith motion.exit(this, pop)).apply {
            targetContentZIndex = if (pop) -1f else 1f
        }.using(null)
    }, label = "Settings category") { source ->
        val leaving = source != category
        // The outgoing slot can outlive the preview. Keep its index visible and inactive
        // until AnimatedContent displays the live index.
        val renderedPage = if (leaving && previewCommitted) null else source
        BackLayers(preview, renderedPage, null, if (leaving) Modifier.inactiveLayer() else Modifier) { page, passive ->
            content(page, passive || leaving)
        }
    }
}

@Composable
private fun EndpointSettings(app: TuiVozApplication, active: ApiOrigin, editedAddress: String?, onEdit: (String?) -> Unit) {
    val state by app.endpoint.collectAsState()
    val busy = state.checking || state.committing
    val input = editedAddress ?: active.value
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<Pair<ApiOrigin, Boolean>?>(null) }
    Text("Đang dùng: ${active.value}")
    Text("Mặc định: ${app.defaultOrigin.value}", style = MaterialTheme.typography.bodySmall)
    if (!app.defaultOrigin.isHttps) GuestEndpointNotice(app.defaultOrigin)
    Text(
        "Máy chủ bạn chọn xử lý yêu cầu đăng nhập, dữ liệu tài khoản, tin nhắn, tệp tải lên và địa chỉ ảnh qua proxy. " +
            "Kiểm tra chỉ xác nhận khả năng tương thích. Hãy dùng máy chủ bạn tin tưởng.",
        style = MaterialTheme.typography.bodySmall
    )
    EndpointAddressField(input, !busy, localError != null) {
        onEdit(it)
        localError = null
        app.clearEndpointError()
    }
    EndpointFeedback(state, localError, app::cancelEndpointCheck)
    Button(
        modifier = Modifier.heightIn(min = 48.dp),
        enabled = !busy,
        onClick = {
            localError = null
            val candidate = app.candidate(input)
            when {
                candidate == null -> localError = INVALID_ENDPOINT
                candidate != active -> confirmation = candidate to false
                else -> app.choose(candidate, useDefault = !candidate.isHttps)
            }
        }
    ) { Text("Kiểm tra và lưu") }
    TextButton(
        modifier = Modifier.heightIn(min = 48.dp),
        enabled = !busy,
        onClick = { localError = null; confirmation = app.defaultOrigin to true }
    ) { Text("Dùng mặc định") }
    confirmation?.let { (origin, reset) ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(if (reset) "Dùng máy chủ mặc định?" else "Đổi máy chủ API?") },
            text = {
                Text(if (origin == active) origin.value else
                    "${origin.value}\nBạn sẽ trở về diễn đàn ở chế độ khách. Hãy đăng nhập lại trên máy chủ này khi cần.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    if (reset) onEdit(null)
                    app.choose(origin, useDefault = reset || !origin.isHttps, offlineReset = reset)
                }) { Text("Xác nhận") }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Hủy") } }
        )
    }
}

private data class SettingsNotice(val message: String, val error: Boolean)

@Composable private fun SettingsHeading(label: String) {
    Text(label, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PreferenceChoices(
    label: String,
    selected: String,
    values: List<Pair<String, String>>,
    onSelect: (String) -> Unit
) {
    Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.testTag("choices:$label").selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { (value, name) ->
            FilterChip(selected == value, { if (selected != value) onSelect(value) }, label = { Text(name) },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                leadingIcon = {
                    Box(Modifier.size(18.dp)) {
                        val motion = LocalForumMotion.current
                        val target = if (selected == value) 1f else 0f
                        val progress = if (motion.enabled) animateFloatAsState(target,
                            if (motion.standard) glyphSpring else motion.effectSpec(), label = "Choice check") else null
                        Icon(Icons.Default.Check, null, Modifier.fillMaxSize().graphicsLayer {
                            val amount = progress?.value ?: target
                            alpha = amount.coerceIn(0f, 1f)
                            scaleX = if (motion.standard) .8f + .2f * amount else 1f
                            scaleY = scaleX
                        })
                    }
                })
        }
    }
}
@Composable private fun PreferenceToggle(label: String, checked: Boolean, help: String? = null, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = change)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label)
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onCheckedChange = null)
    }
}

private fun formatCacheBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(java.util.Locale.US, bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KB".format(java.util.Locale.US, bytes / 1024.0)
    else -> "$bytes B"
}
