/** Repository for the TuiVoz API v1 routes. */
package vn.tuivoz.app.data.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import vn.tuivoz.app.data.auth.SessionTokenStore
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.cache.CacheScope
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.stickers.StickerRepository

class TuiVozRepository private constructor(
    val origin: ApiOrigin,
    val api: TuiVozApi
) {
    /** Attached by EndpointServices; null for standalone/fixture repositories. */
    @Volatile internal var readCache: ReadCacheRepository? = null
    /** Notified after confirmed writes invalidate read caches so retained UI snapshots cannot be reused. */
    @Volatile internal var onReadCacheInvalidated: ((String) -> Unit)? = null
    /** Last verified viewer id (0/null means verified guest); null plus a token means resolving. */
    @Volatile internal var verifiedViewerId: Long? = null

    fun updateVerifiedViewer(accountId: Long?) {
        verifiedViewerId = accountId?.takeIf { it > 0 }
    }

    fun publicCacheScope(): CacheScope = CacheScope.public(origin.namespace)

    /**
     * Viewer-dependent scope resolved only after account verification. When a session
     * token exists before verification, returns null so guest snapshots are never shown.
     */
    fun viewerCacheScope(): CacheScope? {
        val hasToken = api.sessionStore.read() != null
        return CacheScope.viewer(origin.namespace, verifiedViewerId, hasToken)
    }

    /**
     * Central cache/SWR wrapper at the read path. Falls back to a direct fetch when no
     * cache is attached or a viewer scope cannot yet be resolved.
     */
    suspend fun readCached(
        scope: CacheScope?,
        kind: CacheKind,
        resourceId: String,
        page: Int = 1,
        force: Boolean = false,
        onCached: suspend (payload: String, stale: Boolean) -> Unit = { _, _ -> },
        fetch: suspend () -> String
    ): ReadCacheRepository.LoadResult {
        if (api.retired) throw CancellationException("Endpoint changed")
        val cache = readCache
        if (cache == null || scope == null) {
            return ReadCacheRepository.LoadResult(
                withContext(Dispatchers.IO) { fetch() }, fromCache = false, stale = false
            )
        }
        return cache.load(scope, kind, resourceId, page, force, onCached = { snapshot ->
            onCached(snapshot.payload, !snapshot.fresh)
        }, fetch = { withContext(Dispatchers.IO) { fetch() } })
    }

    private suspend fun invalidateViewerKinds(kind: CacheKind, resourceId: String? = null, page: Int? = null) {
        val cache = readCache ?: return
        val scope = viewerCacheScope() ?: return
        cache.invalidate(scope, kind, resourceId, page)
    }

    private fun notifyReadCacheInvalidated() {
        onReadCacheInvalidated?.invoke(origin.namespace)
    }

    /** After a confirmed write: clear affected thread pages and forum thread-list entries. */
    suspend fun invalidateThreadCache(threadId: Long? = null, forumId: Long? = null) {
        notifyReadCacheInvalidated()
        val cache = readCache ?: return
        if (threadId != null) invalidateViewerKinds(CacheKind.THREAD_PAGE, threadId.toString())
        if (forumId != null) invalidateViewerKinds(CacheKind.THREAD_LIST, "forum:$forumId")
        // Lists include unread/reply state and ordering, so refresh all thread list snapshots.
        invalidateViewerKinds(CacheKind.THREAD_LIST)
    }

    suspend fun invalidateAllThreadPages() {
        notifyReadCacheInvalidated()
        val cache = readCache ?: return
        val scope = viewerCacheScope() ?: return
        cache.invalidate(scope, CacheKind.THREAD_PAGE)
    }

    /** After creating a thread or changing forum metadata, refresh lists and directory. */
    suspend fun invalidateForumCache(forumId: Long? = null) {
        notifyReadCacheInvalidated()
        val cache = readCache ?: return
        if (forumId != null) invalidateViewerKinds(CacheKind.THREAD_LIST, "forum:$forumId")
        invalidateViewerKinds(CacheKind.THREAD_LIST)
        cache.invalidateKindAllAccounts(origin.namespace, CacheKind.DIRECTORY)
    }
    internal constructor(origin: ApiOrigin, tokenStore: SessionTokenStore? = null, transport: okhttp3.Interceptor? = null) :
        this(origin, TuiVozApi(origin.value, tokenStore, transport = transport))

    @androidx.annotation.VisibleForTesting
    constructor(origin: String, tokenStore: SessionTokenStore? = null) : this(
        ApiOrigin.fromBuild(origin),
        TuiVozApi(origin, tokenStore, fixture = ApiOrigin.fromBuild(origin).host in setOf("localhost", "127.0.0.1", "::1"))
    )

    /** Scoped SWR reads for forum lists, thread pages and the reaction catalog. */
    suspend fun cachedThreads(
        page: Int = 1,
        order: String = "post_date",
        force: Boolean = false,
        onCached: suspend (payload: String, stale: Boolean) -> Unit = { _, _ -> }
    ): ReadCacheRepository.LoadResult = readCached(
        viewerCacheScope(), CacheKind.THREAD_LIST, "forum:latest", page, force, onCached
    ) { threads(page, order) }

    suspend fun cachedNodeThreads(
        node: ForumEntry,
        page: Int,
        force: Boolean = false,
        onCached: suspend (payload: String, stale: Boolean) -> Unit = { _, _ -> }
    ): ReadCacheRepository.LoadResult = readCached(
        viewerCacheScope(), CacheKind.THREAD_LIST, "forum:${node.id}", page, force, onCached
    ) { nodeThreads(node, page) }

    suspend fun cachedThread(
        id: Long,
        page: Int = 1,
        force: Boolean = false,
        onCached: suspend (payload: String, stale: Boolean) -> Unit = { _, _ -> }
    ): ReadCacheRepository.LoadResult = readCached(
        viewerCacheScope(), CacheKind.THREAD_PAGE, id.toString(), page, force, onCached
    ) { thread(id, page) }

    suspend fun cachedReactions(force: Boolean = false): String =
        readCached(publicCacheScope(), CacheKind.REACTION_CATALOG, "catalog", force = force) {
            reactions()
        }.payload

    fun config() = api.call("/api/v1/config")
    fun me() = api.call("/api/v1/me")
    fun hasProfileWriteScope(): Boolean = ApiPayloadReader.text(ApiPayloadReader.root(config()), "scopes").split(Regex("\\s+")).contains("profile_post:write")
    fun stats() = api.call("/api/v1/stats")
    fun appConfig() = api.call("/api/v1/app-config")
    fun reactions() = api.call("/api/v1/reactions")
    fun warnings() = api.call("/api/v1/warnings")
    suspend fun smilies(): Map<String, String> = smilieLock.withLock {
        smilieMap?.let { return@withLock it }
        val cache = readCache
        val raw = if (cache == null || api.retired) withContext(Dispatchers.IO) { api.read("/api/v1/smilies") } else {
            val result = cache.load(
                publicCacheScope(), CacheKind.SMILIES, "map",
                fetch = { withContext(Dispatchers.IO) { api.read("/api/v1/smilies") } }
            )
            result.payload
        }
        StickerRepository.smilieCodes(raw).also { smilieMap = it }
    }
    fun react(id: Long, reactionId: Long) = api.call("/api/v1/posts/$id/react", "POST", mapOf("reaction_id" to reactionId))
    fun reactionUsers(id: Long): List<String> = ApiPayloadReader.rows(api.call("/api/v1/posts/$id/reactions"), "users").mapNotNull {
        (it["username"] as? JsonPrimitive)?.content?.trim()?.takeIf { name -> name.isNotEmpty() && name.length <= 120 && !name.any(Char::isISOControl) }
    }.distinct().take(500)
    fun reportPost(id: Long, message: String) = api.call("/api/v1/posts/$id/report", "POST", mapOf("message" to message))
    fun warnPost(id: Long, definitionId: Long) = api.call("/api/v1/posts/$id/warn", "POST", mapOf("warning_definition_id" to definitionId))
    fun updateThread(id: Long, fields: Map<String, Any?>) = api.call("/api/v1/threads/$id", "POST", fields)
    fun moveThread(id: Long, nodeId: Long, alert: Boolean = false) = api.call("/api/v1/threads/$id/move", "POST", mapOf("target_node_id" to nodeId, "starter_alert" to alert))
    fun deleteThread(id: Long, options: Map<String, Any?> = emptyMap()) = api.call("/api/v1/threads/$id", "DELETE", options)
    fun markThreadRead(id: Long, date: Long) = api.call("/api/v1/threads/$id/mark-read", "POST", mapOf("date" to date))
    fun markConversationRead(id: Long, date: Long) = api.call("/api/v1/conversations/$id/mark-read", "POST", mapOf("date" to date))
    fun conversationMessage(id: Long) = api.call("/api/v1/conversation-messages/$id")
    fun editConversationMessage(id: Long, message: String) = api.call("/api/v1/conversation-messages/$id", "POST", mapOf("message" to message))
    fun searchResults(id: Long, page: Int = 1) = api.call("/api/v1/search/$id", values = mapOf("page" to page))
    fun searchOlder(id: Long, before: Long) = api.call("/api/v1/search/$id/older", "POST", mapOf("before" to before))
    fun profileComments(id: Long, page: Int = 1) = api.call("/api/v1/profile-posts/$id/comments", values = mapOf("page" to page))
    fun profileComment(id: Long) = api.call("/api/v1/profile-post-comments/$id")
    fun imgurAlbum(id: String) = api.call("/api/v1/imgur/album/" + java.net.URLEncoder.encode(id, "UTF-8") + "/images")
    fun signals(events: List<Map<String, Any?>>) = api.call("/api/v1/signals", "POST", mapOf("events" to events))
    val readingSignals = ReadingSignals(send = { events -> signals(events) })
    internal fun retireSignals() = readingSignals.clear()
    fun douyin(url: String) = api.call("/api/v1/douyin", values = mapOf("url" to url))
    fun oembed(site: String, key: String) = api.call("/api/v1/oembed", values = mapOf("site" to site, "key" to key))
    fun pikUpload(prepared: vn.tuivoz.app.data.media.PikPreparedImage): String = api.upload(
        "/api/v1/pik/upload",
        mapOf("hash" to prepared.hash, "format" to prepared.format, "name" to prepared.name),
        prepared.fileName, prepared.bytes, prepared.mimeType, "file"
    )
    suspend fun pikUploadCancellable(prepared: vn.tuivoz.app.data.media.PikPreparedImage): String = api.uploadCancellable(
        "/api/v1/pik/upload",
        mapOf("hash" to prepared.hash, "format" to prepared.format, "name" to prepared.name),
        prepared.fileName, prepared.bytes, prepared.mimeType, "file"
    )
    fun pikUpload(hash: String, format: String, name: String, fileName: String, bytes: ByteArray, mimeType: String): String = api.upload(
        "/api/v1/pik/upload", mapOf("hash" to hash, "format" to format, "name" to name.take(120)),
        fileName, bytes, mimeType, "file"
    )
    suspend fun pikUploadCancellable(hash: String, format: String, name: String, fileName: String, bytes: ByteArray, mimeType: String): String = api.uploadCancellable(
        "/api/v1/pik/upload", mapOf("hash" to hash, "format" to format, "name" to name.take(120)),
        fileName, bytes, mimeType, "file"
    )

    fun attachmentUrl(id: Long, name: String? = null) = "$origin/api/attachment-download?" + api.query(mapOf("id" to id, "name" to name))
    fun nodes() = api.call("/api/v1/nodes")
    fun nodeEntries() = ApiPayloadReader.nodeTree(nodes())
    fun nodeThreads(node: ForumEntry, page: Int) = when (node.type) {
        "Forum" -> forumThreads(node.id, page)
        "SearchForum" -> api.call("/api/v1/search-forums/${node.id}/threads", values = mapOf("page" to page))
        else -> error("Đây là nhóm chuyên mục, không phải diễn đàn.")
    }
    fun searchForum(id: Long) = api.call("/api/v1/search-forums/$id")
    fun forum(id: Long) = api.call("/api/v1/forums/$id")
    fun forumThreads(id: Long, page: Int = 1) = api.call("/api/v1/forums/$id/threads", values = mapOf("page" to page))
    fun threads(page: Int = 1, order: String = "post_date") = api.call("/api/v1/threads", values = mapOf("page" to page, "order" to order))
    fun threadEntries(page: Int = 1) = ApiPayloadReader.threads(threads(page))
    fun thread(id: Long, page: Int = 1) = api.call("/api/v1/threads/$id", values = mapOf("page" to page))
    fun threadMeta(id: Long) = api.call("/api/v1/threads/$id/meta")
    fun threadPosts(id: Long, page: Int = 1) = api.call("/api/v1/threads/$id/posts", values = mapOf("page" to page))
    fun postEntries(id: Long, page: Int = 1) = ApiPayloadReader.posts(threadPosts(id, page))
    fun post(id: Long) = api.call("/api/v1/posts/$id")
    fun createThread(nodeId: Long, title: String, message: String, prefixId: Long? = null, attachmentKey: String? = null) = api.call("/api/v1/threads", "POST", mapOf("node_id" to nodeId, "title" to title, "message" to message, "prefix_id" to prefixId, "attachment_key" to attachmentKey))
    fun createPost(threadId: Long, message: String, attachmentKey: String? = null) = api.call("/api/v1/posts", "POST", mapOf("thread_id" to threadId, "message" to message, "attachment_key" to attachmentKey))
    fun editPost(id: Long, message: String, attachmentKey: String? = null) = api.call("/api/v1/posts/$id", "POST", mapOf("message" to message, "attachment_key" to attachmentKey))
    fun deletePost(id: Long) = api.call("/api/v1/posts/$id", "DELETE")
    fun search(query: String) = api.call("/api/v1/search", "POST", mapOf("keywords" to query, "search_type" to "post", "order" to "date"))
    fun searchMember(userId: Long, content: String? = "post") = api.call("/api/v1/search/member", "POST", mapOf("user_id" to userId, "content" to content))
    fun createSearch(query: String, member: Boolean): Long {
        val term = query.trim(); require(term.isNotEmpty()) { "Nhập nội dung tìm kiếm." }
        val created = if (!member) search(term) else {
            val id = term.toLongOrNull()?.takeIf { it > 0 } ?: run {
                val found = findUser(term)
                val exact = ApiPayloadReader.root(found)["exact"] as? JsonObject ?: ApiPayloadReader.rows(found, "users").firstOrNull { ApiPayloadReader.text(it, "username").equals(term, true) }
                requireNotNull(exact?.let { ApiPayloadReader.id(it, "user_id") }) { "Không tìm thấy thành viên." }
            }
            searchMember(id)
        }
        val root = ApiPayloadReader.root(created); val result = root["search"] as? JsonObject ?: root
        return requireNotNull(ApiPayloadReader.id(result, "search_id")) { "Máy chủ không trả mã tìm kiếm." }
    }
    fun user(id: Long) = api.call("/api/v1/users/$id")
    fun findUser(username: String) = api.call("/api/v1/users/find", values = mapOf("username" to username))
    fun profilePosts(userId: Long, page: Int = 1) = api.call("/api/v1/users/$userId/profile-posts", values = mapOf("page" to page))
    private val verdictLock = Mutex(); private val verdicts = linkedMapOf<Long, Pair<Long, Boolean>>()
    suspend fun isBanned(userId: Long): Boolean = verdictLock.withLock {
        val now = System.currentTimeMillis(); verdicts[userId]?.let { (time, value) -> if (now - time in 0 until 604_800_000L) return@withLock value }
        val banned = try { api.read("/api/v1/users/$userId/profile-posts", mapOf("page" to 1)); false } catch (error: ApiError) {
            when (error.code) { "this_users_profile_is_not_available" -> true; "member_limits_viewing_profile" -> false; else -> throw error }
        }
        if (verdicts.size >= 500) verdicts.remove(verdicts.keys.first()); verdicts[userId] = now to banned; banned
    }
    fun profilePost(id: Long, page: Int = 1) = api.call("/api/v1/profile-posts/$id", values = mapOf("page" to page))
    fun createProfilePost(userId: Long, message: String) = api.call("/api/v1/profile-posts", "POST", mapOf("user_id" to userId, "message" to message))
    fun createProfileComment(postId: Long, message: String) = api.call("/api/v1/profile-posts/$postId/comments", "POST", mapOf("message" to message))
    fun alerts(page: Int = 1) = api.call("/api/v1/alerts", values = mapOf("page" to page))
    fun alert(id: Long) = api.call("/api/v1/alerts/$id")
    fun markAlertRead(id: Long, read: Boolean = true) = api.call("/api/v1/alerts/$id/mark", "POST", mapOf("read" to read))
    fun conversations(page: Int = 1, unread: Boolean? = null) = api.call("/api/v1/conversations", values = mapOf("page" to page, "unread" to unread))
    fun conversation(id: Long, page: Int = 1) = api.call("/api/v1/conversations/$id", values = mapOf("page" to page))
    fun conversationMessages(id: Long, page: Int = 1) = api.call("/api/v1/conversations/$id/messages", values = mapOf("page" to page))
    fun createConversation(recipients: List<Long>, title: String, message: String) = api.call("/api/v1/conversations", "POST", mapOf("recipient_ids" to recipients, "title" to title, "message" to message))
    fun replyConversation(id: Long, message: String) = api.call("/api/v1/conversation-messages", "POST", mapOf("conversation_id" to id, "message" to message))
    fun leaveConversation(id: Long) = api.call("/api/v1/conversations/$id", "DELETE")
    fun unreadAlerts() = api.call("/api/v1/alerts", values = mapOf("unread" to 1))
    fun unreadConversations() = api.call("/api/v1/conversations", values = mapOf("unread" to 1))
    fun bookmarks(page: Int = 1) = api.call("/api/v1/bookmarks", values = mapOf("page" to page))
    fun watched(page: Int = 1) = api.call("/api/v1/watched", values = mapOf("page" to page))
    fun watchThread(id: Long, watch: Boolean) = api.call("/api/v1/threads/$id/watch", "POST", mapOf("watch" to watch))
    fun bookmarkPost(id: Long, bookmark: Boolean) = api.call("/api/v1/posts/$id/bookmark", "POST", mapOf("bookmark" to bookmark))
    fun attachmentKey(context: Map<String, Any?> = emptyMap()) = api.call("/api/v1/attachments/key", "POST", mapOf("context" to context))
    fun composerAttachmentKey(kind: String, destination: Long): String {
        val field = when (kind) { "reply" -> "thread_id"; "editPost" -> "post_id"; "thread" -> "node_id"; else -> error("Đích không hỗ trợ đính kèm.") }
        return attachmentKey(mapOf(field to destination))
    }
    fun uploadAttachment(key: String, name: String, mimeType: String, bytes: ByteArray) = api.upload("/api/v1/attachments", mapOf("key" to key), name, bytes, mimeType, "attachment")
    suspend fun uploadAttachmentCancellable(key: String, name: String, mimeType: String, bytes: ByteArray) = api.uploadCancellable("/api/v1/attachments", mapOf("key" to key), name, bytes, mimeType, "attachment")
    fun deleteAttachment(id: Long, key: String? = null) = api.call("/api/v1/attachments/$id", "DELETE", mapOf("key" to key))
    fun attachmentMetadata(id: Long) = api.call("/api/v1/attachments/$id")
    private val smilieLock = Mutex(); private var smilieMap: Map<String, String>? = null
}
