/** Builds AppAuth authorization requests without using its token exchange. */
package vn.tuivoz.app.data.auth

import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationServiceConfiguration
import android.net.Uri
import vn.tuivoz.app.data.api.OAuthConfig
import java.net.URI

object OAuthCoordinator {
    fun scopes(config: OAuthConfig): List<String> = config.scopes.split(Regex("\\s+")).filter(String::isNotBlank)

    fun validateConfig(config: OAuthConfig, activeOrigin: String? = null) {
        validateConfig(config, activeOrigin, allowHttp = false)
    }

    private fun validateConfig(config: OAuthConfig, activeOrigin: String?, allowHttp: Boolean, allowedHttpHost: String? = null) {
        require(config.clientId.isNotBlank()) { "Missing OAuth client ID" }
        require(config.redirectUri == "vozma26://oauth") { "Unsupported OAuth redirect" }
        require(config.siteUrl.trimEnd('/') == "https://voz.vn") { "Invalid OAuth site" }
        require(config.directAuthorizeUrl == "https://voz.vn/oauth2/authorize") { "Invalid direct authorization endpoint" }
        val origin = activeOrigin ?: config.apiBaseUrl
        require(origin.isNotBlank()) { "Missing API origin" }
        val parsedOrigin = URI(origin.trimEnd('/'))
        require(parsedOrigin.rawUserInfo == null && parsedOrigin.rawQuery == null && parsedOrigin.rawFragment == null)
        val scheme = parsedOrigin.scheme?.lowercase()
        val host = parsedOrigin.host?.lowercase()
        require(host != null && (scheme == "https" ||
            (allowHttp && scheme == "http" && (host in setOf("localhost", "127.0.0.1", "::1") || host == allowedHttpHost)))) {
            "Invalid API origin"
        }
        val defaultPort = if (scheme == "https") 443 else 80
        val expectedOrigin = "${scheme}://${host}" +
            if (parsedOrigin.port in 1..65535 && parsedOrigin.port != defaultPort) ":${parsedOrigin.port}" else ""
        require(config.apiBaseUrl.trimEnd('/') == expectedOrigin) { "Invalid API base URL" }
        val authorize = URI(config.authorizeUrl)
        require(authorize.rawUserInfo == null && authorize.rawQuery == null && authorize.rawFragment == null)
        require(config.authorizeUrl == "$expectedOrigin/api/v1/auth/mobile-login") { "Invalid hosted authorization endpoint" }
    }

    internal fun validateProbeConfig(config: OAuthConfig, activeOrigin: String, configuredGuestOrigin: String? = null) {
        val origin = URI(activeOrigin.trimEnd('/'))
        val scheme = origin.scheme?.lowercase()
        val host = origin.host?.lowercase()
        val allowConfiguredHttp = scheme == "http" && configuredGuestOrigin?.trimEnd('/') == activeOrigin.trimEnd('/')
        if (allowConfiguredHttp && host !in setOf("10.0.2.2", "localhost", "127.0.0.1", "::1")) {
            throw IllegalArgumentException("Invalid guest probe origin")
        }
        validateConfig(config, activeOrigin, allowHttp = allowConfiguredHttp || host in setOf("localhost", "127.0.0.1", "::1"),
            allowedHttpHost = host.takeIf { allowConfiguredHttp })
    }

    fun request(config: OAuthConfig, origin: String = config.apiBaseUrl): AuthorizationRequest {
        validateConfig(config, origin)
        val metadata = AuthorizationServiceConfiguration(Uri.parse(config.authorizeUrl), Uri.parse("https://voz.vn/api/oauth2/token"))
        return AuthorizationRequest.Builder(metadata, config.clientId, "code", Uri.parse(config.redirectUri)).setScopes(*scopes(config).toTypedArray()).build()
    }
    fun callbackCode(state: String?, expectedState: String?, code: String?, verifier: String?): Pair<String, String> {
        require(!state.isNullOrBlank() && state == expectedState) { "OAuth state mismatch" }
        require(!code.isNullOrBlank() && !verifier.isNullOrBlank()) { "OAuth response is incomplete" }
        return code to verifier
    }

    fun helperResponse(request: AuthorizationRequest, input: String, stateText: String): net.openid.appauth.AuthorizationResponse {
        val value = input.trim()
        val uri = if (value.startsWith("vozma26://")) {
            Uri.parse(value).also {
                require(it.buildUpon().clearQuery().fragment(null).build() == request.redirectUri &&
                    it.fragment == null && it.getQueryParameters("state").size == 1 &&
                    it.getQueryParameters("code").size == 1 && it.getQueryParameter("error") == null)
            }
        } else {
            require(value.matches(Regex("[A-Za-z0-9._~-]{1,2048}")))
            request.redirectUri.buildUpon().appendQueryParameter("code", value)
                .appendQueryParameter("state", stateText.trim().removePrefix("state:").trim()).build()
        }
        callbackCode(uri.getQueryParameter("state"), request.state, uri.getQueryParameter("code"), request.codeVerifier)
        return net.openid.appauth.AuthorizationResponse.Builder(request).fromUri(uri).build()
    }

    @Synchronized fun consumeCallback(store: android.content.SharedPreferences, state: String, startedAt: Long, now: Long) {
        validateAge(startedAt, now)
        check(!store.contains(state)) { "OAuth callback already consumed" }
        val cutoff = now - 10 * 60_000L
        check(store.edit().apply {
            store.all.forEach { (key, value) -> if ((value as? Long ?: 0L) < cutoff) remove(key) }
            putLong(state, now)
        }.commit()) { "Cannot record OAuth callback" }
    }

    fun validateAge(startedAt: Long, now: Long) {
        require(startedAt > 0 && now >= startedAt && now - startedAt <= 10 * 60_000L) { "OAuth request expired; start login again" }
    }
}
