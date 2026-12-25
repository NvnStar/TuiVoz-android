package vn.tuivoz.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.auth.SessionTokenStore
import vn.tuivoz.app.data.auth.SessionRepository
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.local.DraftRepository
import vn.tuivoz.app.data.preferences.EndpointStore

internal class EndpointServices(
    val selection: EndpointStore.Selection,
    val tokenStore: SessionTokenStore,
    val repository: TuiVozRepository,
    val sessions: SessionRepository,
    val drafts: DraftRepository,
    val cache: ReadCacheRepository,
    private val onRetire: () -> Unit = {}
) {
    val origin get() = selection.origin
    val activation: String = requireNotNull(selection.activation)
    val active get() = !repository.api.retired

    fun retire() {
        repository.retireSignals()
        repository.api.retire()
        tokenStore.retire()
        onRetire()
    }
}

internal val LocalEndpointServices = staticCompositionLocalOf<EndpointServices?> { null }
internal val LocalEndpointRepository = staticCompositionLocalOf<TuiVozRepository?> { null }
internal val LocalMediaPreferencesReady = staticCompositionLocalOf { true }

@Composable
internal fun endpointRepository(): TuiVozRepository =
    LocalEndpointRepository.current ?: LocalEndpointServices.current?.repository
    ?: (LocalContext.current.applicationContext as TuiVozApplication).repository

@Composable
internal fun endpointSessions(repository: TuiVozRepository? = null): SessionRepository =
    LocalEndpointServices.current?.sessions
        ?: repository?.let { SessionRepository(it.api) }
        ?: LocalEndpointRepository.current?.let { SessionRepository(it.api) }
        ?: (LocalContext.current.applicationContext as TuiVozApplication).sessions
