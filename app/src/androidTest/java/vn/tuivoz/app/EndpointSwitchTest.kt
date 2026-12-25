package vn.tuivoz.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ActivityScenario
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.preferences.EndpointStore
import vn.tuivoz.app.data.preferences.endpoints
import vn.tuivoz.app.data.preferences.ForumHomePreferences
import vn.tuivoz.app.data.preferences.PreferencesCodec
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class EndpointSwitchTest {
    @get:Rule(order = 0) val fixture = EndpointFixture(confirmed = true)
    @get:Rule(order = 1) val compose = createEmptyComposeRule()

    @Test fun sameOriginAndFailedProbeLeaveTheCurrentActivationUntouched() {
        val active = checkNotNull(fixture.app.endpoint.value.services)
        val failed = checkNotNull(ApiOrigin.parse("https://failed.example"))
        fixture.handle = { chain ->
            if (chain.request().url.host == failed.host) 503 to "{}" else 200 to testOAuthConfig(requestOrigin(chain.request().url))
        }
        fixture.instrumentation.runOnMainSync { fixture.app.choose(active.origin, useDefault = false) }
        runBlocking {
            withTimeout(5_000) { fixture.app.endpoint.first { !it.checking && !it.committing } }
        }
        assertSame(active, fixture.app.endpoint.value.services)
        fixture.instrumentation.runOnMainSync { fixture.app.choose(failed, useDefault = false) }
        runBlocking {
            withTimeout(5_000) { fixture.app.endpoint.first { it.error != null } }
        }
        assertSame(active, fixture.app.endpoint.value.services)
        assertEquals(active.activation, runBlocking { fixture.app.endpointStore.selection.first().activation })
        assertEquals(2, fixture.requests.count { it.url.encodedPath == "/api/v1/config" })
        assertTrue(fixture.requests.none { it.url.host == fixture.app.defaultOrigin.host })
    }

    @Test fun changingOriginsRebuildsNavigationAndKeepsPendingDraftsAndCursorsSeparate() {
        val a = checkNotNull(fixture.app.endpoint.value.services)
        val bOrigin = checkNotNull(ApiOrigin.parse("https://second.example"))
        val pending = """{"message":"A only","sendPending":true}"""
        val oldRequestStarted = CountDownLatch(1)
        val releaseOldResponse = CountDownLatch(1)
        val releaseCheck = CountDownLatch(1)
        val releaseCommit = CompletableDeferred<Unit>()
        fixture.handle = { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/delayed" -> {
                    oldRequestStarted.countDown()
                    check(releaseOldResponse.await(45, TimeUnit.SECONDS))
                    200 to """{"result":"A only"}"""
                }
                "/api/v1/config" -> {
                    check(releaseCheck.await(10, TimeUnit.SECONDS))
                    200 to testOAuthConfig(requestOrigin(chain.request().url))
                }
                else -> 200 to "{}"
            }
        }
        val requestScope = CoroutineScope(Dispatchers.IO)
        val delayed = requestScope.async { runCatching { a.repository.api.read("/api/v1/delayed") } }
        runBlocking {
            a.drafts.save(7, "compose:reply", "42", pending)
            fixture.app.preferences.saveCursor(a.origin.namespace, 7, setOf("a"))
        }
        fun openServer() {
            compose.onNodeWithContentDescription("Cài đặt").performClick()
            compose.onAllNodesWithTag("category-chevron", true).assertCountEquals(7)
            compose.onNodeWithText("Máy chủ API").performScrollTo().performClick()
        }
        fun switchTo(origin: ApiOrigin) {
            openServer()
            compose.onNodeWithText("Địa chỉ máy chủ").performScrollTo()
            compose.onNode(hasSetTextAction() and hasText("Địa chỉ máy chủ")).performTextReplacement(origin.value)
            compose.onNodeWithText("Kiểm tra và lưu").performScrollTo().performClick()
            compose.onNodeWithText("Đổi máy chủ API?").assertIsDisplayed()
            compose.onNodeWithText("Xác nhận").performClick()
            compose.waitUntil(5_000) { fixture.app.endpoint.value.services?.origin == origin }
            compose.onNodeWithContentDescription("Diễn đàn").assertIsSelected()
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                assertTrue(oldRequestStarted.await(5, TimeUnit.SECONDS))
                openServer()
                compose.onNodeWithText("Kiểm tra và lưu").performScrollTo().performClick()
                compose.waitUntil(5_000) { fixture.app.endpoint.value.checking }
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                releaseCheck.countDown()
                compose.waitUntil(5_000) { !fixture.app.endpoint.value.checking }
                compose.onNodeWithText("Địa chỉ máy chủ").assertExists()
                compose.onNodeWithContentDescription("Quay lại").performClick()
                compose.onNodeWithText("Máy chủ API").assertHasClickAction()
                compose.onNodeWithContentDescription("Quay lại").performClick()
                switchTo(bOrigin)
                val b = checkNotNull(fixture.app.endpoint.value.services)
                assertFalse(a.active)
                releaseOldResponse.countDown()
                assertTrue(runBlocking { withTimeout(5_000) { delayed.await().exceptionOrNull() } } is IOException)
                assertNotEquals(a.activation, b.activation)
                runBlocking {
                    assertNull(b.drafts.restore(7, "compose:reply", "42"))
                    assertNull(fixture.app.preferences.cursor(b.origin.namespace, 7).first())
                }
                scenario.recreate()
                assertEquals(b.activation, fixture.app.endpoint.value.services?.activation)
                switchTo(a.origin)
                val restored = checkNotNull(fixture.app.endpoint.value.services)
                assertFalse(b.active)
                assertNotEquals(a.activation, restored.activation)
                runBlocking {
                    assertEquals(pending, restored.drafts.restore(7, "compose:reply", "42"))
                    assertEquals(setOf("a"), fixture.app.preferences.cursor(restored.origin.namespace, 7).first())
                    restored.drafts.discard(7, "compose:reply", "42")
                }
                val probes = fixture.requests.count { it.url.encodedPath == "/api/v1/config" }
                openServer()
                compose.onNodeWithText("Dùng mặc định").performScrollTo().performClick()
                val locked = CompletableDeferred<Unit>()
                requestScope.launch {
                    fixture.app.endpoints.edit { locked.complete(Unit); releaseCommit.await() }
                }
                runBlocking { withTimeout(5_000) { locked.await() } }
                compose.onNodeWithText("Xác nhận").performClick()
                compose.waitUntil(5_000) { fixture.app.endpoint.value.committing }
                compose.onNodeWithContentDescription("Quay lại").performClick()
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.onNodeWithText("Địa chỉ máy chủ").assertExists()
                releaseCommit.complete(Unit)
                compose.waitUntil(5_000) { fixture.app.endpoint.value.services?.origin == fixture.app.defaultOrigin }
                assertEquals(probes, fixture.requests.count { it.url.encodedPath == "/api/v1/config" })
                assertFalse(restored.active)
            }
        } finally {
            releaseCommit.complete(Unit)
            releaseCheck.countDown()
            releaseOldResponse.countDown()
            runBlocking {
                requestScope.coroutineContext[Job]?.cancelAndJoin()
                fixture.app.endpoint.value.services?.takeIf { it.origin == a.origin }
                    ?.drafts?.discard(7, "compose:reply", "42")
                fixture.app.preferences.saveCursor(a.origin.namespace, 7, emptySet())
            }
        }
    }


    @Test fun forumHomeSelectionsAreIsolatedByAccountAndOriginAndExcludedFromBackup() = runBlocking {
        val firstNs = fixture.origin.namespace
        val secondOrigin = checkNotNull(ApiOrigin.parse("https://second.example"))
        val secondNs = secondOrigin.namespace
        val firstUser = ForumHomePreferences(firstForumId = 33, secondForumId = 44, pinnedIds = listOf(50, 51))
        val secondUser = ForumHomePreferences(firstForumId = 17, secondForumId = 45, pinnedIds = listOf(53))
        val guest = ForumHomePreferences(pinnedIds = listOf(55))
        val otherOrigin = ForumHomePreferences(firstForumId = 33, pinnedIds = listOf(50, 51))
        try {
            val store = fixture.app.preferences
            store.updateForumHome(firstNs, 1) { firstUser }
            store.updateForumHome(firstNs, 2) { secondUser }
            store.updateForumHome(firstNs, 0) { guest }
            store.updateForumHome(secondNs, 1) { otherOrigin }
            assertEquals(firstUser, store.forumHome(firstNs, 1).first())
            assertEquals(secondUser, store.forumHome(firstNs, 2).first())
            assertEquals(guest, store.forumHome(firstNs, 0).first())
            assertEquals(otherOrigin, store.forumHome(secondNs, 1).first())
            assertNotEquals(store.forumHome(firstNs, 1).first(), store.forumHome(secondNs, 1).first())

            // Changing a slot preserves a pin committed meanwhile.
            store.updateForumHome(firstNs, 1) { it.pin(57) }
            store.updateForumHome(firstNs, 1) { it.assignSlot(1, 58) }
            val concurrent = store.forumHome(firstNs, 1).first()
            assertEquals(firstUser.copy(pinnedIds = firstUser.pinnedIds + 57L, secondForumId = 58), concurrent)

            val backup = PreferencesCodec.encode(store.backup.first())
            assertFalse(backup.contains("forum_home"))
            assertFalse(backup.contains("pinnedIds"))
            assertFalse(backup.contains("recentIds"))
            assertTrue(backup.contains("navShortcuts") || backup.contains("settings"))
        } finally {
            val store = fixture.app.preferences
            store.resetForumHome(firstNs, 1)
            store.resetForumHome(firstNs, 2)
            store.resetForumHome(firstNs, 0)
            store.resetForumHome(secondNs, 1)
        }
    }

    @Test fun storedSelectionIsBoundToTheEffectiveOriginAndLegacyOwnerCannotMove() = runBlocking {
        val cache = fixture.app.cacheDir
        val file = File(cache, "${UUID.randomUUID()}.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefs = PreferenceDataStoreFactory.create(scope = scope) { file }
            val first = EndpointStore(prefs, fixture.origin)
            val nextOrigin = checkNotNull(ApiOrigin.parse("https://next.example"))
            assertNull(first.selection.first().activation)
            assertTrue(first.commit(first.selection.first(), fixture.origin, useDefault = true))
            val firstActive = first.selection.first()
            assertTrue(first.associateLegacy(firstActive))
            assertTrue(first.commit(firstActive, fixture.origin, useDefault = false))
            assertEquals(firstActive.activation, first.selection.first().activation)

            val upgraded = EndpointStore(prefs, nextOrigin)
            assertEquals(firstActive, upgraded.selection.first())
            assertTrue(upgraded.commit(firstActive, nextOrigin, useDefault = true))
            val reset = upgraded.selection.first()
            assertNotEquals(firstActive.activation, reset.activation)
            assertFalse(upgraded.commit(firstActive, fixture.origin, useDefault = false))
            assertFalse(upgraded.associateLegacy(reset))
            assertEquals(fixture.origin.namespace, upgraded.legacyDraftOwner.first())
            assertNull(first.selection.first().activation)

            prefs.edit { it[stringPreferencesKey("origin_override")] = "https://bad.example/path" }
            assertNull(upgraded.selection.first().activation)
            assertEquals(nextOrigin, upgraded.selection.first().origin)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            file.delete()
        }
        Unit
    }
}
