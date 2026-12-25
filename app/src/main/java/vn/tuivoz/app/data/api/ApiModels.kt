/** Minimal typed API and session payload models. */
package vn.tuivoz.app.data.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable data class OAuthConfig(
    val siteUrl: String,
    val clientId: String,
    val redirectUri: String,
    val scopes: String = "",
    val authorizeUrl: String,
    val apiBaseUrl: String = "",
    val directAuthorizeUrl: String = ""
)
@Serializable data class SessionStatus(
    val loggedIn: Boolean = false,
    val me: Account? = null,
    val accounts: List<Account> = emptyList(),
    val token: String? = null,
    val loggedOut: Boolean = false,
    @kotlinx.serialization.Transient val verified: Boolean = true
)
@Serializable data class Account(@SerialName("user_id") val userId: Long, val username: String = "", @SerialName("can_warn") val canWarn: Boolean = false)

data class ForumEntry(
    val id: Long, val title: String, val description: String = "",
    val type: String = "Forum", val parent: Long? = null, val depth: Int = 0,
    val canCreate: Boolean = false, val canUpload: Boolean = false,
    val displayInList: Boolean = true
)
data class ThreadEntry(
    val id: Long, val title: String, val author: String = "", val snippet: String = "",
    val filterFields: Map<String, String> = emptyMap(), val unread: Boolean? = null,
    val sticky: Boolean? = null, val open: Boolean? = null, val prefix: String? = null,
    val forum: String? = null, val date: Long? = null, val lastDate: Long? = null,
    val lastAuthor: String? = null, val prefixId: Long? = null, val lastAuthorId: Long? = null
)
data class PostEntry(
    val id: Long, val author: String, val message: String, val filterFields: Map<String, String> = emptyMap(),
    val date: Long? = null, val position: Int? = null, val edited: Long? = null,
    val actions: PostActionFields = PostActionFields()
)
data class PostActionFields(
    val author: Long? = null,
    val originalMessage: String? = null,
    val canReact: Boolean? = null,
    val canBookmark: Boolean? = null,
    val canReport: Boolean? = null,
    val canEdit: Boolean? = null,
    val canDelete: Boolean? = null,
    val bookmarked: Boolean? = null,
    val reaction: Long? = null,
    val reactionKnown: Boolean = false,
    val reactionCounts: Map<Long, Int> = emptyMap()
)
data class PostingRules(val prefixes: Map<Long, String>, val required: Boolean, val webOnly: Boolean) {
    fun accepts(prefix: Long?) = !webOnly && if (prefix == null) !required else prefix in prefixes
}
data class ReactionEntry(val id: Long, val title: String, val emoji: String = "")

internal data class InboxIdentity(val name: String? = null, val avatar: String? = null, val others: Int = 0)

internal data class InboxParticipants(
    val actor: InboxIdentity,
    val starterId: Long?,
    val recipients: Map<Long, String?>,
    val conversation: Boolean,
    val unread: Boolean?
) {
    fun identity(viewerId: Long?): InboxIdentity {
        if (!conversation) return actor
        if (viewerId == null || viewerId <= 0 || starterId == null) return InboxIdentity()
        val peers = recipients.keys.filter { it != viewerId }.sorted()
        if (starterId != viewerId) return actor.copy(
            name = actor.name ?: recipients[starterId],
            others = peers.count { it != starterId }
        )
        val peer = peers.firstOrNull() ?: return InboxIdentity()
        return InboxIdentity(recipients[peer], ApiPayloadReader.inboxStubAvatar(peer), peers.size - 1)
    }
}

object ApiPayloadReader {
    private val json = Json { ignoreUnknownKeys = true }
    fun root(raw: String): JsonObject = json.parseToJsonElement(raw).jsonObject
    fun rows(raw: String, vararg names: String): List<JsonObject> = objects(raw, names.toSet())
    fun rows(root: JsonElement, vararg names: String): List<JsonObject> = objects(root, names.toSet())

    fun linkedRows(raw: String, collection: String, nested: String): List<JsonObject> =
        linkedRows(parse(raw), collection, nested)

    fun linkedRows(root: JsonElement?, collection: String, nested: String): List<JsonObject> =
        objects(root, setOf(collection)).map { wrapper ->
            val row = wrapper[nested] as? JsonObject ?: wrapper
            val thread = (row["Thread"] ?: wrapper["Thread"]) as? JsonObject
            val titleOwner = listOfNotNull(row, thread, wrapper).firstOrNull { it.label("title") != null } ?: row
            JsonObject(buildMap {
                putAll(wrapper)
                putAll(row)
                titleOwner["title"]?.let { put("title", it) }
                remove("prefix")
                remove("prefix_id")
                prefixLabel(titleOwner)?.let { put("prefix", JsonPrimitive(it)) }
                prefixId(titleOwner)?.let { put("prefix_id", JsonPrimitive(it)) }
            })
        }

    fun detail(root: JsonObject, key: String): JsonObject? {
        (root[key] as? JsonObject ?: root[key.replaceFirstChar(Char::uppercaseChar)] as? JsonObject)?.let { return it }
        for (wrapper in listOf("data", "results")) {
            (root[wrapper] as? JsonObject)?.let { detail(it, key) }?.let { return it }
        }
        return null
    }
    fun text(row: JsonObject, key: String): String = (row[key] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
    fun id(row: JsonObject, key: String): Long? = text(row, key).toLongOrNull()?.takeIf { it > 0 }
    fun avatar(row: JsonObject): String? {
        val user = row["User"] as? JsonObject ?: row["user"] as? JsonObject ?: row
        val urls = user["avatar_urls"] as? JsonObject ?: return null
        return listOf("m", "s", "l", "h", "o").firstNotNullOfOrNull { size ->
            text(urls, size).takeIf { value ->
                runCatching {
                    val uri = java.net.URI(value)
                    uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null
                }.getOrDefault(false)
            }
        }
    }

    internal fun inboxStubAvatar(id: Long) = "https://data.voz.vn/avatars/s/${id / 1000}/$id.jpg"

    internal fun inboxParticipants(row: JsonObject, conversation: Boolean): InboxParticipants {
        val user = if (conversation) row["Starter"] as? JsonObject ?: row["starter"] as? JsonObject
            else row["User"] as? JsonObject ?: row["user"] as? JsonObject
        val nestedId = user?.let { id(it, "user_id") }
        val rowId = id(row, "user_id")
        val sameActor = nestedId == null || rowId == null || nestedId == rowId
        val actorId = nestedId ?: rowId
        val name = user?.label("username")?.takeUnless { it.equals("null", ignoreCase = true) }
            ?: row.label("username")?.takeUnless { !sameActor || it.equals("null", ignoreCase = true) }
        val image = when {
            user != null && "avatar_urls" in user -> avatar(user)
            sameActor && "avatar_urls" in row -> avatar(JsonObject(mapOf("avatar_urls" to row.getValue("avatar_urls"))))
            conversation && actorId != null && (user == null || user.keys.all { it == "user_id" || it == "username" }) ->
                inboxStubAvatar(actorId)
            else -> null
        }
        val recipients = (row["recipients"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            key.toLongOrNull()?.takeIf { it > 0 }?.let { recipient ->
                recipient to (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                    ?.takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
            }
        }.toMap()
        val unread = if (conversation) when (text(row, "is_unread")) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        } else if (row["read_date"] == JsonNull) true
            else text(row, "read_date").toLongOrNull()?.takeIf { it >= 0 }?.let { it == 0L }
        return InboxParticipants(InboxIdentity(name, image), actorId, recipients, conversation, unread)
    }
    fun entries(raw: String, keys: Set<String>, idKeys: Set<String>, titleKeys: Set<String>): List<ForumEntry> =
        entries(parse(raw), keys, idKeys, titleKeys)

    private fun entries(root: JsonElement?, keys: Set<String>, idKeys: Set<String>, titleKeys: Set<String>): List<ForumEntry> = objects(root, keys).mapNotNull { row ->
        val id = idKeys.firstNotNullOfOrNull { row[it]?.primitiveText()?.toLongOrNull() } ?: return@mapNotNull null
        val title = titleKeys.firstNotNullOfOrNull { row[it]?.primitiveText() }.orEmpty()
        val data = row["type_data"] as? JsonObject
        val displayFlag = (row["display_in_list"] ?: data?.get("display_in_list"))?.primitiveText()
        ForumEntry(id, title, text(row, "description"), text(row, "node_type_id"), id(row, "parent_node_id"),
            canCreate = data?.let { text(it, "can_create_thread") } == "true",
            canUpload = data?.let { text(it, "can_upload_attachment") } == "true",
            displayInList = displayFlag?.toBooleanStrictOrNull() != false)
    }
    fun nodeTree(raw: String): List<ForumEntry> = nodeTree(parse(raw))
    fun nodeTree(root: JsonElement?): List<ForumEntry> {
        var nodes = entries(root, setOf("nodes"), setOf("node_id"), setOf("title"))
        val treeMap = (root as? JsonObject)?.get("tree_map") as? JsonObject
        val mappedOrder = mutableMapOf<Long, Int>()
        val derivedParent = mutableMapOf<Long, Long>()
        if (treeMap != null) {
            var order = 0
            treeMap.forEach { (parentKey, value) ->
                val parent = parentKey.toLongOrNull()?.takeIf { it > 0 }
                (value as? JsonArray)?.forEach { element ->
                    val childId = (element as? JsonPrimitive)?.content?.trim()?.toLongOrNull() ?: return@forEach
                    mappedOrder[childId] = order++
                    if (parent != null) derivedParent[childId] = parent
                }
            }
        }
        if (derivedParent.isNotEmpty()) {
            nodes = nodes.map { node ->
                val parent = node.parent ?: derivedParent[node.id]
                if (parent == node.parent) node else node.copy(parent = parent)
            }
        }
        val children = nodes.groupBy { it.parent }
        val orderedChildren = if (mappedOrder.isEmpty()) children else children.mapValues { (_, list) ->
            list.sortedBy { mappedOrder[it.id] ?: Int.MAX_VALUE }
        }
        val ids = nodes.mapTo(hashSetOf()) { it.id }
        val visited = hashSetOf<Long>()
        val result = mutableListOf<ForumEntry>()
        fun visit(node: ForumEntry, depth: Int) {
            if (!visited.add(node.id) || depth > 32) return
            result.add(node.copy(depth = depth))
            orderedChildren[node.id]?.forEach { visit(it, depth + 1) }
        }
        val roots = nodes.filter { it.parent !in ids }
        if (mappedOrder.isEmpty()) roots.forEach { visit(it, 0) } else roots.sortedBy { mappedOrder[it.id] ?: Int.MAX_VALUE }.forEach { visit(it, 0) }
        return result
    }
    fun forumNodes(raw: String): List<ForumEntry> = objects(raw, setOf("nodes", "data")).mapNotNull { row ->
        if (row["node_type_id"]?.primitiveText() != "Forum") return@mapNotNull null
        val id = listOf("node_id", "nodeId", "id").firstNotNullOfOrNull { row[it]?.primitiveText()?.toLongOrNull() } ?: return@mapNotNull null
        ForumEntry(id, row["title"]?.primitiveText().orEmpty(), row["description"]?.primitiveText().orEmpty())
    }
    private fun JsonObject.label(key: String) = (get(key) as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

    fun postingRules(raw: String): PostingRules {
        val forum = root(raw)["forum"] as? JsonObject ?: error("Thiếu chuyên mục")
        val data = forum["type_data"] as? JsonObject ?: error("Thiếu quy định đăng bài")
        val prefixes = (data["prefixes"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull {
            if (text(it, "is_usable") == "false") return@mapNotNull null
            (id(it, "prefix_id") ?: return@mapNotNull null) to (it.label("title") ?: return@mapNotNull null)
        }.toMap()
        val required = data["require_prefix"]?.jsonPrimitive?.content?.toBooleanStrict() ?: false
        val custom = when (val fields = data["custom_fields"]) {
            null, kotlinx.serialization.json.JsonNull -> false
            is JsonArray -> fields.isNotEmpty()
            is JsonObject -> fields.isNotEmpty()
            else -> true
        }
        return PostingRules(prefixes, required, custom || (required && prefixes.isEmpty()) ||
            (data["min_tags"]?.jsonPrimitive?.content?.toInt() ?: 0) > 0)
    }

    fun prefixLabel(row: JsonObject): String? = row.label("prefix")
    fun prefixId(row: JsonObject): Long? = id(row, "prefix_id").takeIf { prefixLabel(row) != null }

    fun threads(raw: String, includePins: Boolean = true): List<ThreadEntry> = threads(parse(raw), includePins)
    fun threads(root: JsonElement?, includePins: Boolean = true): List<ThreadEntry> {
        val pinned = if (includePins) objects(root, setOf("sticky")) else emptyList()
        return (pinned + objects(root, setOf("threads", "results", "data"))).mapIndexedNotNull { index, row ->
            threadEntry(row, pinned = index < pinned.size)
        }.distinctBy { it.id }
    }

    fun threadEntry(wrapper: JsonObject, pinned: Boolean = false, fallbackId: Long? = null): ThreadEntry? {
        val nested = wrapper["Thread"] as? JsonObject ?: wrapper["thread"] as? JsonObject
        val row = if (wrapper.label("title") == null) nested ?: wrapper else wrapper
        val id = id(row, "thread_id") ?: fallbackId ?: id(row, "id") ?: return null
        val fields = filterFields(row)
        return ThreadEntry(id, row.label("title").orEmpty(), fields["username"].orEmpty(), row.label("message").orEmpty(), fields,
            text(row, "is_unread").toBooleanStrictOrNull(), if (pinned) true else text(row, "sticky").toBooleanStrictOrNull(),
            text(row, "discussion_open").toBooleanStrictOrNull(), prefixLabel(row), (row["Forum"] as? JsonObject)?.label("title"),
            id(row, "post_date"), id(row, "last_post_date") ?: nested?.let { id(it, "last_post_date") },
            row.label("last_post_username") ?: nested?.label("last_post_username"), prefixId(row),
            id(row, "last_post_user_id") ?: nested?.let { id(it, "last_post_user_id") })
    }

    fun posts(raw: String): List<PostEntry> = posts(parse(raw))
    fun posts(root: JsonElement?): List<PostEntry> = objects(root, setOf("posts", "messages", "data")).mapNotNull { wrapper ->
        postEntry(wrapper["Post"] as? JsonObject ?: wrapper)
    }

    fun postEntry(row: JsonObject): PostEntry? {
        val id = listOf("post_id", "message_id", "id").firstNotNullOfOrNull { row[it]?.primitiveText()?.toLongOrNull() } ?: return null
        val message = row["message"] ?: row["message_parsed"] ?: row["message_html"]
        val fields = filterFields(row)
        return PostEntry(id, fields["username"].orEmpty(), message?.primitiveText().orEmpty(), fields,
            id(row, "post_date"), text(row, "position").toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE },
            id(row, "last_edit_date"), postActions(row))
    }

    fun postActions(row: JsonObject): PostActionFields {
        fun flag(key: String) = text(row, key).toBooleanStrictOrNull()
        val reaction = text(row, "visitor_reaction_id").toLongOrNull()?.takeIf { it >= 0 }
        return PostActionFields(
            author = id(row, "user_id") ?: (row["User"] as? JsonObject)?.let { id(it, "user_id") },
            originalMessage = (row["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            canReact = flag("can_react"), canBookmark = flag("can_bookmark"), canReport = flag("can_report"),
            canEdit = flag("can_edit"), canDelete = flag("can_soft_delete"), bookmarked = flag("is_bookmarked"),
            reaction = reaction?.takeIf { it > 0 }, reactionKnown = reaction != null || row["visitor_reaction_id"] == JsonNull,
            reactionCounts = reactionCounts(row["reaction_counts"])
        )
    }
    internal fun reactionCounts(value: JsonElement?): Map<Long, Int> {
        val objectValue = value as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((key, raw) in objectValue) {
                val reactionId = key.trim().toLongOrNull()?.takeIf { it > 0 } ?: continue
                val textValue = (raw as? JsonPrimitive)?.takeIf { !it.isString || it.content.isNotBlank() }?.content?.trim() ?: continue
                val count = textValue.toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() } ?: continue
                put(reactionId, count.toInt())
            }
        }
    }
    fun forumTitle(row: JsonObject?): String? = row?.let {
        listOf("Forum", "forum").firstNotNullOfOrNull { key ->
            val forum = it[key] as? JsonObject ?: return@firstNotNullOfOrNull null
            forum.label("title")
        }
    }
    fun filterFields(row: JsonObject): Map<String, String> {
        val user = row["User"] as? JsonObject ?: row["user"] as? JsonObject ?: row
        val username = user["username"]?.primitiveText() ?: row["username"]?.primitiveText()
        val score = user["reaction_score"]?.primitiveText() ?: row["reaction_score"]?.primitiveText()
        val count = user["message_count"]?.primitiveText() ?: row["message_count"]?.primitiveText()
        val fields = buildMap {
            avatar(user)?.let { put("avatar_url", it) }
            (id(user, "user_id") ?: id(row, "user_id"))?.let { put("user_id", it.toString()) }
            for (key in listOf("reply_count", "view_count")) text(row, key).toLongOrNull()?.let { put(key, it.toString()) }
            if (text(user, "is_banned") == "true") put("is_banned", "true")
            username?.let { put("username", it) }
            (user["register_date"]?.primitiveText() ?: row["register_date"]?.primitiveText())?.let { put("register_date", it) }
            score?.let { put("reaction_score", it) }
            count?.let { put("message_count", it) }
            val scoreNumber = score?.toDoubleOrNull()
            val countNumber = count?.toDoubleOrNull()
            if (scoreNumber != null && countNumber != null && countNumber > 0 && scoreNumber.isFinite() && countNumber.isFinite()) {
                put("react_ratio", ((scoreNumber / countNumber) * 100).toString())
            }
        }
        return fields
    }
    fun reactions(raw: String): List<ReactionEntry> = objects(raw, setOf("reactions", "Reaction", "data")).mapNotNull { row ->
        if (text(row, "active") != "true") return@mapNotNull null
        val id = listOf("reaction_id", "id").firstNotNullOfOrNull { row[it]?.primitiveText()?.toLongOrNull() } ?: return@mapNotNull null
        val title = listOf("title", "reaction_title", "name").firstNotNullOfOrNull { row[it]?.primitiveText() }.orEmpty()
        ReactionEntry(id, title, reactionVisual(row))
    }
    private fun reactionVisual(row: JsonObject): String {
        for (key in listOf("image_url", "emoji", "image")) {
            when (val value = row[key]) {
                is JsonPrimitive -> value.primitiveText()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
                is JsonObject -> listOf("url", "src", "image_url", "content")
                    .firstNotNullOfOrNull { nested -> (value[nested] as? JsonPrimitive)?.primitiveText()?.trim()?.takeIf { it.isNotEmpty() } }
                    ?.let { return it }
                else -> Unit
            }
        }
        return ""
    }
    fun paginationTotal(raw: String): Int = paginationTotal(parse(raw))
    fun paginationTotal(root: JsonElement?): Int = pagination(root)?.get("total")?.primitiveText()?.toIntOrNull() ?: 0
    fun lastPage(raw: String): Int = lastPage(parse(raw))
    fun lastPage(root: JsonElement?): Int {
        val page = pagination(root)
        return (page?.get("last_page") ?: page?.get("lastPage"))?.primitiveText()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    }
    fun pagination(root: JsonElement?): JsonObject? = (root as? JsonObject)?.let { detail(it, "pagination") }

    private fun parse(raw: String) = runCatching { json.parseToJsonElement(raw) }.getOrNull()
    private fun objects(raw: String, names: Set<String>): List<JsonObject> = objects(parse(raw), names)
    private fun objects(root: JsonElement?, names: Set<String>): List<JsonObject> {
        if (root == null) return emptyList()
        fun find(element: JsonElement): JsonArray? {
            if (element is JsonObject) {
                for ((key, value) in element) if (key in names && value is JsonArray) return value
                for (value in element.values) find(value)?.let { return it }
            } else if (element is JsonArray) for (value in element) find(value)?.let { return it }
            return null
        }
        return find(root)?.mapNotNull { it as? JsonObject }.orEmpty()
    }
    private fun JsonElement.primitiveText() = runCatching { jsonPrimitive.content }.getOrNull()
}
