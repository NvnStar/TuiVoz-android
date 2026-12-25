/** Device contract for PNG snapshot encoding and read-granted share intents. */
package vn.tuivoz.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.components.createPostSnapshotIntent
import vn.tuivoz.app.ui.components.PostSnapshotShare
import vn.tuivoz.app.ui.components.writePostSnapshot
import vn.tuivoz.app.ui.theme.TuiVozTheme

class PostSnapshotShareTest {
    @get:Rule val compose = createComposeRule()

    @Test fun screenshotPreferenceHidesTheSnapshotAction() {
        compose.setContent {
            TuiVozTheme(DisplayPreferences(postScreenshot = false)) {
                PostSnapshotShare(314, "member", "body", "https://proxy.test/p/314")
            }
        }
        compose.onNodeWithText("Chia sẻ").performClick()
        compose.onNodeWithText("TuiVoz · proxy.test").assertIsDisplayed()
        compose.onNodeWithText("Voz · voz.vn").assertIsDisplayed()
        compose.onNodeWithText("Sao chép liên kết").assertIsDisplayed()
        compose.onNodeWithText("Chia sẻ…").assertIsDisplayed()
        compose.onAllNodesWithText("Chia sẻ dưới dạng ảnh").assertCountEquals(0)
    }

    @Test fun writesPngAndGrantsSharesheetReadAccess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(96, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
        var file: java.io.File? = null
        try {
            val uri = writePostSnapshot(context, 314, bitmap)
            file = context.cacheDir.resolve("shared-posts").listFiles()?.singleOrNull { it.name.startsWith("post-314-") }
            assertNotNull(file)
            assertTrue(uri.toString().startsWith("content://${context.packageName}.files/"))
            val decoded = BitmapFactory.decodeStream(context.contentResolver.openInputStream(uri))
            assertEquals(96, decoded.width)
            assertEquals(48, decoded.height)
            val intent = createPostSnapshotIntent(uri, "https://proxy.test/p/314")
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("image/png", intent.type)
            assertEquals(uri, intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            assertEquals("https://proxy.test/p/314", intent.getStringExtra(Intent.EXTRA_TEXT))
            assertNotNull(intent.clipData)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        } finally {
            file?.delete()
            bitmap.recycle()
        }
    }
}
