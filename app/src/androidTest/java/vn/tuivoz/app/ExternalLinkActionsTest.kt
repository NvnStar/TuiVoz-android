package vn.tuivoz.app

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.components.*
import vn.tuivoz.app.ui.theme.TuiVozTheme

class ExternalLinkActionsTest {
    @get:Rule val compose = createComposeRule()
    private val intents = mutableListOf<Intent>()
    private var unavailable = false
    private val active = mutableStateOf(true)
    private lateinit var inspect: (String) -> Unit
    private lateinit var context: Context
    private val heading = "Liên kết bên ngoài"
    private val url = "https://actual.example:8443/a%2Fb?q=%20&other=1#end"

    private fun fixture(content: @Composable () -> Unit = {}, check: (ForumReadFixture) -> Unit) {
        ForumReadFixture { 404 to "{}" }.use { fixture ->
            compose.setContent {
                val base = LocalContext.current
                context = remember(base) {
                    object : ContextWrapper(base) {
                        override fun startActivity(intent: Intent) {
                            if (unavailable) throw ActivityNotFoundException()
                            intents += intent
                        }
                    }
                }
                CompositionLocalProvider(LocalContext provides context, LocalEntryActive provides active.value,
                    LocalEndpointRepository provides fixture.repository) {
                    TuiVozTheme(DisplayPreferences(dataSaving = "on")) {
                        ExternalLinkHost {
                            inspect = linkInspector()
                            content()
                        }
                    }
                }
            }
            check(fixture)
            compose.waitForIdle()
            assertTrue(fixture.requests.isEmpty())
        }
    }

    @Test fun mixedLinksShowRealHostAndCopyExactDestination() = fixture({
        PostContent("[url=${url.replace("&", "&amp;")}]trusted.example[/url] or [url=http://second.example/]second[/url]")
    }) {
        val line = compose.onNodeWithText("trusted.example", substring = true)
        val layouts = mutableListOf<TextLayoutResult>()
        line.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        line.performTouchInput { click(layout.getBoundingBox(2).center) }
        compose.onNodeWithText(heading).assertIsDisplayed()
        compose.onNodeWithText("actual.example").assertIsDisplayed()
        compose.onNodeWithText(url).assertHasNoClickAction()
        compose.onNodeWithText("Sao chép liên kết").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText(heading).assertDoesNotExist()
        compose.runOnIdle {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
        line.performTouchInput { click(layout.getBoundingBox(layout.layoutInput.text.text.indexOf("second")).center) }
        compose.onNodeWithText("second.example").assertIsDisplayed()
        compose.onNodeWithText("Hủy").performClick()
        assertTrue(intents.isEmpty())
    }

    @Test fun selectionNeverLaunches() = fixture({ PostContent("Select ordinary words here [url=$url]this link[/url]") }) {
        val text = compose.onNodeWithText("Select ordinary", substring = true)
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        text.performTouchInput { longClick(layouts.single().getBoundingBox(3).center) }
        compose.onNodeWithText(heading).assertDoesNotExist()
        assertTrue(intents.isEmpty())
    }

    @Test fun holdingALinkNeverLeavesTheApp() = fixture({ PostContent("[url=$url]this link[/url]") }) {
        compose.onNodeWithText("this link", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(intents.isEmpty())
    }

    @Suppress("DEPRECATION")
    @Test fun failedChooserKeepsCopyAndSuccessfulDoubleActivationDispatchesOnce() = fixture {
        val long = url + "a%2F".repeat(700)
        compose.runOnIdle { inspect(long); unavailable = true }
        compose.onNodeWithText(long).assertExists()
        val open = compose.onNodeWithText("Mở bằng…")
        open.performScrollTo().performClick()
        compose.onNodeWithText("Sao chép liên kết").assertIsEnabled()
        assertTrue(intents.isEmpty())
        compose.runOnIdle { unavailable = false }
        open.performSemanticsAction(SemanticsActions.OnClick) { it(); it() }
        compose.onNodeWithText(heading).assertDoesNotExist()
        val chooser = intents.single()
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val view = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals(long, view.dataString)
        assertNull(view.`package`)
        assertNull(view.component)
        assertNull(view.extras)
        assertEquals(0, view.flags)
    }

    @Test fun invalidInactiveRetiredAndStaleRequestsAreIgnored() = fixture { fixture ->
        compose.runOnIdle {
            listOf("file:///path", "javascript:alert(1)", "https://user@example.org/", "http:/missing",
                "https://example.org/%GG", url + "a".repeat(4096)).forEach(inspect)
        }
        compose.onNodeWithText(heading).assertDoesNotExist()
        val stale = inspect
        compose.runOnIdle { inspect(url) }
        compose.onNodeWithText(heading).assertExists()
        compose.runOnIdle { active.value = false }
        compose.onNodeWithText(heading).assertDoesNotExist()
        compose.runOnIdle { inspect(url); active.value = true }
        compose.runOnIdle { stale(url); fixture.repository.api.retire(); inspect(url) }
        compose.onNodeWithText(heading).assertDoesNotExist()
        assertTrue(intents.isEmpty())
    }

    @Test fun mediaFallbacksOnlyInspect() = fixture({
        Column {
            PostContent("[media=youtube]Abc123[/media]")
            PostContent("[media=flickr]Abc123[/media]")
            PostContent("[media=douyin]123456[/media]")
        }
    }) {
        for ((label, destination) in listOf("Mở youtube" to "https://www.youtube.com/watch?v=Abc123",
            "Mở ảnh Flickr" to "https://flic.kr/p/Abc123", "Mở trên Douyin" to "https://www.douyin.com/video/123456")) {
            compose.onNodeWithText(label, substring = true).performClick()
            compose.onNodeWithText(destination).assertIsDisplayed()
            compose.onNodeWithText("Hủy").performClick()
        }
        assertTrue(intents.isEmpty())
    }
}
