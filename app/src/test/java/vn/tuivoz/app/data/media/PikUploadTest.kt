/** pik.vn image preparation, validation, hashing, upload fields, and response parsing. */
package vn.tuivoz.app.data.media

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.api.TuiVozRepository

class PikUploadTest {
    private fun processor(
        bytes: ByteArray = "processed-image".toByteArray(),
        format: String = "webp",
        width: Int = 800,
        height: Int = 600,
        originalWidth: Int = 4000,
        originalHeight: Int = 3000
    ) = PikImageProcessor { _, _ ->
        PikProcessedImage(bytes, format, width, height, originalWidth, originalHeight)
    }

    @Test fun rejectsUnsupportedTypesEmptyOversizedAndCorruptInputs() {
        val names = listOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp", "image/avif")
        names.forEach { assertTrue(PikUpload.isAllowed(it)) }
        assertFalse(PikUpload.isAllowed("image/svg+xml"))
        assertFalse(PikUpload.isAllowed(""))

        fun rejected(mime: String?, bytes: ByteArray, processor: PikImageProcessor = processor()) {
            assertThrows(IllegalArgumentException::class.java) {
                PikUpload.prepare("photo.jpg", mime, bytes, processor)
            }
        }
        rejected("image/svg+xml", byteArrayOf(1))
        rejected("image/png", ByteArray(0))
        rejected("image/png", ByteArray(PikUpload.MAX_ORIGINAL_BYTES + 1))
        rejected("image/png", byteArrayOf(1), PikImageProcessor { _, _ -> throw IllegalStateException("corrupt") })
        rejected("image/png", byteArrayOf(1), PikImageProcessor { _, _ ->
            PikProcessedImage(byteArrayOf(1), "png", 10, 10, 10, 10)
        })
        rejected("image/png", byteArrayOf(1), PikImageProcessor { _, _ ->
            PikProcessedImage(ByteArray(0), "webp", 10, 10, 10, 10)
        })
        rejected("image/png", byteArrayOf(1), processor(originalWidth = PikUpload.MAX_ORIGINAL_DIMENSION + 1))
        rejected("image/png", byteArrayOf(1), processor(width = PikUpload.MAX_DIMENSION + 1))
        rejected("image/png", byteArrayOf(1), processor(width = 0))
    }

    @Test fun preparesHashFileNameMimeAndBoundedOriginalName() {
        val bytes = "encoded-webp".toByteArray()
        val longName = "folder/" + "a".repeat(140) + ".png"
        val prepared = PikUpload.prepare(longName, "IMAGE/PNG", byteArrayOf(9), processor(bytes = bytes))
        val hash = PikUpload.sha256Hex(bytes)
        assertEquals(hash, prepared.hash)
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in "0123456789abcdef" })
        assertEquals("webp", prepared.format)
        assertEquals(hash + ".webp", prepared.fileName)
        assertEquals("image/webp", prepared.mimeType)
        assertArrayEquals(bytes, prepared.bytes)
        assertEquals(800, prepared.width)
        assertEquals(600, prepared.height)
        assertEquals(4000, prepared.originalWidth)
        assertEquals(3000, prepared.originalHeight)
        assertEquals("a".repeat(120), prepared.name)

        val jpeg = PikUpload.prepare("  ", "image/jpeg", byteArrayOf(1), processor(format = "jpeg"))
        assertEquals("image", jpeg.name)
        assertEquals("image/jpeg", jpeg.mimeType)
        assertTrue(jpeg.fileName.endsWith(".jpg"))
    }

    @Test fun parsesUploadEnvelopeAndRejectsUnsafeReturnedUrls() {
        val parsed = PikUpload.parseUpload(
            """{"url":"https://i.pik.vn/abc.webp","deleteUrl":"https://i.pik.vn/delete/abc","exists":true}"""
        )
        assertEquals("https://i.pik.vn/abc.webp", parsed.url)
        assertEquals("https://i.pik.vn/delete/abc", parsed.deleteUrl)
        assertTrue(parsed.exists)
        val noDelete = PikUpload.parseUpload("""{"url":"https://i.pik.vn/abc.webp"}""")
        assertEquals("", noDelete.deleteUrl)
        assertFalse(noDelete.exists)

        for (raw in listOf(
            """{"url":"http://i.pik.vn/abc.webp"}""",
            """{"url":"https://user@i.pik.vn/abc.webp"}""",
            """{"url":"javascript:alert(1)"}""",
            """{"url":""}""",
            """{"url":"https://i.pik.vn/abc.webp","deleteUrl":"http://i.pik.vn/delete"}"""
        )) {
            assertThrows(IllegalArgumentException::class.java) { PikUpload.parseUpload(raw) }
        }
    }

    @Test fun uploadsMultipartAsFilePartAndParsesEnvelope() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody(
                """{"ok":true,"data":{"url":"https://i.pik.vn/hash.webp","deleteUrl":"https://i.pik.vn/delete/hash","exists":false}}"""
            ))
            val repo = TuiVozRepository(server.url("/").toString())
            val prepared = PikUpload.prepare("photo.png", "image/png", byteArrayOf(7), processor(bytes = "bytes".toByteArray()))
            val result = PikUpload.upload(repo, prepared)
            assertEquals("https://i.pik.vn/hash.webp", result.url)
            assertEquals("https://i.pik.vn/delete/hash", result.deleteUrl)
            assertFalse(result.exists)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v1/pik/upload", request.path)
            assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary="))
            val body = request.body.readUtf8()
            assertTrue(body.contains("name=\"hash\"\r\n\r\n${prepared.hash}"))
            assertTrue(body.contains("name=\"format\"\r\n\r\nwebp"))
            assertTrue(body.contains("name=\"name\"\r\n\r\nphoto.png"))
            assertTrue(body.contains("name=\"file\"; filename=\"${prepared.fileName}\""))
            assertTrue(body.contains("Content-Type: image/webp"))
        }
    }
}
