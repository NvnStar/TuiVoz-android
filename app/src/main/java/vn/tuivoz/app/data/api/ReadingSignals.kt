/** Opt-in, best-effort reading activity queue for account rank promotion. */
package vn.tuivoz.app.data.api

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import vn.tuivoz.app.data.preferences.DataSavingPolicy

class ReadingSignals(
    private val send: (List<Map<String, Any?>>) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() / 1000L }
) {
    private val lock = Any()
    private val queue = ArrayDeque<Map<String, Any?>>()

    fun enqueueOpen(
        threadId: Long,
        source: String = "other",
        position: Int? = null,
        allowed: Boolean = true
    ): Boolean {
        if (!allowed) { clear(); return false }
        if (threadId <= 0) return false
        val event = linkedMapOf<String, Any?>(
            "timestamp" to now(),
            "type" to "open",
            "thread_id" to threadId,
            "source" to source.trim().take(32).ifBlank { "other" }
        )
        if (position != null) event["position"] = position.coerceIn(0, 100_000)
        return enqueue(event)
    }

    fun enqueueRead(
        threadId: Long,
        seconds: Long,
        posts: Int,
        depth: Int,
        pages: Int,
        allowed: Boolean = true
    ): Boolean {
        if (!allowed) { clear(); return false }
        if (threadId <= 0) return false
        return enqueue(linkedMapOf(
            "timestamp" to now(),
            "type" to "read",
            "thread_id" to threadId,
            "seconds" to seconds.coerceIn(0L, 86_400L),
            "posts" to posts.coerceIn(0, 100_000),
            "depth" to depth.coerceIn(0, 100_000),
            "pages" to pages.coerceIn(0, 10_000)
        ))
    }

    private fun enqueue(event: Map<String, Any?>): Boolean {
        val batch = synchronized(lock) {
            queue.addLast(event)
            if (queue.size >= MAX_BATCH) {
                val drained = queue.toList()
                queue.clear()
                drained
            } else null
        }
        if (batch != null) deliver(batch)
        return true
    }

    fun flush(events: List<Map<String, Any?>> = emptyList()) {
        val outgoing = synchronized(lock) {
            val drained = if (events.isNotEmpty()) events else if (queue.isEmpty()) return else queue.toList()
            if (events.isEmpty()) queue.clear()
            drained
        }
        deliver(outgoing)
    }

    fun clear() = synchronized(lock) { queue.clear() }

    fun flushAsync() { flushScope.launch { flush() } }

    private fun deliver(events: List<Map<String, Any?>>) {
        try { send(events) } catch (_: Exception) { /* Best effort; failures must not affect reading. */ }
    }

    companion object {
        const val MAX_BATCH = 20
        private val flushScope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

internal fun effectiveDataSaving(context: Context, mode: String): Boolean {
    if (mode == "on") return true
    if (mode == "off") return false
    return try {
        val network = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = network.activeNetwork?.let(network::getNetworkCapabilities)
        DataSavingPolicy.enabled(
            mode,
            network.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            capabilities?.linkDownstreamBandwidthKbps ?: 0
        )
    } catch (_: Exception) { false }
}
