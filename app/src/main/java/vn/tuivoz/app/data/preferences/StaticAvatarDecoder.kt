/** Decodes only the first frame when static avatar mode is enabled. */
package vn.tuivoz.app.data.preferences

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.ImageDecoder
import android.os.Build
import java.nio.ByteBuffer

object StaticAvatarDecoder {
    fun firstFrame(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) return null
        if (Build.VERSION.SDK_INT >= 28) {
            val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val bitmap = Bitmap.createBitmap(drawable.intrinsicWidth.coerceAtLeast(1), drawable.intrinsicHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            Canvas(bitmap).also { canvas -> drawable.setBounds(0, 0, bitmap.width, bitmap.height); drawable.draw(canvas) }
            return bitmap
        }
        val movie = Movie.decodeByteArray(bytes, 0, bytes.size)
        if (movie != null) {
            val width = movie.width().coerceAtLeast(1)
            val height = movie.height().coerceAtLeast(1)
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                movie.setTime(0)
                Canvas(bitmap).drawMovieFrame(movie)
            }
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun Canvas.drawMovieFrame(movie: Movie) {
        movie.draw(this, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
