package vn.tuivoz.app.data.api

import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.auth.SessionTokenStorage
import vn.tuivoz.app.data.auth.SessionTokenStore
import java.io.IOException
import java.util.concurrent.TimeUnit

class EndpointTransportTest {
    private fun config(origin: String) = """
        {"siteUrl":"https://voz.vn/","clientId":"synthetic","redirectUri":"vozma26://oauth",
         "scopes":"thread:read user:read","authorizeUrl":"$origin/api/v1/auth/mobile-login",
         "apiBaseUrl":"$origin","directAuthorizeUrl":"https://voz.vn/oauth2/authorize","unknown":true}
    """.trimIndent().replace("\n", "")

    private fun envelope(config: String) = """{"ok":true,"data":$config}"""

    @Test fun configuredEmulatorProbeUsesExactOriginWithoutCredentials() = runBlocking {
        val origin = ApiOrigin.fromBuild("http://10.0.2.2:3000")
        val requests = mutableListOf<okhttp3.Request>()
        val transport = okhttp3.Interceptor { chain ->
            val request = chain.request()
            requests += request
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("Fixture").body(envelope(config(origin.value)).toResponseBody("application/json".toMediaType())).build()
        }
        TuiVozApi.probe(origin, transport, configuredGuestOrigin = origin)
        assertTrue(runCatching { TuiVozApi.probe(origin, transport, configuredGuestOrigin = ApiOrigin.fromBuild("http://10.0.2.2:3001")) }.isFailure)
        assertTrue(runCatching { TuiVozApi.probe(origin, transport) }.isFailure)
        assertEquals(3, requests.size)
        requests.forEach { request ->
            assertEquals("http://10.0.2.2:3000/api/v1/config", request.url.toString())
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
        }
    }

    @Test fun latchedResponsesCannotUndoSwitchLogoutOrGuestLogin() = runBlocking {
        for (mode in listOf("switch", "logout", "login")) MockWebServer().use { server ->
            val started = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val guest = """{"loggedIn":false,"me":null,"accounts":[],"token":null}"""
            val signedIn = """{"loggedIn":true,"me":{"user_id":2,"username":"B"},"accounts":[{"user_id":2,"username":"B"}],"token":"account-b"}"""
            val status = java.util.concurrent.atomic.AtomicReference(guest)
            val firstStatus = java.util.concurrent.atomic.AtomicBoolean(true)
            val nextBearer = java.util.concurrent.atomic.AtomicReference<String?>()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val path = request.path?.substringBefore('?')
                    if (path == "/api/v1/me" || mode == "login" && path == "/api/v1/auth/status" && firstStatus.getAndSet(false)) {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        return MockResponse().setBody(envelope(if (mode == "login") guest else "{}"))
                            .addHeader("X-Voz-Session", "late-a")
                    }
                    if (path in setOf("/api/v1/auth/switch", "/api/v1/auth/exchange")) {
                        status.set(signedIn)
                        return MockResponse().setBody(envelope(signedIn))
                    }
                    if (path == "/api/v1/auth/logout") {
                        status.set(guest)
                        return MockResponse().setBody(envelope("""{"loggedOut":true,"loggedIn":false,"me":null,"accounts":[]}"""))
                    }
                    if (path == "/api/v1/auth/status") return MockResponse().setBody(envelope(status.get()))
                    if (path == "/api/v1/nodes") nextBearer.set(request.getHeader("Authorization"))
                    return MockResponse().setBody(envelope("{}"))
                }
            }
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val sessions = vn.tuivoz.app.data.auth.SessionRepository(api)
            if (mode != "login") api.sessionStore.update("account-a")
            val old = async(Dispatchers.IO) { if (mode == "login") sessions.current() else api.callRaw("/api/v1/me") }
            try {
                assertTrue(started.await(2, TimeUnit.SECONDS))
                when (mode) {
                    "switch" -> sessions.switchAccount(2)
                    "logout" -> sessions.logout()
                    else -> sessions.exchange("synthetic-code", "synthetic-verifier")
                }
                release.countDown()
                val late = old.await()
                if (mode == "login") assertFalse((late as SessionStatus).verified)
                val expected = if (mode == "logout") null else "account-b"
                assertEquals(mode, expected, api.sessionStore.read())
                api.callRaw("/api/v1/nodes")
                assertEquals(mode, expected?.let { "Bearer $it" }, nextBearer.get())
            } finally { release.countDown() }
        }
    }

    @Test fun compatibilityProbeIgnoresCookiesAndRejectsRedirectsForeignIssuersAndLargeBodies() = runBlocking {
        MockWebServer().use { candidate ->
            MockWebServer().use { foreign ->
                val origin = ApiOrigin.fromBuild(candidate.url("/").toString())
                val valid = config(origin.value)
                candidate.enqueue(MockResponse().setBody(envelope(valid)).addHeader("Set-Cookie", "voz_session=synthetic"))
                candidate.enqueue(MockResponse().setBody(envelope(valid)))
                repeat(2) {
                    TuiVozApi.probe(origin)
                    val request = candidate.takeRequest()
                    assertEquals("GET", request.method)
                    assertEquals("/api/v1/config", request.path)
                    assertNull(request.getHeader("Cookie"))
                    assertNull(request.getHeader("Authorization"))
                }

                candidate.enqueue(MockResponse().setResponseCode(302).addHeader("Location", foreign.url("/config")))
                assertTrue(runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() is IOException)
                assertEquals(0, foreign.requestCount)
                candidate.enqueue(MockResponse().setBody(envelope(valid.replace("https://voz.vn/", "https://foreign.example/"))))
                assertTrue(runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() is IllegalArgumentException)
                candidate.enqueue(MockResponse().setBody(envelope(valid.replace(origin.value, "https://foreign.example"))))
                assertTrue(runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() is IllegalArgumentException)
                candidate.enqueue(MockResponse().setChunkedBody(" ".repeat(64 * 1024 + 1), 1024))
                assertTrue(runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() is IOException)
                candidate.enqueue(MockResponse().setBody(" ".repeat(64 * 1024 + 1)))
                assertTrue(runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() is IOException)
                candidate.enqueue(MockResponse().setBody("""{"ok":false,"error":{"code":"not_found","message":"missing","status":404}}"""))
                assertTrue(runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() is IOException)
                assertEquals(8, candidate.requestCount)
                assertNull(foreign.takeRequest(200, TimeUnit.MILLISECONDS))
            }
        }
    }

    @Test fun slowProbeTimesOutAndCancellationNeverStartsASecondCall() = runBlocking {
        MockWebServer().use { server ->
            val origin = ApiOrigin.fromBuild(server.url("/").toString())
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val failure = withTimeout(13_000) { runCatching { TuiVozApi.probe(origin) }.exceptionOrNull() }
            assertTrue(failure is java.io.InterruptedIOException)
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val check = launch { TuiVozApi.probe(origin) }
            assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(3, TimeUnit.SECONDS) })
            withTimeout(2_000) { check.cancelAndJoin() }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun redirectedOrReplayableWritesNeverFollowUp() = runBlocking<Unit> {
        MockWebServer().use { server ->
            MockWebServer().use { foreign ->
                val url = server.url("/").toString()
                val api = TuiVozApi(url, fixture = true)
                val post: suspend () -> String = { api.call("/api/v1/posts", "POST", mapOf("message" to "fixture")) }
                val writes: List<suspend () -> String> = listOf(
                    { api.call("/api/v1/auth/exchange", "POST", jsonBody = "{}") },
                    post,
                    { api.upload("/api/v1/attachments", emptyMap(), "fixture.png", byteArrayOf(1), "image/png") },
                    { api.uploadCancellable("/api/v1/attachments", emptyMap(), "fixture.png", byteArrayOf(1), "image/png") }
                )
                for ((index, write) in writes.withIndex()) {
                    server.enqueue(MockResponse().setResponseCode(307).addHeader(
                        "Location", if (index == 0) server.url("/same") else foreign.url("/foreign")
                    ))
                    val error = runCatching { write() }.exceptionOrNull() as ApiError
                    assertTrue(error.uncertain)
                    assertFalse(error.definitivelyRejected)
                }
                server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
                assertTrue((runCatching { post() }.exceptionOrNull() as ApiError).uncertain)
                assertEquals(writes.size + 1, server.requestCount)
                assertEquals(0, foreign.requestCount)
                assertTrue(runCatching { TuiVozApi(url).call("/api/v1/auth/exchange", "POST", jsonBody = "{}") }.exceptionOrNull() is ApiError)
                assertEquals(writes.size + 1, server.requestCount)
                assertThrows(IllegalArgumentException::class.java) {
                    api.call("/api/v2/posts", "POST", mapOf("message" to "fixture"))
                }
            }
        }
    }

    @Test fun bearerTokenIsScopedToApiOriginRotatesAndStaysOffGuestRequests() = runBlocking {
        MockWebServer().use { server ->
            val origin = server.url("/")
            val storage = object : SessionTokenStorage {
                var saved: String? = null
                override fun read() = saved
                override fun write(value: String?) { saved = value }
            }
            val store = SessionTokenStore(storage, origin, "fixture")
            val api = TuiVozApi(origin.toString(), store, fixture = true)
            store.update("first-token")
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"n":1}}""").addHeader("X-Voz-Session", "rotated-token"))
            assertEquals("""{"n":1}""", api.call("/api/v1/me"))
            val first = server.takeRequest()
            assertEquals("Bearer first-token", first.getHeader("Authorization"))
            assertNull(first.getHeader("Cookie"))
            assertEquals("rotated-token", store.read())

            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"n":2}}"""))
            assertEquals("""{"n":2}""", api.call("/api/v1/me"))
            assertEquals("Bearer rotated-token", server.takeRequest().getHeader("Authorization"))

            store.clear()
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"n":3}}"""))
            assertEquals("""{"n":3}""", api.call("/api/v1/me"))
            val guest = server.takeRequest()
            assertNull(guest.getHeader("Authorization"))
            assertNull(guest.getHeader("Cookie"))
        }
    }

    @Test fun delayedResponseCannotRestoreAnOlderBearerAfterAccountChange() = runBlocking {
        MockWebServer().use { server ->
            val origin = server.url("/")
            val storage = object : SessionTokenStorage {
                var saved: String? = null
                override fun read() = saved
                override fun write(value: String?) { saved = value }
            }
            val store = SessionTokenStore(storage, origin, "fixture")
            val api = TuiVozApi(origin.toString(), store, fixture = true)
            store.update("account-a")
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"page":1}}""")
                .addHeader("X-Voz-Session", "late-a")
                .setBodyDelay(300, TimeUnit.MILLISECONDS))
            val first = async(Dispatchers.IO) { api.read("/api/v1/me") }
            val requestA = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("Bearer account-a", requestA.getHeader("Authorization"))
            store.update("account-b")
            first.await()
            assertEquals("account-b", store.read())

            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"page":2}}"""))
            api.read("/api/v1/me")
            assertEquals("Bearer account-b", server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization"))
            assertEquals("account-b", store.read())
        }
    }

    @Test fun attachmentUsesBearerTokenWhileMediaHasNoCredentialsAndBoundsChunkedBodies() = runBlocking {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            val origin = server.url("/")
            val storage = object : SessionTokenStorage {
                var saved: String? = null
                override fun read() = saved
                override fun write(value: String?) { saved = value }
            }
            val store = SessionTokenStore(storage, origin, "activation")
            store.update("fixture-token")
            val api = TuiVozApi(origin.toString(), store, configureTestTls = {
                sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            })
            server.enqueue(MockResponse().setBody("protected"))
            assertEquals("protected", api.attachmentCancellable(1, "a b.png").decodeToString())
            val attachment = server.takeRequest()
            assertEquals("/api/attachment-download?id=1&name=a%20b.png", attachment.path)
            assertEquals("Bearer fixture-token", attachment.getHeader("Authorization"))
            assertNull(attachment.getHeader("Cookie"))
            server.enqueue(MockResponse().setChunkedBody("12345", 2))
            assertTrue(runCatching { api.downloadImage(server.url("/media").toString(), maxBytes = 4) }.exceptionOrNull() is IOException)
            val media = server.takeRequest()
            assertNull(media.getHeader("Authorization"))
            assertNull(media.getHeader("Cookie"))
        }
    }
}
