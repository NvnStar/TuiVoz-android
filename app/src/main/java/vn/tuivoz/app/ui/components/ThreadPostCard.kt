/** TuiVoz-style two-column post card, title header, and pure presentation helpers. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import coil3.compose.AsyncImage
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import vn.tuivoz.app.LocalMediaPreferencesReady
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.api.ReactionEntry
import vn.tuivoz.app.data.preferences.NumberDisplay
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.ui.theme.LocalForumPalette

internal data class AuthorStat(val label: String, val value: String)

private val joinFormatter = DateTimeFormatter.ofPattern("MM/yyyy").withLocale(Locale.forLanguageTag("vi-VN"))

internal fun formatAuthorCount(raw: String?, fullNumbers: String = "off"): String? {
    val value = raw?.trim()?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    return NumberDisplay.format(value.toString(), fullNumbers, "thread")
}

internal fun formatJoinDate(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val instant = value.toLongOrNull()?.takeIf { it > 0 }?.let {
        if (it > 10_000_000_000L) Instant.ofEpochMilli(it) else Instant.ofEpochSecond(it)
    } ?: runCatching { java.time.OffsetDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching {
            java.time.LocalDate.parse(value).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()
        }.getOrNull()
        ?: return null
    return runCatching { instant.atZone(ZoneId.systemDefault()).format(joinFormatter) }.getOrNull()
}

internal fun postAuthorStats(fields: Map<String, String>, fullNumbers: String = "off"): List<AuthorStat> =
    listOfNotNull(
        formatAuthorCount(fields["message_count"], fullNumbers)?.let { AuthorStat("Bài viết", it) },
        formatAuthorCount(fields["reaction_score"], fullNumbers)?.let { AuthorStat("Điểm", it) },
        formatJoinDate(fields["register_date"])?.let { AuthorStat("Tham gia", it) }
    )

internal fun shouldStackAuthor(width: Dp, fontScale: Float, uiSize: Int, postSize: Int = 100): Boolean =
    width < 480.dp || fontScale * maxOf(uiSize, postSize) / 100f > 1.3f

internal fun threadAvatarSize(width: Dp, stacked: Boolean): Dp = when {
    stacked -> 48.dp
    width >= 600.dp -> 80.dp
    else -> 56.dp
}

internal fun threadAuthorRailWidth(avatarSize: Dp): Dp = if (avatarSize >= 72.dp) 112.dp else 92.dp

internal data class LocalReactionState(val reaction: Long?, val counts: Map<Long, Int>) {
    fun after(next: Long?) = LocalReactionState(next, reactionCountsAfter(counts, reaction, next))
}

internal fun reactionCountsAfter(counts: Map<Long, Int>, previous: Long?, next: Long?): Map<Long, Int> {
    val updated = counts.toMutableMap()
    if (previous != null && previous > 0) updated[previous] = ((updated[previous] ?: 0) - 1).coerceAtLeast(0)
    if (next != null && next > 0) updated[next] = (updated[next] ?: 0) + 1
    return updated
}


/** Resolves a reaction image URL through the existing HTTPS/proxy policy; null means safe fallback. */
internal fun reactionImageUrl(entry: ReactionEntry, apiOrigin: ApiOrigin, proxyEnabled: Boolean?): String? {
    val raw = entry.emoji.trim()
    if (raw.isEmpty()) return null
    val absolute = when {
        raw.startsWith("https://", ignoreCase = true) || raw.startsWith("http://", ignoreCase = true) -> raw
        raw.startsWith("/") -> apiOrigin.value + raw
        else -> return null
    }
    return ImageDisplayOptions.source(absolute, apiOrigin, proxyEnabled)
}

internal fun reactionImageSources(entry: ReactionEntry, apiOrigin: ApiOrigin, proxyEnabled: Boolean?): List<String> {
    val primary = reactionImageUrl(entry, apiOrigin, proxyEnabled) ?: return emptyList()
    if (proxyEnabled != false) return listOf(primary)
    val proxied = reactionImageUrl(entry, apiOrigin, true)
    return if (proxied != null && proxied != primary) listOf(primary, proxied) else listOf(primary)
}

internal fun reactionFallbackLabel(entry: ReactionEntry): String {
    val emoji = entry.emoji.trim()
    if (emoji.isNotEmpty() && emoji.none { it.isLetterOrDigit() || it in "/:." } && emoji.codePointCount(0, emoji.length) <= 4) return emoji
    val title = entry.title.trim()
    return title.take(1).uppercase(Locale.ROOT).ifBlank { "?" }
}

@Composable
internal fun ReactionIcon(entry: ReactionEntry, modifier: Modifier = Modifier) {
    val settings = LocalDisplayPreferences.current
    val repository = endpointRepository()
    val proxy = settings.proxyImages.takeIf { LocalMediaPreferencesReady.current }
    val sources = remember(entry, repository.origin, proxy) {
        reactionImageSources(entry, repository.origin, proxy)
    }
    var attempt by remember(sources) { mutableIntStateOf(0) }
    var failed by remember(sources) { mutableStateOf(false) }
    val source = sources.getOrNull(attempt)
    if (source == null || failed) {
        ReactionFallbackIcon(entry, modifier)
        return
    }
    AsyncImage(
        model = rememberScopedImageRequest(source, "reaction"),
        contentDescription = null,
        modifier = modifier,
        onError = {
            if (attempt + 1 < sources.size) attempt += 1 else failed = true
        }
    )
}

internal fun reactionForeground(fill: Color): Color = listOf(Color.Black, Color.White).maxBy {
    vn.tuivoz.app.ui.theme.contrastRatio(it, fill)
}

@Composable
private fun ReactionFallbackIcon(entry: ReactionEntry, modifier: Modifier = Modifier) {
    val hue = (((entry.id * 47L + entry.title.hashCode()) % 360L) + 360L) % 360L
    val color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), .48f, .72f)))
    Box(modifier, contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(6.dp), color = color) {
            Text(
                reactionFallbackLabel(entry),
                modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall,
                color = reactionForeground(color)
            )
        }
    }
}

internal data class PrimaryReactions(
    val up: ReactionEntry?,
    val down: ReactionEntry?,
    val extras: List<ReactionEntry>
) {
    val available: List<ReactionEntry> get() = listOfNotNull(up, down)
}

internal fun selectPrimaryReactions(catalog: List<ReactionEntry>): PrimaryReactions {
    fun normalized(entry: ReactionEntry) = entry.title.trim().lowercase(Locale.ROOT)
    val up = catalog.firstOrNull { normalized(it) == "ưng" } ?: catalog.firstOrNull { it.id == 1L }
    val down = catalog.firstOrNull { normalized(it) == "gạch" && it.id != up?.id }
        ?: catalog.firstOrNull { it.id == 2L && it.id != up?.id }
    val extras = catalog.filter { it.id != up?.id && it.id != down?.id }
    return PrimaryReactions(up, down, extras)
}

@Composable
internal fun ThreadTitleHeader(
    title: String,
    prefix: String?,
    prefixId: Long?,
    gutter: Dp
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 12.dp)) {
        ReadOnlySelection {
            ThreadTitle(
                title, prefix, prefixId, MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ThreadAvatar(name: String, avatar: String?, size: Dp) {
    AvatarSlot(name, avatar, size, MaterialTheme.typography.titleMedium, Modifier.clearAndSetSemantics {})
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AuthorRail(
    post: PostEntry,
    stats: List<AuthorStat>,
    avatarSize: Dp,
    modifier: Modifier = Modifier
) {
    val palette = LocalForumPalette.current
    val name = post.author.ifBlank { "Thành viên" }
    val avatar = post.filterFields["avatar_url"]
    val userId = post.actions.author ?: post.filterFields["user_id"]?.toLongOrNull()?.takeIf { it > 0 }
    val openMember = LocalOpenMember.current
    val profileModifier = if (userId != null) Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(role = Role.Button, onClickLabel = "Mở hồ sơ $name") { openMember(userId) }
    else Modifier
    val railWidth = threadAuthorRailWidth(avatarSize)

    Column(
        modifier.width(railWidth).background(palette.quote)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(contentAlignment = Alignment.Center) { ThreadAvatar(name, avatar, avatarSize) }
        Box(profileModifier.fillMaxWidth().semantics { heading() }, contentAlignment = Alignment.Center) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = palette.link, textAlign = TextAlign.Center, softWrap = true)
        }
        if (stats.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                stats.forEach { stat ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stat.label, style = MaterialTheme.typography.labelMedium, color = palette.secondaryText)
                        Text(stat.value, style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold, color = palette.text)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StackedAuthorHeader(
    post: PostEntry,
    stats: List<AuthorStat>,
    position: Int?,
    avatarSize: Dp,
    gutter: Dp
) {
    val palette = LocalForumPalette.current
    val name = post.author.ifBlank { "Thành viên" }
    val avatar = post.filterFields["avatar_url"]
    val userId = post.actions.author ?: post.filterFields["user_id"]?.toLongOrNull()?.takeIf { it > 0 }
    val openMember = LocalOpenMember.current
    val profileModifier = if (userId != null) Modifier
        .clickable(role = Role.Button, onClickLabel = "Mở hồ sơ $name") { openMember(userId) }
    else Modifier
    Column(
        Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = 8.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().then(profileModifier).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(avatarSize).testTag("stacked-avatar")) {
                ThreadAvatar(name, avatar, avatarSize)
            }
            Column(Modifier.weight(1f).heightIn(min = avatarSize),
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, color = palette.link, softWrap = true)
                    PostNumber(position)
                }
                if (stats.isNotEmpty()) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        stats.forEach { stat ->
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stat.label, style = MaterialTheme.typography.labelMedium,
                                    color = palette.secondaryText)
                                Text(stat.value, style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold, color = palette.text)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun PostNumber(position: Int?) {
    if (position != null && position >= 0) Text("#${position + 1L}", style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold, color = LocalForumPalette.current.secondaryText)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttributionRow(
    post: PostEntry,
    nowSeconds: Long,
    gutter: Dp
) {
    val palette = LocalForumPalette.current
    if ((post.date ?: 0) <= 0 && (post.edited ?: 0) <= 0) return
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalArrangement = Arrangement.Center) {
        post.date?.takeIf { it > 0 }?.let { date ->
            Text(forumRelativeTime(date, nowSeconds), style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText)
        }
        post.edited?.takeIf { it > 0 }?.let { edited ->
            Text("Đã sửa ${forumRelativeTime(edited, nowSeconds)}", style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText)
        }
    }
}

@Composable
internal fun ThreadPostCard(
    post: PostEntry,
    modifier: Modifier = Modifier,
    position: Int? = post.position,
    fullNumbers: String = "off",
    highlighted: Boolean = false,
    snapshotModifier: Modifier = Modifier,
    nowSeconds: Long = System.currentTimeMillis() / 1000,
    gutter: Dp = 12.dp,
    footer: @Composable () -> Unit = {}
) {
    val palette = LocalForumPalette.current
    val density = LocalDensity.current
    val displayPreferences = LocalDisplayPreferences.current
    val uiSize = displayPreferences.uiSize
    val postSize = displayPreferences.postSize
    val stats = remember(post.filterFields, fullNumbers) { postAuthorStats(post.filterFields, fullNumbers) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else palette.content,
        contentColor = palette.text
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = shouldStackAuthor(maxWidth, density.fontScale, uiSize, postSize)
            val avatarSize = threadAvatarSize(maxWidth, stacked)
            Column(Modifier.fillMaxWidth()) {
                Box(snapshotModifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        if (stacked) {
                            StackedAuthorHeader(post, stats, position, avatarSize, gutter)
                            Box(Modifier.fillMaxWidth().padding(start = gutter, end = gutter,
                                top = 6.dp + postHalfLine(), bottom = 6.dp)) {
                                PostContent(post.message)
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                AuthorRail(post, stats, avatarSize, modifier = Modifier.fillMaxHeight())
                                Row(Modifier.weight(1f).padding(start = gutter + postHalfLine(), end = gutter,
                                    top = 6.dp, bottom = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.weight(1f)) {
                                        PostContent(post.message)
                                    }
                                    PostNumber(position)
                                }
                            }
                        }
                        AttributionRow(post, nowSeconds, gutter)
                    }
                }
                HorizontalDivider(color = palette.divider)
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) { footer() }
            }
        }
    }
}
