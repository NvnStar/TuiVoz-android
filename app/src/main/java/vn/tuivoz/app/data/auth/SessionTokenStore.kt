/** Origin and activation scoped bearer token persistence. */
package vn.tuivoz.app.data.auth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

interface SessionTokenStorage {
    fun read(): String?
    fun write(value: String?)
}

class SessionTokenStore(
    private val storage: SessionTokenStorage,
    private val origin: HttpUrl,
    val activation: String = "fixture"
) {
    internal data class Snapshot(
        val activation: String,
        val generation: Long,
        val revision: Long,
        val token: String?
    )

    internal constructor(context: Context, apiOrigin: String, file: String = "session_cookie", activation: String = "fixture") :
        this(encrypted(context, file), apiOrigin.toHttpUrl(), activation)

    @Volatile private var retired = false
    private val slotPrefix = "${origin.scheme}://${origin.host}:${origin.port}\n$activation\n"
    private val transitionLock = ReentrantLock()
    private var generation = 0L
    private var revision = 0L

    fun read(): String? = synchronized(lock) {
        if (retired) return null
        readLocked()
    }

    fun update(token: String?) {
        synchronized(lock) {
            if (!retired) {
                if (token == null) {
                    if (storage.read()?.startsWith(slotPrefix) == true) storage.write(null)
                } else {
                    require(validToken(token)) { "Invalid session token" }
                    storage.write(slotPrefix + token)
                }
                generation++
                revision++
            }
        }
    }

    fun clear() = synchronized(lock) {
        if (!retired) {
            if (storage.read()?.startsWith(slotPrefix) == true) storage.write(null)
            generation++
            revision++
        }
    }

    fun retire() = transitionLock.withLock {
        synchronized(lock) {
            retired = true
            generation++
            revision++
            runCatching { if (storage.read()?.startsWith(slotPrefix) == true) storage.write(null) }
        }
    }

    /** Captures the credential and its generation as one atomic request snapshot. */
    internal fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(activation, generation, revision, if (retired) null else readLocked())
    }

    internal fun isCurrent(snapshot: Snapshot): Boolean = synchronized(lock) {
        !retired && snapshot.activation == activation && snapshot.generation == generation && snapshot.revision == revision
    }

    /** Applies an ordinary response rotation only if the request still owns its snapshot. */
    internal fun accept(snapshot: Snapshot, token: String?): Boolean = synchronized(lock) {
        if (!isCurrentLocked(snapshot) || token == null || !validToken(token)) return false
        val current = readLocked()
        if (current != token) {
            storage.write(slotPrefix + token)
            revision++
        }
        true
    }

    internal fun clear(snapshot: Snapshot): Boolean = synchronized(lock) {
        if (!isCurrentLocked(snapshot) || retired) return false
        if (storage.read()?.startsWith(slotPrefix) == true) storage.write(null)
        generation++
        revision++
        true
    }

    /** Serializes explicit auth transitions without holding the storage lock over network I/O. */
    internal fun <T> transition(block: (Snapshot) -> T): T = transitionLock.withLock {
        val snapshot = synchronized(lock) {
            check(!retired) { "Session store is retired" }
            generation++
            revision++
            Snapshot(activation, generation, revision, readLocked())
        }
        block(snapshot)
    }

    private fun isCurrentLocked(snapshot: Snapshot) =
        !retired && snapshot.activation == activation && snapshot.generation == generation && snapshot.revision == revision

    private fun readLocked(): String? {
        val saved = storage.read() ?: return null
        if (!saved.startsWith(slotPrefix)) return null
        val raw = saved.removePrefix(slotPrefix)
        val token = migrateLegacy(raw)
        if (token != null && token != raw) storage.write(slotPrefix + token)
        return token
    }

    private fun migrateLegacy(raw: String): String? {
        if (validToken(raw)) return raw
        val cookie = raw.substringBefore(';').trim()
        if (!cookie.startsWith("voz_session=")) return null
        return cookie.removePrefix("voz_session=").takeIf(::validToken)
    }

    companion object {
        private val lock = Any()
        private val tokenPattern = Regex("[A-Za-z0-9._~-]+")

        internal const val MAX_TOKEN_CHARS = 16_384

        internal fun validToken(value: String): Boolean =
            value.isNotBlank() && value.length <= MAX_TOKEN_CHARS && !value.any { it.isISOControl() } && tokenPattern.matches(value)

        private fun encrypted(context: Context, file: String): SessionTokenStorage = object : SessionTokenStorage {
            private var prefs: android.content.SharedPreferences? = null
            private fun open() = EncryptedSharedPreferences.create(
                context, file, MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            private fun reset() { prefs = null; context.deleteSharedPreferences(file) }
            override fun read(): String? = try {
                (prefs ?: open().also { prefs = it }).getString("cookie", null)
            } catch (_: Exception) { reset(); null }
            override fun write(value: String?) {
                try {
                    val target = prefs ?: open().also { prefs = it }
                    check(target.edit().apply { if (value == null) remove("cookie") else putString("cookie", value) }.commit())
                } catch (_: Exception) {
                    reset(); throw IOException("Cannot persist session token")
                }
            }
        }
    }
}
