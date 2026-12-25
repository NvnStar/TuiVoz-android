/** OAuth callback and hosted mobile-login configuration checks. */
package vn.tuivoz.app.data.auth

import vn.tuivoz.app.data.api.OAuthConfig
import vn.tuivoz.app.data.api.TuiVozApi
import org.junit.Assert.*
import org.junit.Test

class OAuthCoordinatorTest {
    private fun config(origin: String = "https://voz.vn") = OAuthConfig(
        siteUrl = "https://voz.vn/",
        clientId = "client",
        redirectUri = "vozma26://oauth",
        scopes = "thread:read user:read search:read",
        authorizeUrl = "$origin/api/v1/auth/mobile-login",
        apiBaseUrl = origin,
        directAuthorizeUrl = "https://voz.vn/oauth2/authorize"
    )

    @Test fun proxyMutationsAlwaysReloadServerIdentity() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val sessions = SessionRepository(api)
            fun envelope(data: String) = """{"ok":true,"data":$data}"""
            fun expect(action: String, body: String, user: Long?, mutate: () -> vn.tuivoz.app.data.api.SessionStatus) {
                server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(envelope("""{"token":"next-token"}""")))
                val status = if (user == null) """{"loggedIn":false}""" else """{"loggedIn":true,"me":{"user_id":$user}}"""
                server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(envelope(status)))
                assertEquals(user, mutate().me?.userId)
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertEquals("/api/v1/auth/$action", request.path)
                assertEquals(body, request.body.readUtf8())
                assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
                assertEquals("/api/v1/auth/status", server.takeRequest().path)
            }
            expect("exchange", """{"code":"abc","verifier":"original"}""", 1) { sessions.exchange("abc", "original") }
            expect("switch", """{"user_id":2}""", 2) { sessions.switchAccount(2) }
            expect("logout", """{"user_id":2}""", 1) { sessions.logout(2) }
            expect("logout", "{}", null) { sessions.logout() }
            val count = server.requestCount
            assertThrows(IllegalStateException::class.java) { sessions.exchange("code", "verifier", "stale-activation") }
            assertEquals(count, server.requestCount)
        }
    }

    @Test fun rejectedSwitchHeaderCannotReplaceThePreviousCredential() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val sessions = SessionRepository(api)
            api.sessionStore.update("current-account")
            server.enqueue(okhttp3.mockwebserver.MockResponse()
                .setResponseCode(403)
                .addHeader("X-Voz-Session", "rejected-target")
                .setBody("""{"ok":false,"error":{"code":"forbidden","message":"Không được chuyển tài khoản.","status":403}}"""))
            assertThrows(vn.tuivoz.app.data.api.ApiError::class.java) { sessions.switchAccount(99) }
            assertEquals("current-account", api.sessionStore.read())
        }
    }

    @Test fun incompleteIdentityKeepsCredentialUnverifiedUntilACompleteStatus() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val sessions = SessionRepository(api)
            fun envelope(data: String) = """{"ok":true,"data":$data}"""
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(envelope(
                """{"loggedIn":false,"me":null,"token":"retained-token","accounts":[{"user_id":7,"username":"Other"}]}"""
            )))
            val incomplete = sessions.current()
            assertFalse(incomplete.verified)
            assertFalse(incomplete.loggedIn)
            assertEquals("retained-token", api.sessionStore.read())

            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(envelope(
                """{"loggedIn":true,"me":{"user_id":7,"username":"Other"},"accounts":[{"user_id":7,"username":"Other"}]}"""
            )))
            val complete = sessions.current()
            assertTrue(complete.verified)
            assertEquals(7L, complete.me?.userId)
        }
    }

    @Test fun confirmedGuestClearsCredentialBeforeTheNextRequest() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            api.sessionStore.update("old-account")
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(
                """{"ok":true,"data":{"loggedIn":false,"me":null,"accounts":[],"token":null}}"""
            ))
            val guest = SessionRepository(api).current()
            assertTrue(guest.verified)
            assertFalse(guest.loggedIn)
            assertNull(api.sessionStore.read())
            assertEquals("Bearer old-account", server.takeRequest().getHeader("Authorization"))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"ok":true,"data":{}}"""))
            api.callRaw("/api/v1/nodes")
            assertNull(server.takeRequest().getHeader("Authorization"))
        }
    }

    @Test fun missingIdentityAndMissingGuestEvidenceRemainUnverifiedWithoutLosingCredential() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val sessions = SessionRepository(api)
            api.sessionStore.update("retained-account")
            listOf("{}", """{"loggedIn":true,"me":null,"accounts":[]}""",
                """{"loggedIn":false,"me":null}""").forEach { body ->
                server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"ok":true,"data":$body}"""))
                assertFalse(sessions.current().verified)
                assertEquals("retained-account", api.sessionStore.read())
            }
        }
    }

    @Test fun requestUsesHostedMobileLoginAndSpaceDelimitedScopes() {
        val hosted = config()
        assertEquals(listOf("thread:read", "user:read", "search:read"), OAuthCoordinator.scopes(hosted))
        assertEquals("https://voz.vn/api/v1/auth/mobile-login", hosted.authorizeUrl)
        assertEquals("https://voz.vn/oauth2/authorize", hosted.directAuthorizeUrl)
    }

    @Test fun configCannotSelectAnotherIssuerAuthorityOrCallback() {
        val valid = config()
        OAuthCoordinator.validateConfig(valid, "https://voz.vn")
        listOf(
            valid.copy(clientId = " "),
            valid.copy(siteUrl = "https://proxy.example"),
            valid.copy(siteUrl = "https://voz.vn:443"),
            valid.copy(authorizeUrl = "https://voz.vn/oauth2/authorize?foo=bar"),
            valid.copy(authorizeUrl = "https://voz.vn/oauth2/authorize#foo"),
            valid.copy(authorizeUrl = "https://user@voz.vn/oauth2/authorize"),
            valid.copy(authorizeUrl = "https://proxy.example/api/v1/auth/mobile-login"),
            valid.copy(apiBaseUrl = ""),
            valid.copy(apiBaseUrl = "https://proxy.example"),
            valid.copy(directAuthorizeUrl = "https://proxy.example/oauth2/authorize"),
            valid.copy(redirectUri = "vozma26://oauth?foo=bar")
        ).forEach { rejected ->
            assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.validateConfig(rejected, "https://voz.vn") }
        }
    }

    @Test fun loopbackHttpIsAllowedForFixtureOriginOnly() {
        val loopback = config("http://localhost:3000")
        OAuthCoordinator.validateProbeConfig(loopback, "http://localhost:3000", "http://localhost:3000")
        val remote = config("http://proxy.example")
        assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.validateConfig(remote, "http://proxy.example") }
        val hosted = OAuthConfig(
            siteUrl = "https://voz.vn", clientId = "client", redirectUri = "vozma26://oauth", scopes = "thread:read",
            authorizeUrl = "https://proxy.example/api/v1/auth/mobile-login", apiBaseUrl = "https://proxy.example",
            directAuthorizeUrl = "https://voz.vn/oauth2/authorize"
        )
        OAuthCoordinator.validateConfig(hosted, "https://proxy.example")
    }

    @Test fun probeAllowsOnlyConfiguredEmulatorHttpAndPreservesHttpsPort80() {
        val guest = config("http://10.0.2.2:3000")
        OAuthCoordinator.validateProbeConfig(guest, "http://10.0.2.2:3000", "http://10.0.2.2:3000")
        assertThrows(IllegalArgumentException::class.java) {
            OAuthCoordinator.validateProbeConfig(guest, "http://10.0.2.2:3001", "http://10.0.2.2:3000")
        }
        val httpsPort80 = config("https://proxy.example:80")
        OAuthCoordinator.validateConfig(httpsPort80, "https://proxy.example:80")
    }

    @Test fun rejectsMismatchedState() { assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.callbackCode("bad", "expected", "c", "v") } }
    @Test fun acceptsCodeAndOriginalVerifier() { assertEquals("code" to "verifier", OAuthCoordinator.callbackCode("s", "s", "code", "verifier")) }
    @Test fun rejectsMissingStateCodeAndVerifier() {
        listOf(
            arrayOf(null, null, "code", "verifier"),
            arrayOf("state", "state", "", "verifier"),
            arrayOf("state", "state", "code", null)
        ).forEach { values ->
            assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.callbackCode(values[0], values[1], values[2], values[3]) }
        }
    }

    @Test fun rejectsExpiredFutureAndMissingRequests() {
        OAuthCoordinator.validateAge(1_000L, 601_000L)
        assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.validateAge(1_000L, 601_001L) }
        assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.validateAge(1_000L, 999L) }
        assertThrows(IllegalArgumentException::class.java) { OAuthCoordinator.validateAge(0L, 1_000L) }
    }
}
