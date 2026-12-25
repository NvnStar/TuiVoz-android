package vn.tuivoz.app.ui.screens

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import vn.tuivoz.app.data.api.ApiPayloadReader

internal data class PostTarget(val thread: Long, val post: Long, val position: Int?) {
    fun page(size: Int?, hint: Int = 1): Int = position?.let { it / (size?.takeIf { n -> n > 0 } ?: 20) + 1 }
        ?: hint.coerceAtLeast(1)

    fun correction(current: Int, size: Int?): Int? = size?.takeIf { it > 0 && position != null }
        ?.let { page(it) }?.takeUnless { it == current }

    companion object {
        fun parse(raw: String, id: Long, expectedThread: Long = 0): PostTarget {
            val row = requireNotNull(ApiPayloadReader.detail(ApiPayloadReader.root(raw), "post"))
            val thread = requireNotNull(ApiPayloadReader.id(row, "thread_id"))
            require(id > 0 && (expectedThread == 0L || expectedThread == thread))
            require("post_id" !in row || ApiPayloadReader.id(row, "post_id") == id)
            val position = ApiPayloadReader.text(row, "position").toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE }
            return PostTarget(thread, id, position)
        }
    }
}

internal data class ReaderPoint(val thread: Long, val page: Int, val key: Long = 0, val index: Int = 0,
    val offset: Int = 0, val highlight: Long = 0, val expanded: Set<Int> = emptySet()) {
    fun restoredIndex(ids: List<Long>): Int = if (key == 0L) 0 else ids.indexOf(key).takeIf { it >= 0 }
        ?.plus(1) ?: index.coerceIn(0, ids.size)

    fun encode() = longArrayOf(thread, page.toLong(), key, index.toLong(), offset.toLong(), highlight, expanded.size.toLong()) +
        expanded.map { it.toLong() }
}

internal data class ReaderHistory(val current: ReaderPoint, val previous: ReaderPoint? = null) {
    fun jump(to: ReaderPoint) = ReaderHistory(to, current)
    fun back() = previous?.let { ReaderHistory(it) }
    fun encode() = current.encode() + (previous?.encode() ?: longArrayOf())
    companion object {
        fun decode(data: LongArray): ReaderHistory {
            var i = 0
            fun point() = ReaderPoint(data[i++], data[i++].toInt(), data[i++], data[i++].toInt(),
                data[i++].toInt(), data[i++], List(data[i++].toInt()) { data[i++].toInt() }.toSet())
            val current = point()
            return ReaderHistory(current, if (i < data.size) point() else null)
        }
    }
}

internal val LocalReaderNavigation = staticCompositionLocalOf<ReaderNavigation?> { null }
internal val LocalReaderHandoff = staticCompositionLocalOf<((ReaderHistory) -> Unit)?> { null }
internal val LocalPostLink = staticCompositionLocalOf<((Long, Long, Int) -> Unit)?> { null }

internal class ReaderNavigation(initial: ReaderHistory) {
    // Pixel changes are read on capture/save only. Do not recompose the reader on every scroll frame.
    private var settled by mutableStateOf(initial)
    private var viewport: ReaderPoint? = null
    var history: ReaderHistory
        get() = viewport?.let { settled.copy(current = it) } ?: settled
        set(value) { viewport = null; settled = value }
    fun record(point: ReaderPoint) {
        if (point.page != settled.current.page) history = settled.copy(current = point)
        else viewport = point
    }
    val thread get() = history.current.thread
    var pending by mutableLongStateOf(0L)
    var job: kotlinx.coroutines.Job? = null
    var restoreLocal: ((ReaderPoint) -> Unit)? = null
    val expanded = mutableStateMapOf<Long, Set<Int>>().apply {
        initial.previous?.let { put(it.key, it.expanded) }
        put(initial.current.key, initial.current.expanded)
    }
    var retry by mutableStateOf<(() -> Unit)?>(null)
    fun cancel(clear: Boolean = false) {
        job?.cancel()
        job = null
        pending = 0
        retry = null
        if (clear) history = ReaderHistory(history.current.copy(highlight = 0))
    }
    fun start(scope: kotlinx.coroutines.CoroutineScope, id: Long, block: suspend () -> Unit) {
        cancel()
        pending = id
        val work = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try { block() } finally {
                if (job === coroutineContext[kotlinx.coroutines.Job]) { pending = 0; job = null }
            }
        }
        job = work
        work.start()
    }
}

@Composable internal fun rememberReaderNavigation(thread: Long, page: Int, handoff: LongArray? = null) =
    rememberSaveable(thread, page, saver = Saver<ReaderNavigation, LongArray>(
        save = { it.history.encode() }, restore = { ReaderNavigation(ReaderHistory.decode(it)) }
    )) { ReaderNavigation(handoff?.let(ReaderHistory::decode) ?: ReaderHistory(ReaderPoint(thread, page))) }
