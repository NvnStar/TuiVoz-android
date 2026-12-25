package vn.tuivoz.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class PostImageViewerTest {
    @Test fun fitZoomAndPanRespectEachAxisAndCentroid() {
        val view = Size(300f, 600f)
        val image = Size(900f, 300f)
        val zoom = ImageTransform().change(view, image, 2f, Offset(60f, 30f))
        assertEquals(Offset(-60f, 0f), zoom.offset)
        val max = zoom.change(view, image, 8f, drag = Offset(2000f, -2000f))
        assertEquals(ImageTransform(4f, Offset(450f, 0f)), max)
        assertEquals(ImageTransform(), max.change(view, image, .1f))
        assertEquals(Offset.Zero, max.change(Size(800f, 50f), image, 1f).offset)
    }
}
