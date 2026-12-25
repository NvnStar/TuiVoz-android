/** Native entry point with local endpoint confirmation and proxy-only OAuth exchange. */
package vn.tuivoz.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.os.BundleCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import vn.tuivoz.app.data.auth.OAuthCoordinator
import vn.tuivoz.app.navigation.ShareIntentParser
import vn.tuivoz.app.navigation.SharedPayload
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.ui.components.SignInRecovery
import vn.tuivoz.app.ui.screens.EndpointSetupScreen
import vn.tuivoz.app.ui.theme.TuiVozTheme

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<SharedPayload?>(null)
    private var authBusy by mutableStateOf(false)
    private var authMessage by mutableStateOf<String?>(null)
    private var authRevision by mutableIntStateOf(0)
    private var successfulRevision by mutableIntStateOf(-1)
    private var pendingRequest: String? = null
    private var helperRequest by mutableStateOf<String?>(null)
    private var recoveryOpen by mutableStateOf(false)
    private var recoveryError by mutableStateOf<String?>(null)
    private var expiry: Job? = null
    private var startedAt = 0L
    private var authorization: AuthorizationService? = null
    private var launcher: ActivityResultLauncher<Intent>? = null
    private var authJob: Job? = null
    private var bound: EndpointServices? = null
    private var restoration: Bundle? = null
    private var pendingShare: Intent? = null
    private var pendingShareActivation: String? = null
    private val app get() = application as TuiVozApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        restoration = savedInstanceState
        val incoming = if (savedInstanceState == null) intent
            else BundleCompat.getParcelable(savedInstanceState, "pending_share", Intent::class.java)
        pendingShare = ShareIntentParser.sanitized(incoming)
        pendingShareActivation = savedInstanceState?.getString("pending_share_activation")
        lifecycleScope.launch {
            app.endpoint.collect { state ->
                if (state.selection != null) bind(state.services)
            }
        }
        setContent {
            val state by app.endpoint.collectAsState()
            val services = state.services
            val savedNavigation = rememberSaveableStateHolder()
            var navigationActivation by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(state.selection, services) {
                if (state.selection != null && navigationActivation != services?.activation) {
                    navigationActivation?.let(savedNavigation::removeState)
                    navigationActivation = services?.activation
                }
            }
            when {
                state.selection == null -> TuiVozTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                services == null -> TuiVozTheme { EndpointSetupScreen(app, state) }
                else -> key(services.activation) {
                    savedNavigation.SaveableStateProvider(services.activation) {
                        CompositionLocalProvider(LocalEndpointServices provides services) {
                            TuiVozApp(shared, ::login, authRevision, authBusy, authMessage, successfulRevision,
                                onRecovery = if (helperRequest != null) ::openRecovery else null,
                                recovery = {
                                    if (recoveryOpen) SignInRecovery(authBusy, helperRequest == null, recoveryError, ::submitRecovery,
                                        onRetry = ::login, onDismiss = { clearRecovery(); authMessage = "Đã hủy đăng nhập." })
                                }
                            ) {
                                if (isCurrent(services)) {
                                    pendingShare = null
                                    pendingShareActivation = null
                                    shared = null
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun bind(services: EndpointServices?) {
        val saved = restoration
        restoration = null
        val savedActivation = saved?.getString("server_activation")
        if (pendingShareActivation != null && pendingShareActivation != services?.activation) {
            pendingShare = null
            pendingShareActivation = null
        }
        if (bound === services) return
        launcher?.unregister()
        authorization?.dispose()
        authorization = null
        authJob?.cancel()
        clearRecovery()
        bound = services
        pendingRequest = null
        authBusy = false
        authRevision = 0
        successfulRevision = -1
        authMessage = null
        startedAt = 0L
        shared = null
        if (services == null) return
        if (savedActivation == services.activation && saved != null) {
            pendingRequest = saved.getString("oauth_request")
            helperRequest = saved.getString("oauth_helper")
            startedAt = saved.getLong("oauth_started")
            authRevision = saved.getInt("auth_revision")
            successfulRevision = saved.getInt("auth_success", -1)
            authMessage = saved.getString("auth_message")
            authBusy = pendingRequest != null
            if (helperRequest != null) scheduleExpiry()
        }
        publishShare(services)
        launcher = activityResultRegistry.register("oauth:${services.activation}", ActivityResultContracts.StartActivityForResult()) {
            authorizationResult(services, it)
        }
    }

    private fun isCurrent(services: EndpointServices) =
        bound === services && services.active && app.endpoint.value.services === services

    override fun onSaveInstanceState(outState: Bundle) {
        val services = bound
        if (services != null && isCurrent(services)) {
            outState.putString("server_activation", services.activation)
            outState.putString("oauth_request", pendingRequest)
            outState.putString("oauth_helper", helperRequest)
            outState.putLong("oauth_started", startedAt)
            outState.putInt("auth_revision", authRevision)
            outState.putInt("auth_success", successfulRevision)
            outState.putString("auth_message", authMessage)
        }
        pendingShare?.let {
            outState.putParcelable("pending_share", it)
            outState.putString("pending_share_activation", pendingShareActivation)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingShare = ShareIntentParser.sanitized(intent) ?: return
        val services = bound?.takeIf(::isCurrent)
        pendingShareActivation = services?.activation
        services?.let(::publishShare)
    }

    private fun publishShare(services: EndpointServices) {
        shared = ShareIntentParser.parse(pendingShare, services.origin)
        if (shared == null) {
            pendingShare = null
            pendingShareActivation = null
        } else pendingShareActivation = services.activation
    }

    private fun authorizationResult(services: EndpointServices, result: ActivityResult) {
        if (!isCurrent(services)) return
        val pending = pendingRequest ?: return
        pendingRequest = null
        authBusy = false
        val response = result.data?.let(AuthorizationResponse::fromIntent)
        if (response == null) {
            val failure = result.data?.let(AuthorizationException::fromIntent)
            if (failure == null || failure.code == AuthorizationException.GeneralErrors.USER_CANCELED_AUTH_FLOW.code) {
                helperRequest = pending
                authMessage = "Chưa hoàn tất đăng nhập"
                scheduleExpiry()
            } else authMessage = "Đăng nhập thất bại. Hãy thử lại."
            return
        }
        exchange(services, pending, response)
    }

    private fun exchange(services: EndpointServices, pending: String, response: AuthorizationResponse) {
        if (!isCurrent(services)) return
        clearRecovery()
        authBusy = true
        val initiatedAt = startedAt
        authJob = lifecycleScope.launch {
            try {
                val request = AuthorizationRequest.jsonDeserialize(pending)
                OAuthCoordinator.validateAge(initiatedAt, System.currentTimeMillis())
                val (code, verifier) = OAuthCoordinator.callbackCode(response.state, request.state, response.authorizationCode, request.codeVerifier)
                check(response.request.state == request.state && response.request.codeVerifier == verifier &&
                    response.request.redirectUri == request.redirectUri && response.request.clientId == request.clientId)
                // Record consumption before exchange so recreation cannot replay a one-use code.
                val consumed = getSharedPreferences("oauth_callbacks", MODE_PRIVATE)
                val state = requireNotNull(request.state)
                withContext(Dispatchers.IO) {
                    check(services.active)
                    OAuthCoordinator.consumeCallback(consumed, state, initiatedAt, System.currentTimeMillis())
                    check(services.sessions.exchange(code, verifier, services.activation).loggedIn)
                }
                if (!isCurrent(services)) return@launch
                successfulRevision = authRevision + 1
                authMessage = "Đã cập nhật tài khoản."
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (isCurrent(services)) authMessage = "Không hoàn tất được đăng nhập. Hãy bắt đầu lại."
            } finally {
                if (isCurrent(services)) { authBusy = false; authRevision++ }
            }
        }
    }

    private fun login() {
        val services = bound?.takeIf(::isCurrent) ?: return
        if (authBusy) return
        if (!services.origin.isHttps) {
            authMessage = "Máy chủ HTTP chỉ dùng để đọc với tư cách khách."
            return
        }
        clearRecovery()
        authBusy = true
        authMessage = null
        authJob = lifecycleScope.launch {
            try {
                val config = services.repository.api.loginConfig()
                if (!isCurrent(services)) return@launch
                val request = OAuthCoordinator.request(config, services.origin.value)
                pendingRequest = request.jsonSerializeString()
                startedAt = System.currentTimeMillis()
                val service = authorization ?: AuthorizationService(this@MainActivity).also { authorization = it }
                checkNotNull(launcher).launch(service.getAuthorizationRequestIntent(request))
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (!isCurrent(services)) return@launch
                pendingRequest = null
                authBusy = false
                authMessage = "Không mở được trang đăng nhập. Hãy thử lại."
            }
        }
    }

    private fun clearRecovery() {
        expiry?.cancel()
        helperRequest = null
        recoveryError = null
        recoveryOpen = false
    }

    private fun scheduleExpiry() {
        expiry?.cancel()
        expiry = lifecycleScope.launch {
            delay((startedAt + 10 * 60_000L + 1 - System.currentTimeMillis()).coerceAtLeast(0))
            expireRecovery()
        }
    }

    private fun expireRecovery() {
        helperRequest = null
        recoveryError = "Lần đăng nhập đã hết hạn. Hãy đăng nhập lại."
        authMessage = recoveryError
    }

    private fun openRecovery() {
        if (authBusy || helperRequest == null) return
        recoveryOpen = true
        if (runCatching { OAuthCoordinator.validateAge(startedAt, System.currentTimeMillis()) }.isFailure) expireRecovery()
    }

    private fun submitRecovery(input: String, state: String) {
        val services = bound?.takeIf(::isCurrent) ?: return
        if (authBusy) return
        val pending = helperRequest ?: return
        if (runCatching { OAuthCoordinator.validateAge(startedAt, System.currentTimeMillis()) }.isFailure) {
            expireRecovery()
            return
        }
        val response = runCatching {
            require(input.trim().startsWith("vozma26://") == state.isBlank())
            OAuthCoordinator.helperResponse(AuthorizationRequest.jsonDeserialize(pending), input, state)
        }.getOrNull()
        if (response == null) recoveryError = "Liên kết, mã hoặc state không hợp lệ hay không khớp."
        else exchange(services, pending, response)
    }

    override fun onDestroy() {
        launcher?.unregister()
        authorization?.dispose()
        super.onDestroy()
    }
}
