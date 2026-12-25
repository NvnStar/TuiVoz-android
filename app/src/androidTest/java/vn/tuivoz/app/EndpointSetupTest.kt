package vn.tuivoz.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.TrafficStats
import android.os.Process
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.preferences.endpoints
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal fun fixtureOk(data: String) = """{"ok":true,"data":$data}"""
internal fun fixtureError(status: Int) = """{"ok":false,"error":{"code":"fixture_error","message":"Fixture error","status":$status}}"""
internal fun wrapFixtureResponse(status: Int, body: String): String {
    val trimmed = body.trim()
    if (trimmed.startsWith("{\"ok\":")) return body
    return if (status in 200..299) fixtureOk(body) else fixtureError(status)
}
internal fun requestOrigin(url: HttpUrl): String =
    url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
internal fun testOAuthConfig(origin: String) = """{"siteUrl":"https://voz.vn","clientId":"test","redirectUri":"vozma26://oauth","authorizeUrl":"$origin/api/v1/auth/mobile-login","scopes":"user:read","apiBaseUrl":"$origin","directAuthorizeUrl":"https://voz.vn/oauth2/authorize","extra":true}"""

class EndpointFixture(private val confirmed: Boolean = false) : ExternalResource() {
    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val app get() = instrumentation.targetContext.applicationContext as TuiVozApplication
    val origin = checkNotNull(ApiOrigin.parse("https://first.example:8443"))
    val requests = CopyOnWriteArrayList<Request>()
    @Volatile var handle: (Interceptor.Chain) -> Pair<Int, String> = { chain ->
        200 to if (chain.request().url.encodedPath == "/api/v1/config") testOAuthConfig(requestOrigin(chain.request().url)) else "{}"
    }
    private lateinit var previous: Preferences

    override fun before() {
        app.endpointTransport = Interceptor { chain ->
            requests += chain.request()
            val (status, rawBody) = handle(chain)
            val body = wrapFixtureResponse(status, rawBody)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Fixture").body(body.toResponseBody("application/json".toMediaType())).build()
        }
        runBlocking {
            previous = app.endpoints.data.first()
            app.endpoints.updateData { emptyPreferences() }
            withTimeout(5_000) { app.endpoint.first { it.selection != null && it.services == null } }
            if (confirmed) {
                val expected = app.endpointStore.selection.first()
                check(app.endpointStore.commit(expected, origin, useDefault = false))
                withTimeout(5_000) { app.endpoint.first { it.services?.origin == origin } }
            }
        }
    }

    override fun after() {
        instrumentation.runOnMainSync { app.cancelEndpointCheck() }
        runBlocking {
            app.endpoints.updateData { previous }
            val expected = app.endpointStore.selection.first()
            withTimeout(5_000) { app.endpoint.first { it.selection == expected } }
        }
        app.endpointTransport = null
    }
}

class EndpointSetupTest {
    @get:Rule(order = 0) val fixture = EndpointFixture()
    @get:Rule(order = 1) val compose = createEmptyComposeRule()

    @Test fun setupStaysLocalUntilExplicitSubmissionAndPreservesEditedInput() {
        val initialTx = TrafficStats.getUidTxBytes(Process.myUid())
        val link = AtomicReference<String>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                link.set(intent.dataString)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        fixture.instrumentation.addMonitor(monitor)
        try {
            val shared = Intent(fixture.app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Tin nhắn chưa gửi")
            ActivityScenario.launch<MainActivity>(shared).use { scenario ->
                compose.onNodeWithText("Chọn máy chủ TuiVoz").assertIsDisplayed()
                compose.onNodeWithText(fixture.app.defaultOrigin.value).assertExists()
                val address = compose.onNode(hasSetTextAction())
                // Set the invalid input without opening the keyboard over the submit button.
                val invalid = "https://bad.example/api"
                address.performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(invalid)) }
                address.assert(hasText(invalid))
                compose.onNodeWithText("Tiếp tục").performScrollTo().assertIsDisplayed().performClick()
                compose.onNodeWithText("Nhập địa chỉ HTTPS", substring = true).assertExists()
                assertTrue(fixture.requests.isEmpty())
                compose.onNodeWithText("Dùng địa chỉ mặc định").performScrollTo().performClick()
                compose.onNodeWithText(fixture.app.defaultOrigin.value).assertExists()
                address.performTextReplacement(fixture.origin.value)
                scenario.recreate()
                compose.onNodeWithText(fixture.origin.value).assertExists()
                compose.onNodeWithText("Hướng dẫn tự triển khai", substring = true).performScrollTo().performClick()
                assertEquals("https://github.com/TuiVibe/TuiVoz#deploy", link.get())
                compose.onNodeWithText(fixture.origin.value).assertExists()
                assertTrue(fixture.requests.isEmpty())
                val finalTx = TrafficStats.getUidTxBytes(Process.myUid())
                assertTrue("App UID traffic counters unavailable", initialTx >= 0 && finalTx >= 0)
                assertEquals(initialTx, finalTx)

                compose.onNodeWithText("Tiếp tục").performScrollTo().performClick()
                compose.waitUntil(5_000) { fixture.app.endpoint.value.services != null }
                assertEquals(fixture.origin, fixture.app.endpoint.value.services?.origin)
                assertEquals(1, fixture.requests.count { it.url.encodedPath == "/api/v1/config" })
                assertTrue(fixture.requests.all { fixture.origin.matches(it.url) })
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Đăng nhập để soạn bài").fetchSemanticsNodes().isNotEmpty()
                }
                scenario.recreate()
                compose.onNodeWithText("Chọn máy chủ TuiVoz").assertDoesNotExist()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Đăng nhập để soạn bài").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Quay lại").performClick()
                compose.onNodeWithContentDescription("Diễn đàn").assertIsSelected()
                assertEquals(1, fixture.requests.count { it.url.encodedPath == "/api/v1/config" })
                assertTrue(fixture.requests.none { it.method != "GET" })
            }
        } finally {
            fixture.instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun cancellationAndFailedChecksDoNotStartNormalTraffic() {
        val released = CountDownLatch(1)
        fixture.handle = { chain ->
            if (!released.await(5, TimeUnit.SECONDS) || chain.call().isCanceled()) throw IOException("Cancelled fixture")
            200 to testOAuthConfig(requestOrigin(chain.request().url))
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithText("Tiếp tục").performScrollTo().performClick()
                compose.waitUntil(5_000) { fixture.requests.size == 1 }
                scenario.recreate()
                compose.onNodeWithText("Tiếp tục").assertIsNotEnabled()
                compose.onNodeWithText("Hủy kiểm tra").performScrollTo().performClick()
                released.countDown()
                compose.onNodeWithText("Tiếp tục").assertIsEnabled()
                assertNull(fixture.app.endpoint.value.services)
                assertEquals(1, fixture.requests.size)
                fixture.handle = { 503 to "{}" }
                compose.onNodeWithText("Tiếp tục").performScrollTo().performClick()
                compose.waitUntil(5_000) { fixture.app.endpoint.value.error != null }
                assertNull(fixture.app.endpoint.value.services)
                assertEquals(2, fixture.requests.size)
            }
        } finally {
            released.countDown()
        }
    }
}
