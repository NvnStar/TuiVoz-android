/** Android Intent parsing keeps shared content as a non-submitting payload. */
package vn.tuivoz.app

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.navigation.ShareIntentParser
import vn.tuivoz.app.navigation.TuiVozRoute
import androidx.test.platform.app.InstrumentationRegistry
import vn.tuivoz.app.data.api.OAuthConfig
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.auth.OAuthCoordinator
import vn.tuivoz.app.data.auth.SessionTokenStore

class ShareIntentRoutingTest {
    @Test fun supportedLinksMatchTheInstalledBuildAndPublicVozRoutes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun view(url: String) = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(context.packageName)
        fun handles(url: String) = context.packageManager.queryIntentActivities(view(url), 0)
            .any { it.activityInfo.name == MainActivity::class.java.name }
        val host = java.net.URI(BuildConfig.TUIVOZ_API_BASE_URL).host
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val manager = context.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
            val state = checkNotNull(manager.getDomainVerificationUserState(context.packageName))
            assertEquals(setOf(host, "voz.vn"), state.hostToStateMap.keys)
        }
        for (domain in setOf(host, "voz.vn")) {
            assertTrue(handles("https://$domain/t/topic.42/page-3/#post-95"))
            assertTrue(handles("https://$domain/posts/95/"))
            assertFalse(handles("https://$domain/api/v1/config"))
            assertFalse(handles("https://$domain/oauth2/authorize"))
        }
        if (host != "tuivoz.vercel.app") assertFalse(handles("https://tuivoz.vercel.app/p/95"))
        assertFalse(handles("https://voz.vn.example/p/95"))
        val incoming = ShareIntentParser.sanitized(view("https://voz.vn/t/topic.42/page-3/#post-95"))
        assertEquals(TuiVozRoute.Thread(42, 3, 95), ShareIntentParser.parse(incoming, origin)?.route)
    }

    private val origin = checkNotNull(ApiOrigin.parse("https://proxy.test:8443"))
    private fun oauthConfig() = OAuthConfig(
        siteUrl = "https://voz.vn",
        clientId = "client",
        redirectUri = "vozma26://oauth",
        scopes = "profile:read",
        authorizeUrl = "${origin.value}/api/v1/auth/mobile-login",
        apiBaseUrl = origin.value,
        directAuthorizeUrl = "https://voz.vn/oauth2/authorize"
    )
    @Test fun interceptedRedirectRequiresOriginalStateAndUsesOriginalVerifier() {
        val config = oauthConfig()
        val request = OAuthCoordinator.request(config)
        val state = requireNotNull(request.state)
        val callback = request.redirectUri.buildUpon().appendQueryParameter("code", "example").appendQueryParameter("state", state).build()
        for (response in listOf(OAuthCoordinator.helperResponse(request, "example", "state: $state"),
            OAuthCoordinator.helperResponse(request, callback.toString(), ""))) {
            assertEquals("example", response.authorizationCode)
            assertEquals(request.codeVerifier, response.request.codeVerifier)
            assertEquals(state, response.state)
        }
        for (bad in listOf("example", "$callback&state=other", callback.toString().replace("://oauth", "://other"))) {
            assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.helperResponse(request, bad, "wrong") }
        }
    }
    @Test fun oauthIsSeparateFromIncomingLinksAndStateSurvivesOnlyOneExchange() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = context.getSharedPreferences("oauth_test", 0)
        try {
            val config = oauthConfig()
            val original = OAuthCoordinator.request(config)
            assertEquals(config.authorizeUrl, original.configuration.authorizationEndpoint.toString())
            assertEquals("S256", original.codeVerifierChallengeMethod)
            val restored = net.openid.appauth.AuthorizationRequest.jsonDeserialize(original.jsonSerializeString())
            assertEquals(original.codeVerifier, restored.codeVerifier)
            val state = requireNotNull(restored.state)
            OAuthCoordinator.consumeCallback(store, state, 1000, 1100)
            assertThrows(IllegalStateException::class.java) { OAuthCoordinator.consumeCallback(store, state, 1000, 1200) }
            val callback = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vozma26://oauth?code=test"))
            assertNull(ShareIntentParser.sanitized(callback))
            assertNull(ShareIntentParser.parse(callback, origin))
        } finally { context.deleteSharedPreferences("oauth_test") }
    }

    @Test fun encryptedTokenSurvivesReopenAndClearsOnLogout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val origin = "https://session.test"
        fun store() = SessionTokenStore(context, origin, file = "token_device_test")
        try {
            val saved = store()
            saved.update("fixture-token")
            assertEquals("fixture-token", store().read())
            saved.clear()
            assertNull(saved.read())
            saved.update("fixture-token-2")
            saved.retire()
            assertNull(saved.read())
            saved.update("late-write")
            assertNull(saved.read())
        } finally {
            context.deleteSharedPreferences("token_device_test")
        }
    }
    @Test fun preservesTextAndRecognizesTrustedLinks() {
        val text = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "draft only")
        assertEquals("draft only", ShareIntentParser.parse(text, origin)?.text)
        val link = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$origin/p/12")
        assertEquals(TuiVozRoute.Thread(0, postId = 12), ShareIntentParser.parse(link, origin)?.route)
        val foreign = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://proxy.test/p/12" + " ".repeat(10_000))
        assertNull(ShareIntentParser.parse(foreign, origin)?.route)
        assertEquals(10_000, ShareIntentParser.parse(ShareIntentParser.sanitized(foreign), origin)?.text?.length)
        assertNull(ShareIntentParser.parse(Intent(Intent.ACTION_SEND).setType("image/png"), origin))
    }
}
