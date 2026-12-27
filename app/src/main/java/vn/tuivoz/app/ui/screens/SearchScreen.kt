/** Native linked search results with a page-scoped keyword filter for member searches. */
package vn.tuivoz.app.ui.screens

import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.theme.PageMotionState
import vn.tuivoz.app.ui.theme.pageChangeMotion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.ui.components.FeedEmptyMessage
import vn.tuivoz.app.ui.components.FeedPageBar
import vn.tuivoz.app.ui.components.ForumThreadRow
import vn.tuivoz.app.ui.components.ThreadTitle
import vn.tuivoz.app.ui.components.LoadingSkeleton
import vn.tuivoz.app.ui.components.RetainedProgress
import vn.tuivoz.app.ui.components.ForumIconButton
import vn.tuivoz.app.ui.components.MemberAuthorLabel
import vn.tuivoz.app.ui.components.MemberLabel
import vn.tuivoz.app.ui.components.ReadError
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.ui.components.forumRelativeTime

private enum class SearchKind(val action: String) {
    POST("Mở bài viết"), THREAD("Mở chủ đề"), MEMBER("Mở hồ sơ"), UNKNOWN("")
}

private data class SearchRow(
    val key: String, val kind: SearchKind, val id: Long?, val title: String, val author: Map<String, String>,
    val message: String, val date: Long?, val thread: ThreadEntry?,
    val prefix: String?, val prefixId: Long?
)

private data class SearchPreview(val row: SearchRow, val rule: FilterRule?, val snippet: PostSnippet?)
private data class SearchPagePreview(val page: Int, val last: Int?, val results: List<SearchPreview>, val hadRows: Boolean)

@Composable
private fun SearchExcerpt(snippet: PostSnippet) {
    if (snippet.matchEnd <= snippet.matchStart) {
        Text(snippet.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
        return
    }
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    val highlight = SpanStyle(color = MaterialTheme.colorScheme.onPrimaryContainer,
        background = MaterialTheme.colorScheme.primaryContainer, fontWeight = FontWeight.Bold)
    BoxWithConstraints {
        val bounds = constraints
        val fitted = remember(snippet, style, highlight, bounds, measurer, LocalDensity.current, LocalLayoutDirection.current) {
            fun candidate(dropContext: Boolean) = buildAnnotatedString {
                if (dropContext) append("…") else append(snippet.text.substring(0, snippet.matchStart))
                val start = length
                append(snippet.text.substring(snippet.matchStart))
                addStyle(highlight, start, start + snippet.matchEnd - snippet.matchStart)
            }
            val full = candidate(false)
            val layout = measurer.measure(full, style, overflow = TextOverflow.Ellipsis, maxLines = 3, constraints = bounds)
            if (snippet.matchStart > 0 && layout.getLineEnd(layout.lineCount - 1, visibleEnd = true) < snippet.matchEnd)
                candidate(true) else full
        }
        Text(fitted, style = style, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

private fun JsonObject.searchText(key: String) =
    ApiPayloadReader.text(this, key).trim().takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()

private fun searchPage(raw: String, page: Int): Pair<List<SearchRow>, Int> {
    val root = ApiPayloadReader.root(raw)
    val keys = RowKeys()
    val results = ApiPayloadReader.linkedRows(root, "results", "result").mapIndexed { index, row ->
        val contentId = ApiPayloadReader.id(row, "content_id")
        val type = row.searchText("content_type")
        val postId = ApiPayloadReader.id(row, "post_id") ?: contentId?.takeIf { type == "post" }
        val threadId = ApiPayloadReader.id(row, "thread_id") ?: contentId?.takeIf { type == "thread" }
        val memberId = ApiPayloadReader.id(row, "user_id") ?: contentId?.takeIf { type == "user" || type == "member" }
        val memberFields = (row["result"] as? JsonObject ?: row).keys
        val kind = when {
            postId != null || type == "post" || type.isEmpty() && "message" in row -> SearchKind.POST
            type == "thread" || type.isEmpty() && threadId != null -> SearchKind.THREAD
            type == "user" || type == "member" || type.isEmpty() && memberId != null &&
                row.searchText("username").isNotEmpty() && memberFields.all { it in memberResultFields } -> SearchKind.MEMBER
            else -> SearchKind.UNKNOWN
        }
        val id = when (kind) {
            SearchKind.POST -> postId
            SearchKind.THREAD -> threadId
            SearchKind.MEMBER -> memberId
            SearchKind.UNKNOWN -> null
        }
        val thread = if (kind == SearchKind.THREAD) ApiPayloadReader.threadEntry(row, fallbackId = id) else null
        val author = (thread?.filterFields ?: ApiPayloadReader.filterFields(row)).filterValues {
            it.isNotBlank() && !it.equals("null", ignoreCase = true)
        }
        val parent = (row["Thread"] as? JsonObject)?.takeIf { kind == SearchKind.POST && it.searchText("title").isNotEmpty() }
        val title = when (kind) {
            SearchKind.POST -> parent?.searchText("title").orEmpty()
                .ifBlank { id?.let { "Bài #$it" } ?: "Bài viết" }
            SearchKind.MEMBER -> author["username"] ?: "Thành viên"
            else -> row.searchText("title").ifBlank { "Kết quả tìm kiếm" }
        }
        SearchRow(keys.key(kind.name, id, page, index), kind, id, title,
            author, row.searchText("message"), ApiPayloadReader.id(row, "post_date"), thread,
            parent?.let(ApiPayloadReader::prefixLabel), parent?.let(ApiPayloadReader::prefixId))
    }
    return results to ApiPayloadReader.lastPage(root)
}

private val memberResultFields = setOf("user_id", "username", "avatar_urls", "user_title", "message_count",
    "reaction_score", "register_date", "last_activity", "is_banned", "is_staff", "is_moderator", "is_admin")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    repository: TuiVozRepository, onThread: (Long) -> Unit = {}, onPost: (Long) -> Unit = {},
    onMember: (Long) -> Unit = {}, onReset: () -> Unit = {}, showHeading: Boolean = true,
    onThreadPage: ((Long, Int) -> Unit)? = null, phoneChrome: Boolean = false
) {
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val backup by app.preferences.backup.collectAsState(initial = null)
    var keyword by rememberSaveable { mutableStateOf("") }
    var member by rememberSaveable { mutableStateOf("") }
    var submittedKeyword by rememberSaveable { mutableStateOf("") }
    var submittedMember by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(true) }
    var searchId by rememberSaveable { mutableStateOf<Long?>(null) }
    var creationStarted by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var retry by remember { mutableIntStateOf(0) }
    var submission by rememberSaveable { mutableIntStateOf(0) }
    val submitted = submittedKeyword.isNotEmpty() || submittedMember.isNotEmpty()
    val combined = submittedKeyword.isNotEmpty() && submittedMember.isNotEmpty()
    var rows by remember(repository, submission, page) { mutableStateOf<List<SearchRow>?>(null) }
    var lastPage by remember(repository, submission, page) { mutableStateOf<Int?>(null) }
    var loading by remember(repository, submission, page, retry) { mutableStateOf(submitted) }
    var error by remember(repository, submission, page, retry) { mutableStateOf<String?>(null) }
    var memberError by rememberSaveable(submission) { mutableStateOf<String?>(null) }
    var expired by remember(submission, page, retry) { mutableStateOf(false) }
    val formListState = key(submission, page) { rememberLazyListState() }
    val pageMotion = remember(repository, submission) { PageMotionState() }
    val formScroll = key(submission) { androidx.compose.foundation.rememberScrollState() }
    val keywordFocus = remember { FocusRequester() }
    var focusRequested by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val draftKeyword = keyword.trim()
    val draftMember = member.trim()
    val canSubmit = (draftKeyword.isNotEmpty() || draftMember.isNotEmpty()) &&
        !(loading && draftKeyword == submittedKeyword && draftMember == submittedMember)
    val entryActive = LocalEntryActive.current
    LaunchedEffect(phoneChrome, submitted, expanded, entryActive) {
        if (entryActive && phoneChrome && !submitted && expanded && !focusRequested) {
            focusRequested = true
            withFrameNanos { }
            runCatching { keywordFocus.requestFocus() }
        }
    }

    fun restart(keywordValue: String, memberValue: String) {
        pageMotion.cancel()
        focus.clearFocus()
        keyboard?.hide()
        onReset()
        expanded = keywordValue.isEmpty() && memberValue.isEmpty()
        searchId = null
        creationStarted = false
        memberError = null
        page = 1
        submittedKeyword = keywordValue
        submittedMember = memberValue
        loading = !expanded
        submission++
    }

    val submit = { if (canSubmit) restart(draftKeyword, draftMember) }
    LaunchedEffect(repository, submission, page, retry) {
        if (!submitted) return@LaunchedEffect
        val currentSubmission = submission
        val currentPage = page
        val memberSearch = submittedMember.isNotEmpty()
        try {
            val id = searchId ?: run {
                if (memberError != null) return@LaunchedEffect
                if (creationStarted) {
                    error = "Chưa nhận được mã tìm kiếm. Hãy bắt đầu tìm kiếm mới."
                    expired = true
                    return@LaunchedEffect
                }
                val term = if (memberSearch) submittedMember else submittedKeyword
                creationStarted = true
                withContext(Dispatchers.IO) { repository.createSearch(term, memberSearch) }
            }
            ensureActive()
            if (submission != currentSubmission || page != currentPage) return@LaunchedEffect
            searchId = id
            val raw = withContext(Dispatchers.IO) { repository.searchResults(id, currentPage) }
            val (results, total) = withContext(Dispatchers.Default) { searchPage(raw, currentPage) }
            if (submission != currentSubmission || page != currentPage) return@LaunchedEffect
            rows = results
            lastPage = total
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (submission != currentSubmission || page != currentPage) return@LaunchedEffect
            pageMotion.cancel()
            if (memberSearch && searchId == null && e is IllegalArgumentException && e.message == "Không tìm thấy thành viên.") {
                memberError = e.message
                expanded = true
                formListState.scrollToItem(0)
            } else {
                error = e.message ?: "Không tải được kết quả."
                expired = searchId != null && (e as? ApiError)?.status in setOf(404, 410)
            }
        } finally {
            if (submission == currentSubmission && page == currentPage) loading = false
        }
    }
    val (prepared, preparing) = key(repository, submission, page) {
        val query = submittedKeyword
        rememberPreparedFeed(rows, backup?.filters) { current, filters ->
            withContext(Dispatchers.Default) {
                val phrase = normalizedPostQuery(query)
                val posts = RowFilters(filters, "posts", "/search")
                val threads = RowFilters(filters, "threads", "/search")
                current.mapNotNull { row ->
                    ensureActive()
                    val rule = when (row.kind) {
                        SearchKind.THREAD -> row.thread?.let(threads::match)
                        SearchKind.POST -> posts.match(row.author, row.message)
                        else -> null
                    }
                    if (rule?.action == "delete" || combined && (row.kind != SearchKind.POST || rule?.action == "hide")) {
                        return@mapNotNull null
                    }
                    val snippet = if (row.kind == SearchKind.POST)
                        searchSnippet(searchablePostBody(row.message, excludeQuotes = true), phrase, combined) else null
                    if (combined && snippet == null) null else SearchPreview(row, rule, snippet)
                }
            }
        }
    }

    // Keep the outgoing results, pager and scroll position together until preparation finishes.
    var outgoing by remember(repository, submission, backup?.filters) { mutableStateOf<SearchPagePreview?>(null) }
    val retained = outgoing?.takeIf { (loading || preparing) && error == null }
    if (outgoing != null && retained == null) SideEffect { outgoing = null }
    val displayed = retained?.results ?: prepared
    val shownPage = retained?.page ?: page
    val listState = key(submission, shownPage) { rememberLazyListState() }
    fun requestPage(target: Int) {
        if (loading || (preparing && error == null) || page != shownPage || target < 1 || target > (lastPage ?: page)) return
        outgoing = prepared?.let { SearchPagePreview(page, lastPage, it, !rows.isNullOrEmpty()) }
        pageMotion.request(target)
        loading = true
        page = target
    }

    @Composable fun SearchFormBody(gutter: androidx.compose.ui.unit.Dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (showHeading) Text("Tìm kiếm", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (expanded) {
                SearchField(keyword, { keyword = it }, "Từ khóa", "Xóa từ khóa", submit,
                    modifier = Modifier.focusRequester(keywordFocus))
                SearchField(member, { member = it; memberError = null }, "Bởi thành viên",
                    "Xóa thành viên", submit,
                    hint = "Tên hoặc ID thành viên · Không bắt buộc", error = memberError)
                if (draftKeyword.isNotEmpty() && draftMember.isNotEmpty()) {
                    Text("Từ khóa chỉ được tìm trong phần thành viên tự viết trên từng trang, bỏ qua trích dẫn.",
                        style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = submit, enabled = canSubmit, modifier = Modifier.heightIn(min = 48.dp)) { Text("Tìm") }
                    if (submitted || keyword.isNotEmpty() || member.isNotEmpty()) {
                        TextButton(onClick = { keyword = ""; member = ""; restart("", "") },
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Xóa tìm kiếm") }
                    }
                }
            } else {
                if (submittedKeyword.isNotEmpty()) Text("Từ khóa: $submittedKeyword", maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (submittedMember.isNotEmpty()) Text("Bởi thành viên: $submittedMember", maxLines = 2, overflow = TextOverflow.Ellipsis)
                FilledTonalButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Sửa tìm kiếm")
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
        val resultMotion = Modifier.pageChangeMotion(pageMotion, page, displayed != null && !preparing && error == null)
        val initialForm = displayed == null && !submitted
        if (initialForm) {
            val viewport = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(formScroll)) {
                Column(Modifier.fillMaxWidth().heightIn(min = viewport),
                    verticalArrangement = Arrangement.Bottom) { SearchFormBody(gutter) }
            }
        } else
        // Measuring a saved result anchor against a loading placeholder would clamp it
        // to the short placeholder list before the real page is available.
        Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = if (displayed == null) formListState else listState) {
            item("search-form") {
                SearchFormBody(gutter)
            }
            val results = displayed
            if (error != null) item("search-error") {
                if (expired) {
                    Column(Modifier.padding(horizontal = gutter)) {
                        Text("Không thể dùng mã tìm kiếm hiện tại.")
                        TextButton(onClick = { restart(submittedKeyword, submittedMember) }) { Text("Tìm kiếm mới") }
                    }
                } else ReadError(error.orEmpty(), gutter = gutter) {
                    if (!loading) {
                        if (searchId == null) creationStarted = false
                        loading = true
                        retry++
                    }
                }
            }
            if (submitted && error == null && memberError == null && (loading || preparing) && results == null) item("search-loading") {
                LoadingSkeleton(SkeletonKind.Threads, Modifier.padding(horizontal = gutter))
            }
            if (submitted && results != null) {
                if (combined && (results.isNotEmpty() || error == null)) item("search-count") {
                    Box(Modifier.fillMaxWidth().then(resultMotion)) {
                        if (results.isEmpty()) FeedEmptyMessage("Không có bài khớp trên trang này", gutter)
                        else Text("${results.size} bài khớp trên trang này", Modifier.padding(horizontal = gutter, vertical = 8.dp))
                    }
                } else if (results.isEmpty() && error == null) item("search-count") {
                    Box(Modifier.fillMaxWidth().then(resultMotion)) {
                        FeedEmptyMessage("Không tìm thấy kết quả.", gutter, shownPage, allDeleted = retained?.hadRows ?: !rows.isNullOrEmpty())
                    }
                }
                items(results, key = { it.row.key }, contentType = { it.row.kind }) { (row, rule, snippet) ->
                   Box(Modifier.fillMaxWidth().then(resultMotion)) {
                    var reveal by rememberSaveable(row.key, rule?.id) { mutableStateOf(false) }
                    if (rule?.action == "hide" && !reveal) {
                        TextButton(onClick = { reveal = true },
                            modifier = Modifier.padding(horizontal = gutter).heightIn(min = 48.dp)) { Text("Kết quả đã ẩn · Hiện") }
                    } else {
                        val banned = backup?.settings?.bannedUsers == "all" && row.author["is_banned"] == "true"
                        val authorStyle = MaterialTheme.typography.bodySmall.copy(
                            textDecoration = if (banned) TextDecoration.LineThrough else null
                        )
                        val highlighted = rule?.action == "highlight"
                        if (row.thread != null && row.id != null) {
                            ForumThreadRow(row.thread, backup?.settings?.fullNumbers ?: "off", highlighted = highlighted,
                                gutter = gutter, authorStyle = authorStyle,
                                onOpen = { onThread(row.id) },
                                onOpenLatestPage = { target ->
                                    if (onThreadPage != null) onThreadPage(row.id, target) else onThread(row.id)
                                })
                        } else {
                            val open = row.id?.let { id -> Modifier.clickable(role = Role.Button, onClickLabel = row.kind.action) {
                                when (row.kind) {
                                    SearchKind.POST -> onPost(id)
                                    SearchKind.THREAD -> onThread(id)
                                    SearchKind.MEMBER -> onMember(id)
                                    SearchKind.UNKNOWN -> Unit
                                }
                            } } ?: Modifier
                            Surface(color = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                                Column {
                                    if (row.kind == SearchKind.MEMBER) {
                                        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(open)
                                            .padding(horizontal = gutter, vertical = 8.dp)) {
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Box(Modifier.weight(1f)) { MemberLabel(row.author["username"].orEmpty(), row.author["avatar_url"], authorStyle) }
                                                if (row.date != null) Text(forumRelativeTime(row.date),
                                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (snippet != null) SearchExcerpt(snippet)
                                        }
                                    } else {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)) {
                                            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(open)) {
                                                ThreadTitle(row.title, row.prefix, row.prefixId, MaterialTheme.typography.titleMedium)
                                                if (snippet != null) SearchExcerpt(snippet)
                                            }
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Box(Modifier.weight(1f)) {
                                                    MemberAuthorLabel(row.author["username"].orEmpty(), row.author["avatar_url"],
                                                        row.author["user_id"]?.toLongOrNull(), style = authorStyle)
                                                }
                                                if (row.date != null) Text(forumRelativeTime(row.date),
                                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                   }
                }
            }
            if (submitted && searchId != null) item("search-pagination") {
                FeedPageBar(shownPage, shownPage, retained?.last ?: lastPage, loading || preparing && error == null, gutter,
                    onPrevious = { requestPage(shownPage - 1) }, onNext = { requestPage(shownPage + 1) })
            }
        }
        RetainedProgress(submitted && error == null && memberError == null &&
            (loading || preparing) && displayed != null, Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun SearchField(
    value: String, onValue: (String) -> Unit, label: String, clear: String,
    onSubmit: () -> Unit, modifier: Modifier = Modifier,
    hint: String? = null, error: String? = null
) {
    OutlinedTextField(value, onValue, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        supportingText = if (error != null || hint != null) ({ Text(error ?: hint.orEmpty()) }) else null,
        isError = error != null,
        trailingIcon = if (value.isNotEmpty()) ({ ForumIconButton(clear, Icons.Default.Close, onClick = { onValue("") }) }) else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }))
}
