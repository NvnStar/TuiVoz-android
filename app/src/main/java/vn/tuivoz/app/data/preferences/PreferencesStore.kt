/** Versioned DataStore preferences and atomic validated private backups. */
package vn.tuivoz.app.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import vn.tuivoz.app.data.filters.FilterRepository
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.data.stickers.StickerState
import vn.tuivoz.app.data.stickers.StickerRepository

private val Context.store by preferencesDataStore("tuivoz_preferences")

/** Legacy navShortcuts are retained for backup round trips only. */
@Serializable data class Shortcut(val name: String, val path: String)
@Serializable data class DisplayPreferences(
    @SerialName("theme") val appearance: String = "system", val color: String = "voz",
    val font: String = "system", val postSize: Int = 100, val uiSize: Int = 100,
    val dataSaving: String = "auto", val imageDownload: Boolean = false, val postScreenshot: Boolean = true,
    val staticAvatars: Boolean = false, val bannedUsers: String = "off", val fullNumbers: String = "off",
    val reactorNames: Boolean = false, val proxyImages: Boolean = false, val imageOptimize: Boolean = false,
    val anonMode: String = "off", val anonName: String = "Thành viên", val anonAvatar: String = "", val anonHideReply: Boolean = false,
    val infiniteScroll: String = "manual", val navShortcuts: List<Shortcut> = emptyList(),
    val hideStatusBar: Boolean = true, val autoHideTopBar: Boolean = true,
    val motion: String = "standard", val readingSignals: Boolean = false,
    val autoMarkAlertsRead: Boolean = true
)
@Serializable data class PrivateBackup(val app: String = "tuivoz-android", val version: Int = 1, val settings: DisplayPreferences = DisplayPreferences(), val filters: List<FilterRule> = emptyList(), val stickers: StickerState = StickerState())

object PreferencesCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun font(value: String) = value.takeIf { it in setOf("system", "serif", "monospace") } ?: "system"
    fun validate(value: PrivateBackup): PrivateBackup {
        require(value.app == "tuivoz-android" && value.version == 1) { "Phiên bản sao lưu không được hỗ trợ." }
        val p = value.settings
        val normalized = if (p.appearance == "mocha") {
            p.copy(appearance = "dark", color = "catppuccin_mocha")
        } else p
        require(normalized.appearance in setOf("system", "light", "dark", "amoled"))
        require(normalized.color in setOf("voz", "material_you", "catppuccin_mocha"))
        require(normalized.color != "catppuccin_mocha" || normalized.appearance in setOf("system", "dark", "amoled"))
        require(normalized.postSize in 80..200 && normalized.uiSize in 80..200)
        require(p.dataSaving in setOf("auto", "on", "off") && p.bannedUsers in setOf("off", "smart", "all") && p.fullNumbers in setOf("off", "thread", "all"))
        require(p.anonMode in setOf("off", "hide", "mimic") && p.anonName.length <= 120 && (p.anonAvatar.isEmpty() || AnonymousIdentity.safeAvatarUrl(p.anonAvatar) != null))
        require(p.infiniteScroll in setOf("on", "manual", "off") && p.navShortcuts.size <= 30)
        require(p.motion in setOf("standard", "minimal", "off")) { "Chế độ chuyển động không hợp lệ." }
        p.navShortcuts.forEach { require(it.name.length in 1..80 && it.path.length <= 1000 && it.path.startsWith('/') && !it.path.startsWith("//") && !it.path.contains('\\') && !it.path.contains(':')) }
        FilterRepository.validate(value.filters)
        StickerRepository.validate(value.stickers)
        return value.copy(settings = normalized.copy(font = font(normalized.font)))
    }
    fun decode(text: String): PrivateBackup {
        require(text.length <= 4_000_000 && text.toByteArray().size <= 4_000_000) { "Tệp sao lưu quá lớn." }
        return validate(json.decodeFromString<PrivateBackup>(text))
    }
    fun encode(value: PrivateBackup): String = json.encodeToString(PrivateBackup.serializer(), validate(value)).also {
        require(it.toByteArray().size <= 4_000_000) { "Tệp sao lưu quá lớn." }
    }
}

class PreferencesStore(private val context: Context) {
    private data class DecodedBackup(val serialized: String?, val result: Result<PrivateBackup>)

    private val key = stringPreferencesKey("private_backup")
    private val serializedBackup = context.store.data.map { it[key] }.distinctUntilChanged()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val decoded = serializedBackup
        .map { serialized ->
            DecodedBackup(serialized, runCatching { serialized?.let(PreferencesCodec::decode) ?: PrivateBackup() })
        }
        .catch { emit(DecodedBackup(null, Result.failure(it))) }
        .shareIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)

    // A new collector must see the committed value, even if the shared worker
    // is still decoding an import or an edit. Comparing keys is cheap.
    val backup = serializedBackup.combine(decoded) { serialized, value ->
        value.takeIf { it.serialized == serialized }
    }.filterNotNull().map { it.result.getOrThrow() }
    suspend fun update(change: (PrivateBackup) -> PrivateBackup) = withContext(Dispatchers.Default) {
        context.store.edit { prefs ->
            val current = prefs[key]?.let(PreferencesCodec::decode) ?: PrivateBackup()
            prefs[key] = PreferencesCodec.encode(change(current))
        }
        Unit
    }
    suspend fun import(text: String) = withContext(Dispatchers.Default) {
        val candidate = PreferencesCodec.decode(text)
        context.store.edit { it[key] = PreferencesCodec.encode(candidate) }
        Unit
    }
    suspend fun saveCursor(namespace: String, account: Long, ids: Set<String>) {
        require(account >= 0 && ids.size <= 2000 && ids.all { it.length <= 160 })
        context.store.edit { it[stringPreferencesKey("unread_${namespace}_$account")] = Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), ids.toList()) }
    }
    fun cursor(namespace: String, account: Long) = context.store.data.map { prefs ->
        prefs[stringPreferencesKey("unread_${namespace}_$account")]?.let { Json.decodeFromString<List<String>>(it).toSet() }
    }

    private fun forumHomeKey(namespace: String, account: Long) =
        stringPreferencesKey("forum_home_v1_${namespace}_$account")

    /** Scoped local selections plus whether the stored record had to be recovered. */
    fun forumHomeState(namespace: String, account: Long): kotlinx.coroutines.flow.Flow<ForumHomeState> {
        require(account >= 0)
        return context.store.data.map { prefs ->
            val raw = prefs[forumHomeKey(namespace, account)] ?: return@map ForumHomeState()
            runCatching { ForumHomeCodec.decode(raw) }.fold(
                onSuccess = { ForumHomeState(it) },
                onFailure = { ForumHomeState(corrupt = true) }
            )
        }.distinctUntilChanged().catch { emit(ForumHomeState(corrupt = true)) }
    }

    fun forumHome(namespace: String, account: Long) =
        forumHomeState(namespace, account).map { it.preferences }.distinctUntilChanged()

    /**
     * Atomically read-modify-write the scoped selections. DataStore serializes edits so
     * concurrent writes cannot revert slot or pin changes committed meanwhile.
     */
    suspend fun updateForumHome(
        namespace: String,
        account: Long,
        change: (ForumHomePreferences) -> ForumHomePreferences
    ): ForumHomePreferences = withContext(Dispatchers.Default) {
        require(account >= 0)
        var committed = ForumHomePreferences()
        context.store.edit { prefs ->
            val key = forumHomeKey(namespace, account)
            val current = prefs[key]?.let { runCatching { ForumHomeCodec.decode(it) }.getOrNull() }
                ?: ForumHomePreferences()
            val next = ForumHomeCodec.validate(change(current))
            if (next != current) prefs[key] = ForumHomeCodec.encode(next)
            committed = next
        }
        committed
    }

    /** Overwrite an unreadable or unwanted scoped record with clean defaults. */
    suspend fun resetForumHome(namespace: String, account: Long) {
        require(account >= 0)
        context.store.edit { it.remove(forumHomeKey(namespace, account)) }
    }
}

data class ForumHomeState(
    val preferences: ForumHomePreferences = ForumHomePreferences(),
    val corrupt: Boolean = false
)
