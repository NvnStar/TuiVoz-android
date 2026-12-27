/** Native member profile with wall, activity, postings, about and permission-gated composition. */
package vn.tuivoz.app.ui.screens

import vn.tuivoz.app.ui.theme.PageMotionState
import vn.tuivoz.app.ui.theme.motionSelectionColor
import vn.tuivoz.app.ui.theme.pageChangeMotion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.*
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.data.preferences.NumberDisplay
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.ui.AdaptiveLayoutPolicy
import vn.tuivoz.app.ui.components.BBCodeRenderer
import vn.tuivoz.app.ui.components.FeedEmptyMessage
import vn.tuivoz.app.ui.components.FeedPageBar
import vn.tuivoz.app.ui.components.LoadingSkeleton
import androidx.compose.ui.Alignment
import vn.tuivoz.app.ui.components.RetainedProgress
import vn.tuivoz.app.ui.components.MemberAuthorLabel
import vn.tuivoz.app.ui.components.MemberLabel
import vn.tuivoz.app.ui.components.PostAuthorBody
import vn.tuivoz.app.ui.components.PostContent
import vn.tuivoz.app.ui.components.postLinkHandler
import vn.tuivoz.app.ui.components.ReadError
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.ui.components.ThreadTitle
import vn.tuivoz.app.ui.components.forumRelativeTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable internal fun bannedAuthor(repository: TuiVozRepository, mode: String, fields: Map<String, String>): Boolean {
    if (mode != "all") return false
    if (fields["is_banned"] == "true") return true
    val id = fields["user_id"]?.toLongOrNull() ?: return false
    var banned by remember { mutableStateOf(false) }
    LaunchedEffect(id, repository) {
        try { banned = withContext(Dispatchers.IO) { repository.isBanned(id) } }
        catch (e: Exception) { if (e is CancellationException) throw e }
    }
    return banned
}

@Composable internal fun profileWritesAvailable(repository: TuiVozRepository): Boolean {
    var granted by remember(repository) { mutableStateOf(false) }
    LaunchedEffect(repository) {
        try { granted = withContext(Dispatchers.IO) { repository.hasProfileWriteScope() } }
        catch (e: Exception) { if (e is CancellationException) throw e }
    }
    return granted
}

private enum class ProfileTab(val label: String) {
    WALL("Bài trên tường"),
    ACTIVITY("Hoạt động gần đây"),
    POSTINGS("Bài đã đăng"),
    ABOUT("Giới thiệu")
}

private enum class ProfilePostingsFilter(val label: String, val content: String?) {
    ALL("Tất cả nội dung", null),
    THREADS("Chủ đề đã đăng", "thread")
}

private enum class MemberSearchKind { THREAD, POST, PROFILE_POST }

private data class MemberSearchRow(
    val key: String, val kind: MemberSearchKind,
    val threadId: Long?, val postId: Long?, val profilePostId: Long?,
    val title: String, val rawMessage: String, val snippet: String,
    val author: Map<String, String>, val date: Long?, val thread: ThreadEntry?,
    val prefix: String?, val prefixId: Long?
)

private val profileSessionDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    .withLocale(Locale.forLanguageTag("vi-VN"))

private fun JsonObject.memberText(key: String): String =
    ApiPayloadReader.text(this, key).trim().takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }.orEmpty()

private fun JsonObject?.memberLong(key: String): Long? =
    this?.get(key)?.let { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content?.trim() }
        ?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

private fun formatMemberDate(epoch: Long?): String? = epoch?.takeIf { it > 0 }?.let {
    runCatching { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(profileSessionDate) }.getOrNull()
}

private fun plainPreview(message: String): String {
    val text = BBCodeRenderer.plainText(message).replace(Regex("\\s+"), " ").trim()
    return if (text.length > 240) text.take(240) + "…" else text
}

private fun parseMemberSearchRows(root: JsonObject, page: Int): List<MemberSearchRow> {
    val keys = RowKeys()
    return ApiPayloadReader.linkedRows(root, "results", "result").mapIndexedNotNull { index, row ->
        val rawType = row.memberText("type").ifBlank { row.memberText("content_type") }.lowercase()
        val contentId = ApiPayloadReader.id(row, "content_id")
        val nestedThread = row["Thread"] as? JsonObject ?: row["thread"] as? JsonObject
        val nestedProfilePost = row["ProfilePost"] as? JsonObject ?: row["profile_post"] as? JsonObject
        val firstPost = row["FirstPost"] as? JsonObject ?: row["firstPost"] as? JsonObject
        val isProfile = rawType == "profile_post" || rawType == "profile_post_comment"
        val postId = ApiPayloadReader.id(row, "post_id") ?: contentId?.takeIf { rawType == "post" }
        val threadId = ApiPayloadReader.id(row, "thread_id")
            ?: nestedThread?.let { ApiPayloadReader.id(it, "thread_id") }
            ?: contentId?.takeIf { rawType == "thread" }
        val profilePostId = if (isProfile) {
            ApiPayloadReader.id(row, "profile_post_id")
                ?: nestedProfilePost?.let { ApiPayloadReader.id(it, "profile_post_id") }
        } else null
        val kind = when {
            isProfile -> MemberSearchKind.PROFILE_POST.takeIf { profilePostId != null }
            rawType == "thread" -> MemberSearchKind.THREAD.takeIf { threadId != null }
            rawType == "post" -> MemberSearchKind.POST.takeIf { postId != null }
            rawType.isEmpty() && threadId != null && postId == null -> MemberSearchKind.THREAD
            rawType.isEmpty() -> MemberSearchKind.POST.takeIf { postId != null }
            else -> null
        } ?: return@mapIndexedNotNull null
        val author = ApiPayloadReader.filterFields(row).filterValues {
            it.isNotBlank() && !it.equals("null", ignoreCase = true)
        }
        val rawMessage = when (kind) {
            MemberSearchKind.THREAD -> firstPost?.memberText("message").orEmpty().ifBlank { row.memberText("message") }
            else -> row.memberText("message")
        }
        val titleOwner = when {
            kind == MemberSearchKind.PROFILE_POST -> null
            row.memberText("title").isNotBlank() -> row
            else -> nestedThread?.takeIf { it.memberText("title").isNotBlank() }
        }
        val title = titleOwner?.memberText("title") ?: when (kind) {
            MemberSearchKind.PROFILE_POST -> "Bài trên tường"
            MemberSearchKind.THREAD -> "Chủ đề #$threadId"
            MemberSearchKind.POST -> "Bài #$postId"
        }
        val destinationId = when (kind) {
            MemberSearchKind.THREAD -> threadId
            MemberSearchKind.POST -> postId
            MemberSearchKind.PROFILE_POST -> profilePostId
        }
        val date = ApiPayloadReader.id(row, "post_date")
            ?: ApiPayloadReader.id(row, "comment_date")
            ?: nestedThread?.let { ApiPayloadReader.id(it, "post_date") }
        val thread = if (kind == MemberSearchKind.THREAD) ApiPayloadReader.threadEntry(row, fallbackId = threadId) else null
        MemberSearchRow(keys.key(kind.name, destinationId, page, index), kind, threadId, postId, profilePostId,
            title, rawMessage, plainPreview(rawMessage), author, date, thread,
            titleOwner?.let(ApiPayloadReader::prefixLabel), titleOwner?.let(ApiPayloadReader::prefixId))
    }
}

private fun profileCustomFields(user: JsonObject?): List<Pair<String, String>> {
    fun scalar(element: JsonElement): String? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.trim().takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
    }
    return when (val fields = user?.get("custom_fields")) {
        is JsonObject -> fields.entries.mapNotNull { (key, value) -> scalar(value)?.let { key to it } }
        is JsonArray -> fields.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val label = obj.memberText("title").ifBlank { obj.memberText("name") }
            val value = scalar(obj["value"] ?: obj["field_value"] ?: return@mapNotNull null)
            if (label.isNotBlank() && value != null) label to value else null
        }
        else -> emptyList()
    }
}

@Composable fun ProfileScreen(
    repository: TuiVozRepository, id: Long, onCompose: (String, Long) -> Unit = { _, _ -> },
    accountKey: Long = 0, viewerId: Long? = null,
    onThread: (Long) -> Unit = {}, onPost: (Long) -> Unit = {}, onProfilePost: (Long) -> Unit = {}
) {
    val profileWrites = profileWritesAvailable(repository)
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val observedBackup by app.preferences.backup.collectAsState(initial = null)
    val backup = observedBackup ?: PrivateBackup()
    var tabName by rememberSaveable(accountKey, id) { mutableStateOf(ProfileTab.WALL.name) }
    val tab = ProfileTab.entries.firstOrNull { it.name == tabName } ?: ProfileTab.WALL
    var postingsFilterName by rememberSaveable(accountKey, id) { mutableStateOf(ProfilePostingsFilter.ALL.name) }
    val postingsFilter = ProfilePostingsFilter.entries.firstOrNull { it.name == postingsFilterName } ?: ProfilePostingsFilter.ALL
    var page by rememberSaveable(accountKey, id, tabName, postingsFilterName) { mutableIntStateOf(1) }
    val selectionKey = "$accountKey:$id:$tabName:$postingsFilterName"
    val tabMotion = remember(repository, accountKey, id) { PageMotionState() }
    fun choiceIndex(entry: ProfileTab, filter: ProfilePostingsFilter) =
        entry.ordinal * ProfilePostingsFilter.entries.size + filter.ordinal
    val choiceIndex = choiceIndex(tab, postingsFilter)
    val rowKey = "$selectionKey:$page"
    var refresh by remember(selectionKey) { mutableIntStateOf(0) }

    var user by remember(repository, accountKey, id) { mutableStateOf<JsonObject?>(null) }
    var userLoading by remember(repository, accountKey, id) { mutableStateOf(true) }
    var userError by remember(repository, accountKey, id) { mutableStateOf<String?>(null) }
    var banned by remember(repository, accountKey, id) { mutableStateOf(false) }
    var userRetry by remember(repository, accountKey, id) { mutableIntStateOf(0) }
    LaunchedEffect(repository, accountKey, id, userRetry) {
        userLoading = true; userError = null; banned = false
        try {
            val rawUser = withContext(Dispatchers.IO) { repository.user(id) }
            ensureActive()
            user = withContext(Dispatchers.Default) {
                ApiPayloadReader.detail(ApiPayloadReader.root(rawUser), "user") ?: error("Không tìm thấy thành viên.")
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            banned = (e as? ApiError)?.code == "this_users_profile_is_not_available"
            user = null
            tabMotion.cancel()
            userError = e.message ?: "Không tải được hồ sơ."
        } finally { userLoading = false }
    }

    var wallRows by remember(repository, rowKey) { mutableStateOf<List<FeedPost>?>(null) }
    var searchRows by remember(repository, rowKey) { mutableStateOf<List<MemberSearchRow>?>(null) }
    var lastPage by remember(repository, rowKey) { mutableStateOf<Int?>(null) }
    var loading by remember(repository, rowKey, refresh) { mutableStateOf(true) }
    var error by remember(repository, rowKey, refresh) { mutableStateOf<String?>(null) }
    var permissionDenied by remember(repository, rowKey, refresh) { mutableStateOf(false) }
    var wallDenied by remember(repository, rowKey, refresh) { mutableStateOf(false) }
    var searchId by remember(repository, selectionKey) { mutableStateOf<Long?>(null) }
    val listState = key(repository, accountKey, id, tabName, postingsFilterName, page) {
        androidx.compose.foundation.lazy.rememberLazyListState()
    }
    val pageMotion = remember(repository, accountKey, id, tabName, postingsFilterName) { PageMotionState() }

    LaunchedEffect(repository, accountKey, id, tabName, postingsFilterName, page, refresh, user != null) {
        if (user == null || tab == ProfileTab.ABOUT) return@LaunchedEffect
        loading = true; error = null; permissionDenied = false; wallDenied = false
        try {
            if (tab == ProfileTab.WALL) {
                val currentPage = page
                val raw = withContext(Dispatchers.IO) { repository.profilePosts(id, currentPage) }
                ensureActive()
                val (posts, total) = withContext(Dispatchers.Default) {
                    val root = ApiPayloadReader.root(raw)
                    feedPosts(ApiPayloadReader.linkedRows(root, "profile_posts", "ProfilePost"), "profile_post_id",
                        currentPage, "can_comment") to ApiPayloadReader.lastPage(root)
                }
                wallRows = posts
                lastPage = total
            } else {
                val currentPage = page
                val content = if (tab == ProfileTab.ACTIVITY) "post" else postingsFilter.content
                val idValue = searchId ?: run {
                    val created = withContext(Dispatchers.IO) { repository.searchMember(id, content) }
                    ensureActive()
                    val root = ApiPayloadReader.root(created)
                    val search = root["search"] as? JsonObject ?: root
                    ApiPayloadReader.id(search, "search_id") ?: error("Máy chủ không trả mã tìm kiếm.")
                }
                ensureActive()
                searchId = idValue
                val raw = withContext(Dispatchers.IO) { repository.searchResults(idValue, currentPage) }
                ensureActive()
                val (results, total) = withContext(Dispatchers.Default) {
                    val root = ApiPayloadReader.root(raw)
                    parseMemberSearchRows(root, currentPage) to ApiPayloadReader.lastPage(root)
                }
                searchRows = results
                lastPage = total
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            pageMotion.cancel()
            tabMotion.cancel()
            val apiError = e as? ApiError
            permissionDenied = apiError?.permissionDenied == true
            if (tab == ProfileTab.WALL && (permissionDenied || apiError?.status == 404)) {
                wallDenied = true
                wallRows = emptyList()
                lastPage = 1
            } else {
                error = if (permissionDenied) {
                    "Không có quyền xem nội dung này: ${apiError?.message ?: "bị từ chối"}"
                } else e.message ?: "Không tải được hồ sơ."
            }
        } finally { loading = false }
    }

    val wallPrepared: PreparedFeed<Pair<FeedPost, FilterRule?>> =
        if (user != null && tab == ProfileTab.WALL) {
            key(repository, rowKey) {
                rememberPreparedFeed(wallRows, observedBackup?.filters) { posts, rules -> filterFeed(posts, rules, "/members/$id") }
            }
        } else PreparedFeed(null, preparing = false)
    val searchPrepared: PreparedFeed<Pair<MemberSearchRow, FilterRule?>> =
        if (user != null && (tab == ProfileTab.ACTIVITY || tab == ProfileTab.POSTINGS)) {
            key(repository, rowKey) { rememberPreparedFeed(searchRows, observedBackup?.filters) { rows, rules ->
                withContext(Dispatchers.Default) {
                    val postFilters = RowFilters(rules, "posts", "/members/$id")
                    val threadFilters = RowFilters(rules, "threads", "/members/$id")
                    rows.map { row ->
                        ensureActive()
                        row to if (row.kind == MemberSearchKind.THREAD && row.thread != null) threadFilters.match(row.thread)
                            else postFilters.match(row.author, row.rawMessage)
                    }
                }
            } }
        } else PreparedFeed(null, preparing = false)
    val searchDisplayed = searchPrepared.rows?.filter { it.second?.action != "delete" }
    val searchAllDeleted = searchPrepared.rows?.let { raw -> raw.isNotEmpty() && searchDisplayed?.isEmpty() == true } ?: false
    val wallVisibility = wallPrepared.rows?.feedVisibility { it.second }
    val searchVisibility = searchPrepared.rows?.feedVisibility { it.second }
    val preparing = if (tab == ProfileTab.WALL) wallPrepared.preparing else searchPrepared.preparing
    val canConverse = user?.memberText("can_converse")?.let { it == "true" || it == "1" } == true

    @Composable fun ProfileSummary(modifier: Modifier = Modifier) {
        if (user == null && userLoading) {
            LoadingSkeleton(SkeletonKind.Identity, modifier, announce = false)
            return
        }
        Column(modifier) {
            MemberLabel(user?.memberText("username").orEmpty().ifBlank { "Thành viên #$id" },
                user?.let(ApiPayloadReader::avatar), MaterialTheme.typography.headlineSmall)
            if (backup.settings.bannedUsers != "off" && (banned || user?.memberText("is_banned") == "true")) {
                Text("Thành viên bị cấm", color = MaterialTheme.colorScheme.error)
            }
            if (profileWrites && user?.memberText("can_post_profile") == "true") {
                TextButton(onClick = { onCompose("profile", id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Viết lên hồ sơ")
                }
            }
            if (!profileWrites) Text("Không thể ghi hồ sơ: cần quyền profile_post:write.", style = MaterialTheme.typography.bodySmall)
            if (viewerId != null && viewerId > 0 && viewerId != id && canConverse) {
                OutlinedButton(onClick = { onCompose("conversation", id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Gửi tin nhắn")
                }
            }
            user?.let { profile ->
                val title = profile.memberText("user_title")
                if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.bodyMedium)
                val location = profile.memberText("location")
                if (location.isNotBlank()) Text("Từ $location", style = MaterialTheme.typography.bodySmall)
                formatMemberDate(profile.memberLong("register_date"))?.let {
                    Text("Tham gia $it", style = MaterialTheme.typography.bodySmall)
                }
                formatMemberDate(profile.memberLong("last_activity"))?.let {
                    Text("Hoạt động gần nhất $it", style = MaterialTheme.typography.bodySmall)
                }
                val stats = buildList {
                    profile.memberLong("message_count")?.takeIf { it >= 0 }?.let {
                        add("Bài viết: ${NumberDisplay.format(it.toString(), backup.settings.fullNumbers, "profile")}")
                    }
                    profile.memberLong("reaction_score")?.let {
                        add("Điểm tương tác: ${NumberDisplay.format(it.toString(), backup.settings.fullNumbers, "profile")}")
                    }
                    profile.memberLong("trophy_points")?.takeIf { it >= 0 }?.let {
                        add("Điểm thành tích: ${NumberDisplay.format(it.toString(), backup.settings.fullNumbers, "profile")}")
                    }
                }
                if (stats.isNotEmpty()) Text(stats.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    @Composable fun ProfileTabs(modifier: Modifier = Modifier) {
        ScrollableTabRow(
            selectedTabIndex = tab.ordinal,
            modifier = modifier.fillMaxWidth(),
            edgePadding = 0.dp,
            divider = { HorizontalDivider() }
        ) {
            ProfileTab.entries.forEach { entry ->
                Tab(
                    selected = entry == tab,
                    onClick = {
                        if (tab != entry) {
                            tabMotion.select(choiceIndex, choiceIndex(entry, postingsFilter))
                            tabName = entry.name
                            page = 1
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    text = {
                        val colors = MaterialTheme.colorScheme
                        Text(entry.label, maxLines = 1,
                            color = motionSelectionColor(if (entry == tab) colors.primary else colors.onSurfaceVariant))
                    }
                )
            }
        }
    }

    @Composable fun ProfileFilterChoice(modifier: Modifier = Modifier) {
        if (tab == ProfileTab.POSTINGS) {
            Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfilePostingsFilter.entries.forEach { choice ->
                    FilterChip(
                        selected = postingsFilter == choice,
                        onClick = {
                            if (postingsFilter != choice) {
                                tabMotion.select(choiceIndex, choiceIndex(tab, choice))
                                postingsFilterName = choice.name
                                page = 1
                            }
                        },
                        label = { Text(choice.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
    }

    @Composable fun ProfileFeed(modifier: Modifier, gutter: Dp) {
        if (tab == ProfileTab.ABOUT) {
            val loaded = user
            if (loaded == null && userLoading) {
                LoadingSkeleton(SkeletonKind.Posts, modifier.padding(horizontal = gutter))
            } else if (loaded == null) {
                ReadError(userError ?: "Không tải được hồ sơ.", modifier, gutter) { if (!userLoading) userRetry++ }
            } else {
                ProfileAboutContent(loaded, id, modifier.pageChangeMotion(pageMotion, page, true, tabMotion, choiceIndex), gutter)
            }
            return
        }
        Column(modifier) {
            if (user == null && userLoading) {
                LoadingSkeleton(SkeletonKind.Posts, Modifier.weight(1f).padding(horizontal = gutter))
                return@Column
            }
            if (user == null) {
                ReadError(userError ?: "Không tải được hồ sơ.", gutter = gutter) { if (!userLoading) userRetry++ }
                return@Column
            }
            val hasRows = if (tab == ProfileTab.WALL) wallPrepared.rows != null else searchPrepared.rows != null
            error?.let {
                ReadError(it, gutter = gutter) {
                    if (!loading) {
                        loading = true
                        refresh++
                    }
                }
            }
            if (wallDenied && tab == ProfileTab.WALL) {
                FeedEmptyMessage("Bức tường này không công khai — đăng nhập lại để cấp quyền profile_post:read.", gutter, page)
                return@Column
            }
            val wallDisplayed = wallPrepared.rows
            val displayedNull = if (tab == ProfileTab.WALL) wallDisplayed == null else searchPrepared.rows == null
            val bodyMotion = Modifier.pageChangeMotion(pageMotion, page, !displayedNull && !preparing && error == null,
                tabMotion, choiceIndex)
            if (displayedNull && error == null) {
                LoadingSkeleton(SkeletonKind.Posts, Modifier.weight(1f).padding(horizontal = gutter))
            } else if (displayedNull) Spacer(Modifier.weight(1f))
            else Box(Modifier.weight(1f).fillMaxWidth()) {
              LazyColumn(Modifier.fillMaxSize().then(bodyMotion), state = listState) {
                val visibility = if (tab == ProfileTab.WALL) wallVisibility else searchVisibility
                val allDeleted = if (tab == ProfileTab.WALL) visibility?.allDeleted == true else searchAllDeleted
                if (error == null && visibility?.renderableCount == 0 && !wallDenied) item("empty", contentType = "empty") {
                    val emptyText = when (tab) {
                        ProfileTab.WALL -> "Chưa có bài trên hồ sơ."
                        ProfileTab.ACTIVITY -> "Không có hoạt động này."
                        ProfileTab.POSTINGS -> "Chưa có nội dung nào."
                        ProfileTab.ABOUT -> ""
                    }
                    FeedEmptyMessage(emptyText, gutter, page, allDeleted)
                }
                if (visibility?.renderableCount != 0) {
                    if (tab == ProfileTab.WALL && wallDisplayed != null) {
                        items(wallDisplayed, key = { it.first.key }, contentType = { "profile-post" }) { (row, rule) ->
                            var reveal by rememberSaveable(row.key, row.message, row.author, rule?.id) { mutableStateOf(false) }
                            if (rule?.action != "delete") {
                                if (rule?.action == "hide" && !reveal) TextButton(onClick = { reveal = true },
                                    Modifier.padding(horizontal = gutter)) { Text("Bài hồ sơ đã ẩn · Hiện") }
                                else Surface(color = if (rule?.action == "highlight") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                                    Column {
                                        PostAuthorBody(row.author, row.fields["avatar_url"], row.message, gutter,
                                            authorId = row.fields["user_id"]?.toLongOrNull())
                                        if (profileWrites && row.canAct && row.id != null) {
                                            TextButton(onClick = { onCompose("profileComment", row.id) }, Modifier.padding(horizontal = gutter)) {
                                                Text("Bình luận")
                                            }
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                        }
                    } else if (searchDisplayed != null) {
                        items(searchDisplayed, key = { it.first.key }, contentType = { it.first.kind.name }) { (row, rule) ->
                            var reveal by rememberSaveable(row.key, row.rawMessage, row.author, rule?.id) { mutableStateOf(false) }
                            if (rule?.action == "hide" && !reveal) {
                                TextButton(onClick = { reveal = true },
                                    Modifier.padding(horizontal = gutter).heightIn(min = 48.dp)) { Text("Nội dung đã ẩn · Hiện") }
                            } else {
                                MemberSearchRowItem(row, rule, gutter) { selected ->
                                    when (selected.kind) {
                                        MemberSearchKind.THREAD -> selected.threadId?.let(onThread)
                                        MemberSearchKind.POST -> selected.postId?.let(onPost)
                                        MemberSearchKind.PROFILE_POST -> selected.profilePostId?.let(onProfilePost)
                                    }
                                }
                            }
                        }
                    }
                }
            }
              RetainedProgress((loading || preparing) && hasRows && error == null, Modifier.align(Alignment.TopCenter))
            }
            val shownPage = page
            FeedPageBar(shownPage, shownPage, lastPage, loading || preparing && error == null, gutter,
                onPrevious = { if (!loading && page == shownPage && page > 1) { pageMotion.request(page - 1); loading = true; page-- } },
                onNext = { if (!loading && page == shownPage && lastPage?.let { page < it } == true) { pageMotion.request(page + 1); loading = true; page++ } })
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
        if (AdaptiveLayoutPolicy.profileUsesTwoPane(maxWidth.value)) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.width(280.dp).fillMaxHeight().padding(horizontal = gutter).verticalScroll(rememberScrollState())) {
                    ProfileSummary(Modifier.fillMaxWidth())
                    ProfileTabs(Modifier.padding(top = 8.dp))
                    ProfileFilterChoice(Modifier.padding(top = 8.dp))
                }
                ProfileFeed(Modifier.weight(1f).fillMaxHeight(), gutter)
            }
        } else {
            val normalLimit = (maxHeight * 0.45f).coerceAtLeast(160.dp)
            val summaryLimit = if (maxHeight < 480.dp) (maxHeight - 220.dp).coerceAtLeast(80.dp)
                else normalLimit.coerceAtMost((maxHeight - 220.dp).coerceAtLeast(160.dp))
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = gutter)) {
                    Box(Modifier.fillMaxWidth().heightIn(max = summaryLimit).verticalScroll(rememberScrollState())) {
                        ProfileSummary(Modifier.fillMaxWidth())
                    }
                    ProfileTabs(Modifier.padding(top = 4.dp))
                    ProfileFilterChoice(Modifier.padding(top = 4.dp, bottom = 4.dp))
                }
                ProfileFeed(Modifier.weight(1f), gutter)
            }
        }
    }
}

@Composable
private fun MemberSearchRowItem(
    row: MemberSearchRow, rule: FilterRule?, gutter: Dp, onOpen: (MemberSearchRow) -> Unit
) {
    val highlighted = rule?.action == "highlight"
    val action = when (row.kind) {
        MemberSearchKind.THREAD -> "Mở chủ đề"
        MemberSearchKind.POST -> "Mở bài viết"
        MemberSearchKind.PROFILE_POST -> "Mở bài hồ sơ"
    }
    Surface(color = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
        Column {
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)) {
                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = action) { onOpen(row) }) {
                    ThreadTitle(row.title, row.prefix, row.prefixId, MaterialTheme.typography.titleMedium, maxLines = 3)
                    if (row.snippet.isNotBlank()) {
                        Text(row.snippet, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        MemberAuthorLabel(row.author["username"].orEmpty(), row.author["avatar_url"],
                            row.author["user_id"]?.toLongOrNull(), style = MaterialTheme.typography.bodySmall)
                    }
                    if (row.date != null) Text(forumRelativeTime(row.date),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun ProfileAboutContent(user: JsonObject, id: Long, modifier: Modifier, gutter: Dp) {
    val openLink = postLinkHandler()
    val about = user.memberText("about")
    val signature = user.memberText("signature")
    val website = user.memberText("website")
    val location = user.memberText("location")
    val customFields = remember(user) { profileCustomFields(user) }
    if (about.isBlank() && signature.isBlank() && website.isBlank() && location.isBlank() && customFields.isEmpty()) {
        Text("Thành viên này chưa điền thông tin giới thiệu.", modifier.padding(horizontal = gutter, vertical = 8.dp))
        return
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = gutter)) {
        if (about.isNotBlank()) {
            Text("Giới thiệu", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            PostContent(about)
        }
        if (customFields.isNotEmpty() || website.isNotBlank() || location.isNotBlank()) {
            Text("Liên hệ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            customFields.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("$label: ", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (location.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("Nơi ở: ", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(location, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (website.isNotBlank()) {
                val safe = BBCodeRenderer.safeExternalUrl(website)
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Website: ", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    if (safe != null) {
                        TextButton(
                            onClick = { openLink(safe) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text(safe, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    } else {
                        Text(website, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (signature.isNotBlank()) {
            Text("Chữ ký", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            PostContent(signature)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable fun ProfilePostScreen(repository: TuiVozRepository, id: Long, onComment: (Long) -> Unit) {
    val profileWrites = profileWritesAvailable(repository)
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val backup by app.preferences.backup.collectAsState(initial = null)
    var page by rememberSaveable(id) { mutableIntStateOf(1) }
    var refresh by remember { mutableIntStateOf(0) }
    var post by remember(repository, id, page) { mutableStateOf<FeedPost?>(null) }
    var rows by remember(repository, id, page) { mutableStateOf<List<FeedPost>?>(null) }
    var error by remember(repository, id, page, refresh) { mutableStateOf<String?>(null) }
    var loading by remember(repository, id, page, refresh) { mutableStateOf(true) }
    var last by remember(repository, id, page) { mutableStateOf<Int?>(null) }
    val listState = key(id, page) { androidx.compose.foundation.lazy.rememberLazyListState() }
    val pageMotion = remember(repository, id) { PageMotionState() }
    LaunchedEffect(repository, id, page, refresh) {
        try {
            val currentPage = page
            val raw = withContext(Dispatchers.IO) { repository.profilePost(id, currentPage) }
            val (parent, comments, total) = withContext(Dispatchers.Default) {
                val root = ApiPayloadReader.root(raw)
                val metadata = ApiPayloadReader.detail(root, "profile_post") ?: error("Không tìm thấy bài hồ sơ.")
                Triple(feedPosts(listOf(metadata), "profile_post_id", currentPage, "can_comment").single(),
                    feedPosts(ApiPayloadReader.linkedRows(root, "comments", "ProfilePostComment"), "comment_id", currentPage),
                    ApiPayloadReader.lastPage(root))
            }
            post = parent
            rows = comments
            last = total
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            pageMotion.cancel()
            error = e.message ?: "Không tải được bài hồ sơ."
        }
        finally { loading = false }
    }
    val (displayed, preparing) = key(repository, id, page) {
        rememberPreparedFeed(rows, backup?.filters) { comments, rules -> filterFeed(comments, rules, "/profile-posts/$id") }
    }
    val visibility = remember(displayed) { displayed?.feedVisibility { it.second } }
    val bodyMotion = Modifier.pageChangeMotion(pageMotion, page, displayed != null && !preparing && error == null)
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
      Column(Modifier.fillMaxSize()) {
         error?.let { ReadError(it, gutter = gutter) { if (!loading) { loading = true; refresh++ } } }
         if (displayed == null && error == null) {
            LoadingSkeleton(SkeletonKind.Posts, Modifier.weight(1f).padding(horizontal = gutter))
        }
         else if (displayed == null) Spacer(Modifier.weight(1f))
         else Box(Modifier.weight(1f).fillMaxWidth()) {
           LazyColumn(Modifier.fillMaxSize().then(bodyMotion), state = listState) {
           post?.let { parent ->
               item(key = "profile-post-parent", contentType = "profile-post-parent") {
                   Surface {
                       Column {
                           PostAuthorBody(parent.author, parent.fields["avatar_url"], parent.message, gutter,
                               authorId = parent.fields["user_id"]?.toLongOrNull())
                           HorizontalDivider()
                       }
                   }
               }
           }
           if (error == null && visibility?.renderableCount == 0) item("empty") {
               FeedEmptyMessage("Chưa có bình luận.", gutter, page, visibility.allDeleted)
           }
           if (visibility?.renderableCount != 0) items(displayed, key = { it.first.key }, contentType = { "profile-comment" }) { (row, rule) ->
            var reveal by rememberSaveable(row.key, row.message, row.author, rule?.id) { mutableStateOf(false) }
            if (rule?.action != "delete") {
                if (rule?.action == "hide" && !reveal) TextButton(onClick = { reveal = true }, Modifier.padding(horizontal = gutter)) { Text("Bình luận đã ẩn · Hiện") }
                else Surface(color = if (rule?.action == "highlight") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                    Column {
                        PostAuthorBody(row.author, row.fields["avatar_url"], row.message, gutter,
                            authorId = row.fields["user_id"]?.toLongOrNull())
                        HorizontalDivider()
                    }
                }
            }
        } }
           RetainedProgress((loading || preparing) && displayed != null && error == null, Modifier.align(Alignment.TopCenter))
         }
         if (profileWrites && post?.canAct == true) TextButton(onClick = { onComment(id) }, Modifier.padding(horizontal = gutter)) { Text("Bình luận") }
         val shownPage = page
         FeedPageBar(shownPage, shownPage, last, loading || preparing && error == null, gutter,
             onPrevious = { if (!loading && page == shownPage && page > 1) { pageMotion.request(page - 1); loading = true; page-- } },
             onNext = { if (!loading && page == shownPage && last?.let { page < it } == true) { pageMotion.request(page + 1); loading = true; page++ } })
      }
    }
}
