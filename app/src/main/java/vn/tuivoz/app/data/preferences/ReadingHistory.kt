package vn.tuivoz.app.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ReadThread(
    val id: Long, val title: String, val forum: String, val page: Int, val post: Long,
    val visited: Long = System.currentTimeMillis() / 1000
)

internal data class ReadingHistoryState(val enabled: Boolean, val threads: List<ReadThread>)

/** Uses the reader's private position store. Only the current thread and the order index change on a visit. */
internal class ReadingHistory(context: Context, namespace: String, val account: Long) {
    private val prefs = context.getSharedPreferences("reading_points", Context.MODE_PRIVATE)
    private val prefix = "$namespace:$account:"
    private val order = prefix + "order"
    private val enabled = prefix + "enabled"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun ids() = prefs.getString(order, null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    private fun decode(id: Long, raw: String?) = raw?.let {
        runCatching { json.decodeFromString<ReadThread>(it) }.getOrNull()
            ?.takeIf { row -> row.id == id && row.page > 0 && row.post > 0 }
    }

    val state = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith(prefix)) trySend(Unit)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().map {
        ReadingHistoryState(prefs.getBoolean(enabled, true), ids().mapNotNull { decode(it, prefs.getString(prefix + it, null)) })
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun position(id: Long): Pair<Int, Long>? {
        if (!prefs.getBoolean(enabled, true)) return null
        val raw = prefs.getString(prefix + id, null) ?: return null
        if (raw.startsWith('{')) return decode(id, raw)?.let { it.page to it.post }
        // Older versions saved only page:post. Upgrade when the thread is actually read.
        val page = raw.substringBefore(':').toIntOrNull() ?: return null
        val post = raw.substringAfter(':', "").toLongOrNull() ?: return null
        return page to post
    }

    // Reader and Settings mutations run on the main thread; apply publishes both keys together.
    fun record(thread: ReadThread) {
        if (thread.id <= 0 || thread.page <= 0 || thread.post <= 0 || !prefs.getBoolean(enabled, true)) return
        val previous = ids()
        val next = listOf(thread.id) + previous.filterNot { it == thread.id }
        prefs.edit {
            putString(prefix + thread.id, json.encodeToString(ReadThread.serializer(), thread))
            if (next != previous) putString(order, next.take(50).joinToString(","))
            next.drop(50).forEach { remove(prefix + it) }
        }
    }

    fun setEnabled(value: Boolean) = prefs.edit { putBoolean(enabled, value) }

    fun clear() = prefs.edit {
        // Include legacy positions which have no title or order entry.
        prefs.all.keys.filter { it.startsWith(prefix) && it != enabled }.forEach { remove(it) }
    }
}
