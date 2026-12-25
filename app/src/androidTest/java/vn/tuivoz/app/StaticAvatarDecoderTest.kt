/** Device check that static avatar mode decodes a GIF frame. */
package vn.tuivoz.app

import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import vn.tuivoz.app.data.preferences.StaticAvatarDecoder

class StaticAvatarDecoderTest {
    @Test fun decodesFirstFrameFromGif() {
        val bytes = Base64.decode("R0lGODlhAQABAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAAAQABAAAIBAABBAQAIfkEAQoAAQAsAAAAAAEAAQCBAP8AAAAAAAAAAAAACAQAAQQEADs=", Base64.DEFAULT)
        val bitmap = StaticAvatarDecoder.firstFrame(bytes)
        assertNotNull(bitmap)
        assertEquals(1, bitmap?.width)
        assertEquals(1, bitmap?.height)
    }
}
