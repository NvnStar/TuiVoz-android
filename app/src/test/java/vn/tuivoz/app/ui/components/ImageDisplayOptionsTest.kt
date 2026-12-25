package vn.tuivoz.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import vn.tuivoz.app.data.api.ApiOrigin

class ImageDisplayOptionsTest {
    @Test fun proxyOnlyWrapsRemoteHttpsImagesAndEncodesTarget() {
        val origin = checkNotNull(ApiOrigin.parse("https://tuivoz.example"))
        assertEquals("https://cdn.example/image.png", ImageDisplayOptions.source("https://cdn.example/image.png", origin, false))
        assertEquals("https://tuivoz.example/api/image-download?url=https%3A%2F%2Fcdn.example%2Fa%3Fx%3D1", ImageDisplayOptions.source("https://cdn.example/a?x=1", origin, true))
        assertEquals("https://tuivoz.example/local.png", ImageDisplayOptions.source("https://tuivoz.example/local.png", origin, true))
        val proxied = "https://tuivoz.example/api/image-download?url=https%3A%2F%2Ftuivoz.example%3A8443%2Fa%2520b.png"
        assertEquals(proxied, ImageDisplayOptions.source("https://tuivoz.example:8443/a%20b.png", origin, true))
        assertEquals(proxied, ImageDisplayOptions.source(proxied, origin, true))
        assertEquals(null, ImageDisplayOptions.source("http://cdn.example/image.png", origin, false))
        assertEquals(null, ImageDisplayOptions.source("https://cdn.example/image.png", origin, null))
    }

    @Test fun optimizedSizingIsOnlyAppliedWhenEnabled() {
        assertEquals(500, ImageDisplayOptions.optimizedMaxHeight(true))
        assertEquals(null, ImageDisplayOptions.optimizedMaxHeight(false))
    }
}
