/** Pure forum directory eligibility, default-slot resolution, identities and row presentation. */
package vn.tuivoz.app.ui.navigation

import java.text.Normalizer
import java.util.Locale
import vn.tuivoz.app.data.api.ForumEntry
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.preferences.ForumHomePreferences

const val DEFAULT_NEWS_FORUM_ID = 33L
const val DEFAULT_CHAT_FORUM_ID = 17L
const val DEFAULT_NEWS_TITLE = "Điểm báo"
const val DEFAULT_CHAT_TITLE = "Chuyện trò linh tinh"
const val DEFAULT_CHAT_SHORT_LABEL = "Linh tinh"
const val CHOOSE_FORUM_LABEL = "Chọn mục"
const val LOADING_FORUM_LABEL = "Đang tải…"
const val FORUMS_SECTION_KEY = "forums"
const val LATEST_SECTION_KEY = "latest"
const val INBOX_SECTION_KEY = "inbox"
const val BOARD_SECTION_PREFIX = "board:"

enum class ForumPresentation { STANDARD, NEWS, CHAT }

enum class ForumSlotState { LOADING, RESOLVED, UNAVAILABLE }

enum class ForumSlotOrigin { DEFAULT, EXPLICIT }

data class ForumDefault(val id: Long, val title: String, val shortLabel: String)

val DEFAULT_FORUMS = listOf(
    ForumDefault(DEFAULT_NEWS_FORUM_ID, DEFAULT_NEWS_TITLE, DEFAULT_NEWS_TITLE),
    ForumDefault(DEFAULT_CHAT_FORUM_ID, DEFAULT_CHAT_TITLE, DEFAULT_CHAT_SHORT_LABEL)
)

data class ForumSlot(
    val position: Int,
    val state: ForumSlotState,
    val forum: ForumEntry? = null,
    val requestedId: Long? = null,
    val origin: ForumSlotOrigin? = null,
    val identity: ForumPresentation = ForumPresentation.STANDARD,
    val key: String,
    val label: String,
    val title: String,
    val accessibilityLabel: String
) {
    val forumId: Long? get() = forum?.id
    val resolved: Boolean get() = state == ForumSlotState.RESOLVED && forum != null
}

fun boardSectionKey(forumId: Long): String = "$BOARD_SECTION_PREFIX$forumId"

fun normalizeForumTitle(value: String): String {
    val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT)
        .replace('đ', 'd')
    val stripped = buildString(decomposed.length) {
        var lastSpace = false
        for (ch in decomposed) {
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(ch) == Character.COMBINING_SPACING_MARK.toInt()
            ) continue
            val whitespace = ch.isWhitespace()
            if (whitespace) {
                if (!lastSpace && isNotEmpty()) append(' ')
                lastSpace = true
                continue
            }
            lastSpace = false
            append(ch)
        }
    }
    val trimmed = stripped.trim().trim { ch ->
        ch.isWhitespace() || Character.getType(ch) in setOf(
            Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(), Character.OTHER_SYMBOL.toInt()
        ) || ch in "™®©"
    }
    return trimmed.trim().replace(Regex("\\s+"), " ")
}

fun isEligibleForum(node: ForumEntry): Boolean =
    node.id > 0 && node.title.isNotBlank() && node.displayInList &&
        (node.type == "Forum" || node.type == "SearchForum")

fun eligibleForums(nodes: List<ForumEntry>): List<ForumEntry> =
    nodes.filter(::isEligibleForum)

fun forumPresentation(forumId: Long?, title: String?): ForumPresentation {
    if (forumId == DEFAULT_NEWS_FORUM_ID) return ForumPresentation.NEWS
    if (forumId == DEFAULT_CHAT_FORUM_ID) return ForumPresentation.CHAT
    val normalized = title?.let(::normalizeForumTitle)
    return when (normalized) {
        normalizeForumTitle(DEFAULT_NEWS_TITLE) -> ForumPresentation.NEWS
        normalizeForumTitle(DEFAULT_CHAT_TITLE) -> ForumPresentation.CHAT
        else -> ForumPresentation.STANDARD
    }
}

fun forumPresentation(node: ForumEntry?): ForumPresentation =
    forumPresentation(node?.id, node?.title)

fun forumPresentation(slot: ForumSlot): ForumPresentation =
    if (slot.resolved) slot.identity else slot.forum?.let(::forumPresentation) ?: ForumPresentation.STANDARD

private fun ForumEntry.asSlot(
    position: Int,
    origin: ForumSlotOrigin,
    identity: ForumPresentation
): ForumSlot {
    val label = when (identity) {
        ForumPresentation.NEWS -> title.ifBlank { DEFAULT_NEWS_TITLE }
        ForumPresentation.CHAT -> DEFAULT_CHAT_SHORT_LABEL
        ForumPresentation.STANDARD -> title
    }
    return ForumSlot(
        position = position,
        state = ForumSlotState.RESOLVED,
        forum = this,
        requestedId = id,
        origin = origin,
        identity = identity,
        key = boardSectionKey(id),
        label = label,
        title = title,
        accessibilityLabel = title
    )
}

private fun unavailableSlot(
    position: Int,
    requestedId: Long?,
    origin: ForumSlotOrigin
): ForumSlot = ForumSlot(
    position = position,
    state = ForumSlotState.UNAVAILABLE,
    forum = null,
    requestedId = requestedId,
    origin = origin,
    key = "choose:$position",
    label = CHOOSE_FORUM_LABEL,
    title = CHOOSE_FORUM_LABEL,
    accessibilityLabel = "$CHOOSE_FORUM_LABEL vị trí ${position + 1}"
)

private fun loadingSlot(position: Int, requestedId: Long?): ForumSlot = ForumSlot(
    position = position,
    state = ForumSlotState.LOADING,
    forum = null,
    requestedId = requestedId,
    origin = if (requestedId != null) ForumSlotOrigin.EXPLICIT else ForumSlotOrigin.DEFAULT,
    key = "loading:$position",
    label = LOADING_FORUM_LABEL,
    title = LOADING_FORUM_LABEL,
    accessibilityLabel = "Đang tải vị trí ${position + 1}"
)

private fun resolveDefault(
    candidate: ForumDefault,
    eligible: List<ForumEntry>,
    used: Set<Long>
): ForumEntry? {
    val normalized = normalizeForumTitle(candidate.title)
    val known = eligible.firstOrNull { it.id == candidate.id }
    val byId = known?.takeIf { normalizeForumTitle(it.title) == normalized && it.id !in used }
    if (byId != null) return byId
    val matches = eligible.filter { normalizeForumTitle(it.title) == normalized && it.id !in used }
    return matches.singleOrNull()
}

/**
 * Resolve the two configurable middle navigation positions against the live directory.
 * Loading reserves both positions. Explicit live IDs win first; defaults fill remaining
 * positions in order and each forum ID is used at most once.
 */
fun resolveForumSlots(
    nodes: List<ForumEntry>?,
    preferences: ForumHomePreferences,
    loading: Boolean = false
): List<ForumSlot> {
    val normalized = preferences.normalized()
    val explicit = listOf(normalized.firstForumId, normalized.secondForumId)
    if (loading || nodes == null) {
        return explicit.mapIndexed { position, id -> loadingSlot(position, id) }
    }
    val eligible = eligibleForums(nodes)
    val resolved = arrayOfNulls<ForumSlot>(2)
    val used = hashSetOf<Long>()

    explicit.forEachIndexed { position, id ->
        if (id != null) {
            val node = eligible.firstOrNull { it.id == id }
            resolved[position] = if (node != null && used.add(id)) {
                node.asSlot(position, ForumSlotOrigin.EXPLICIT, forumPresentation(node))
            } else {
                unavailableSlot(position, id, ForumSlotOrigin.EXPLICIT)
            }
        }
    }
    explicit.forEachIndexed { position, id ->
        if (id == null) {
            val candidate = DEFAULT_FORUMS[position]
            val node = resolveDefault(candidate, eligible, used)
            resolved[position] = if (node != null && used.add(node.id)) {
                val identity = forumPresentation(node).takeIf { it != ForumPresentation.STANDARD }
                    ?: forumPresentation(candidate.id, candidate.title)
                node.asSlot(position, ForumSlotOrigin.DEFAULT, identity)
            } else {
                unavailableSlot(position, candidate.id, ForumSlotOrigin.DEFAULT)
            }
        }
    }
    return resolved.map { requireNotNull(it) }
}

/**
 * Swap the two displayed middle destinations. Defaults and saved-but-unavailable IDs are
 * materialized as explicit choices so what the editor shows is what moves; while the
 * directory is still loading, saved slot IDs are swapped instead.
 */
fun ForumHomePreferences.swapResolvedSlots(slots: List<ForumSlot>): ForumHomePreferences {
    val ordered = slots.sortedBy { it.position }
    if (ordered.size < 2) return swapSlots()
    val ids = ordered.map { slot ->
        when (slot.state) {
            ForumSlotState.RESOLVED -> slot.forumId
            ForumSlotState.UNAVAILABLE -> slot.requestedId
            ForumSlotState.LOADING -> slotId(slot.position)
        }
    }
    return copy(firstForumId = ids[1], secondForumId = ids[0]).normalized()
}

data class ForumNavItem(
    val position: Int,
    val key: String,
    val label: String,
    val title: String,
    val accessibilityLabel: String,
    val forumId: Long? = null,
    val slot: Int? = null,
    val state: ForumSlotState = ForumSlotState.RESOLVED,
    val presentation: ForumPresentation = ForumPresentation.STANDARD,
    val isHome: Boolean = false,
    val isInbox: Boolean = false
)

/** Four item bar/rail model: Diễn đàn, two resolved/configurable boards, Hộp thư. */
fun forumNavigationDestinations(slots: List<ForumSlot>): List<ForumNavItem> {
    val first = ForumNavItem(
        position = 0, key = FORUMS_SECTION_KEY, label = "Diễn đàn", title = "Diễn đàn",
        accessibilityLabel = "Diễn đàn", isHome = true
    )
    val middle = slots.sortedBy { it.position }.map { slot ->
        ForumNavItem(
            position = slot.position + 1,
            key = slot.key,
            label = slot.label,
            title = slot.title,
            accessibilityLabel = slot.accessibilityLabel,
            forumId = slot.forumId,
            slot = slot.position,
            state = slot.state,
            presentation = slot.identity
        )
    }
    val last = ForumNavItem(
        position = 3, key = INBOX_SECTION_KEY, label = "Hộp thư", title = "Hộp thư",
        accessibilityLabel = "Hộp thư", isInbox = true
    )
    return listOf(first) + middle + last
}

/** Normalize a query the same way forum titles are normalized for literal local matching. */
fun normalizeTopicQuery(query: String): String = normalizeForumTitle(query)

private fun loadedTopicMatchesNormalized(thread: ThreadEntry, needle: String): Boolean {
    if (needle.isEmpty()) return true
    val haystackTitle = normalizeTopicQuery(thread.title)
    val haystackPrefix = thread.prefix?.let(::normalizeTopicQuery).orEmpty()
    return needle in haystackTitle || needle in haystackPrefix
}

/** Match loaded threads in server order, excluding locally hidden/deleted matches. */
fun filterLoadedTopics(
    threads: List<ThreadEntry>,
    query: String,
    excludedIds: Set<Long> = emptySet()
): List<ThreadEntry> {
    val normalizedQuery = normalizeTopicQuery(query)
    return threads.filter { it.id !in excludedIds && loadedTopicMatchesNormalized(it, normalizedQuery) }
}

/** Ordered pinned forums that still exist in the live directory. */
fun availablePinnedForums(nodes: List<ForumEntry>, preferences: ForumHomePreferences): List<ForumEntry> {
    val eligible = eligibleForums(nodes).associateBy { it.id }
    return preferences.pinnedIds.mapNotNull { eligible[it] }.distinctBy { it.id }
}

/** Titles reused by multiple eligible forums so the picker can show parent context. */
fun duplicateForumTitles(nodes: List<ForumEntry>): Set<String> =
    eligibleForums(nodes).groupBy { normalizeForumTitle(it.title) }
        .filterValues { it.size > 1 }.keys
