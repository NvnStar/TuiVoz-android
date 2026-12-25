package vn.tuivoz.app.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.TuiVozRepository

/** Main-thread state for one endpoint and viewer generation, shared across Inbox visits. */
internal class AlertReadState(
    private val repository: TuiVozRepository,
    private val scope: CoroutineScope,
    private val currentViewer: () -> Long?,
    private val onSuccess: (Long) -> Unit
) {
    enum class Result { Pending, Confirmed, Failed, Uncertain }

    private val results = mutableStateMapOf<Long, Result>()
    var revision by mutableIntStateOf(0)
        private set

    operator fun get(id: Long?) = id?.let { results[it] }

    fun mark(id: Long, automatic: Boolean) {
        val viewer = currentViewer()?.takeIf { it > 0 } ?: return
        fun current() = !repository.api.retired && repository.verifiedViewerId == viewer && currentViewer() == viewer
        if (id <= 0 || !current()) return
        when (results[id]) {
            null -> Unit
            Result.Failed -> if (automatic) return
            else -> return
        }
        results[id] = Result.Pending
        scope.launch(Dispatchers.Main.immediate) {
            try {
                if (!current()) return@launch
                withContext(Dispatchers.IO) {
                    ensureActive()
                    if (current()) repository.markAlertRead(id) else throw CancellationException()
                }
                if (!current()) return@launch
                results[id] = Result.Confirmed
                revision++
                onSuccess(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) {
                    results[id] = if (e is ApiError && e.uncertain) Result.Uncertain else Result.Failed
                }
            } finally {
                if (results[id] == Result.Pending) results.remove(id)
            }
        }
    }

    /** Only a page started after completion may retire its temporary overrides. */
    fun completed() = results.filterValues { it != Result.Pending }

    fun reconcile(completed: Map<Long, Result>, id: Long, unread: Boolean?) {
        val previous = completed[id] ?: return
        if (previous != results[id]) return
        // A confirmed override stays until the server explicitly reports the alert read.
        if (previous == Result.Confirmed && unread != false) return
        // A phone may first show the failure after returning from the reader.
        if (previous == Result.Failed && unread != false) return
        results.remove(id)
    }
}
