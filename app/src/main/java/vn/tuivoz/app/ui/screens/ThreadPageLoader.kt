package vn.tuivoz.app.ui.screens

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.cache.ReadCacheRepository

internal data class ParsedThreadPage(
    val root: JsonObject,
    val metadata: JsonObject,
    val posts: List<PostEntry>,
    val lastPage: Int
)

internal suspend fun parseThreadPage(raw: String, threadId: Long): ParsedThreadPage = withContext(Dispatchers.Default) {
    val root = ApiPayloadReader.root(raw)
    val metadata = ApiPayloadReader.detail(root, "thread") ?: error("Không tìm thấy chủ đề.")
    check("thread_id" !in metadata || ApiPayloadReader.id(metadata, "thread_id") == threadId) {
        "Không tìm thấy chủ đề."
    }
    ParsedThreadPage(root, metadata, ApiPayloadReader.posts(root).distinctBy { it.id }, ApiPayloadReader.lastPage(root))
}

internal data class LocatedPage(val point: ReaderPoint, val result: ReadCacheRepository.LoadResult, val snapshot: ParsedThreadPage)

internal fun ParsedThreadPage.pageSize() = ApiPayloadReader.pagination(root)?.let {
    ApiPayloadReader.text(it, "per_page").toIntOrNull()?.takeIf { n -> n > 0 }
}

internal suspend fun locateThreadPost(repository: TuiVozRepository, id: Long, expected: Long, hint: Int, size: Int?,
    returning: ReaderPoint? = null, preview: PostTarget? = null): LocatedPage {
    suspend fun detail() = withContext(Dispatchers.IO) { PostTarget.parse(repository.post(id), id, expected) }
    val target = if (expected == 0L && preview == null) detail() else null
    var thread = preview?.thread ?: target?.thread ?: expected
    require(thread > 0)
    // A preview can skip the initial lookup. Still verify the post and correct stale positions below.
    var page = (preview ?: target)?.page(size, hint) ?: hint.coerceAtLeast(1)
    repeat(2) { attempt ->
        var result = repository.cachedThread(thread, page)
        var snapshot = parseThreadPage(result.payload, thread)
        if (returning != null) {
            result.error?.let { throw it }
            return LocatedPage(returning, result, snapshot)
        }
        if (result.fromCache && snapshot.posts.none { it.id == id } && result.error == null) {
            result = repository.cachedThread(thread, page, force = true)
            snapshot = parseThreadPage(result.payload, thread)
        }
        result.error?.let { throw it }
        if (snapshot.posts.any { it.id == id }) {
            return LocatedPage(ReaderPoint(thread, page, id, highlight = id), result, snapshot)
        }
        check(attempt == 0)
        val resolved = target ?: detail()
        val perPage = snapshot.pageSize() ?: size ?: 20
        if (resolved.thread != thread) {
            thread = resolved.thread
            page = resolved.page(perPage)
        } else page = requireNotNull(resolved.correction(page, perPage))
    }
    error("Không mở được bài viết.")
}
