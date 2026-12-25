/** pik.vn image preparation and upload through the TuiVoz API v1 proxy. */
package vn.tuivoz.app.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.TuiVozRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

data class PikPreparedImage(
    val name: String,
    val hash: String,
    val format: String,
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val originalWidth: Int,
    val originalHeight: Int
)

data class PikUploadedImage(val url: String, val deleteUrl: String, val exists: Boolean)

data class PikProcessedImage(
    val bytes: ByteArray,
    val format: String,
    val width: Int,
    val height: Int,
    val originalWidth: Int,
    val originalHeight: Int
)

fun interface PikImageProcessor {
    fun process(bytes: ByteArray, mimeType: String): PikProcessedImage
}

object PikUpload {
    const val MAX_ORIGINAL_BYTES = 12 * 1024 * 1024
    const val MAX_ORIGINAL_DIMENSION = 16384
    const val MAX_DIMENSION = 1920
    const val QUALITY = 0.85f
    val allowedTypes = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp", "image/avif")

    private val defaultProcessor = PikImageProcessor { bytes, mimeType -> processAndroid(bytes, mimeType) }

    fun isAllowed(mimeType: String?): Boolean = mimeType?.lowercase(Locale.ROOT) in allowedTypes

    fun prepare(
        originalName: String?,
        mimeType: String?,
        bytes: ByteArray,
        processor: PikImageProcessor = defaultProcessor
    ): PikPreparedImage {
        val type = mimeType?.trim()?.lowercase(Locale.ROOT).orEmpty()
        require(isAllowed(type)) { "Chỉ hỗ trợ JPEG, PNG, WebP, GIF, BMP hoặc AVIF." }
        require(bytes.isNotEmpty()) { "Tệp ảnh rỗng." }
        require(bytes.size <= MAX_ORIGINAL_BYTES) { "Ảnh quá lớn (tối đa 12 MB)." }
        val processed = try {
            processor.process(bytes, type)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: OutOfMemoryError) {
            throw IllegalArgumentException("Ảnh quá lớn để xử lý.")
        } catch (_: Exception) {
            throw IllegalArgumentException("Không đọc được ảnh.")
        }
        require(processed.bytes.isNotEmpty()) { "Không mã hoá được ảnh." }
        require(processed.originalWidth in 1..MAX_ORIGINAL_DIMENSION && processed.originalHeight in 1..MAX_ORIGINAL_DIMENSION) { "Ảnh vượt quá 16384px." }
        require(processed.format == "webp" || processed.format == "jpeg") { "Định dạng ảnh đã xử lý không hợp lệ." }
        require(processed.width in 1..MAX_DIMENSION && processed.height in 1..MAX_DIMENSION) { "Ảnh sau xử lý vượt quá kích thước cho phép." }
        val hash = sha256Hex(processed.bytes)
        val extension = if (processed.format == "jpeg") "jpg" else processed.format
        val name = originalName.orEmpty().trim().substringAfterLast('/').substringAfterLast('\\').take(120).ifBlank { "image" }
        return PikPreparedImage(
            name = name,
            hash = hash,
            format = processed.format,
            fileName = "$hash.$extension",
            mimeType = "image/${processed.format}",
            bytes = processed.bytes,
            width = processed.width,
            height = processed.height,
            originalWidth = processed.originalWidth,
            originalHeight = processed.originalHeight
        )
    }

    suspend fun upload(repository: TuiVozRepository, prepared: PikPreparedImage): PikUploadedImage {
        val raw = repository.pikUploadCancellable(prepared)
        return parseUpload(raw)
    }

    fun parseUpload(raw: String): PikUploadedImage {
        val root = ApiPayloadReader.root(raw)
        val url = safeHttpsUrl(string(root, "url")) ?: throw IllegalArgumentException("Máy chủ trả về địa chỉ ảnh không hợp lệ.")
        val deleteRaw = string(root, "deleteUrl")
        val deleteUrl = if (deleteRaw.isBlank()) "" else safeHttpsUrl(deleteRaw)
            ?: throw IllegalArgumentException("Máy chủ trả về địa chỉ xoá ảnh không hợp lệ.")
        val exists = (root["exists"] as? JsonPrimitive)?.booleanOrNull ?: false
        return PikUploadedImage(url, deleteUrl, exists)
    }

    fun safeHttpsUrl(value: String?): String? {
        val candidate = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 4096 && it.none(Char::isISOControl) } ?: return null
        return runCatching {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            if (scheme != "https" || host.isNullOrBlank() || uri.rawUserInfo != null ||
                uri.rawAuthority.endsWith(':') || (uri.port != -1 && uri.port !in 1..65535)
            ) null else candidate
        }.getOrNull()
    }

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun string(root: JsonObject, key: String): String =
        (root[key] as? JsonPrimitive)?.content.orEmpty()

    private fun processAndroid(bytes: ByteArray, mimeType: String): PikProcessedImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sourceWidth = bounds.outWidth
        val sourceHeight = bounds.outHeight
        require(sourceWidth > 0 && sourceHeight > 0) { "Không đọc được ảnh." }
        require(maxOf(sourceWidth, sourceHeight) <= MAX_ORIGINAL_DIMENSION) { "Ảnh vượt quá 16384px." }
        var sample = 1
        while (maxOf(sourceWidth / (sample * 2), sourceHeight / (sample * 2)) >= MAX_DIMENSION) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: throw IllegalArgumentException("Không đọc được ảnh.")
        val oriented = applyOrientation(decoded, readOrientation(bytes))
        val scale = minOf(1f, MAX_DIMENSION.toFloat() / maxOf(oriented.width, oriented.height))
        val targetWidth = maxOf(1, Math.round(oriented.width * scale))
        val targetHeight = maxOf(1, Math.round(oriented.height * scale))
        val scaled = if (oriented.width == targetWidth && oriented.height == targetHeight) oriented
            else Bitmap.createScaledBitmap(oriented, targetWidth, targetHeight, true)
        try {
            val webp = encode(scaled, Bitmap.CompressFormat.WEBP, 85)
            if (webp != null) {
                return PikProcessedImage(webp, "webp", targetWidth, targetHeight, sourceWidth, sourceHeight)
            }
            val flattened = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(scaled, 0f, 0f, null)
            val jpeg = encode(flattened, Bitmap.CompressFormat.JPEG, 85)
            flattened.recycle()
            requireNotNull(jpeg) { "Không mã hoá được ảnh." }
            return PikProcessedImage(jpeg, "jpeg", targetWidth, targetHeight, sourceWidth, sourceHeight)
        } finally {
            if (scaled !== oriented) scaled.recycle()
            if (oriented !== decoded) oriented.recycle()
            decoded.recycle()
        }
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        return try {
            if (!bitmap.compress(format, quality, out)) null else out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (_: Exception) { null }
    }

    private fun readOrientation(bytes: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) { bitmap }
    }
}
