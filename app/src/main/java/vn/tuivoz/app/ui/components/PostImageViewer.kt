package vn.tuivoz.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import vn.tuivoz.app.ui.theme.pressGlyph

internal data class ImageTransform(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    fun change(view: Size, image: Size, zoom: Float, center: Offset = Offset.Zero, drag: Offset = Offset.Zero): ImageTransform {
        if (view.isEmpty() || image == Size.Unspecified || image.isEmpty()) return ImageTransform()
        val fit = minOf(view.width / image.width, view.height / image.height)
        val next = (scale * zoom).coerceIn(1f, 4f)
        val proposed = center + (offset - center) * (next / scale) + drag
        fun bound(value: Float, dimension: Float, viewport: Float): Float {
            val limit = ((dimension * fit * next - viewport) / 2f).coerceAtLeast(0f)
            return if (limit == 0f) 0f else value.coerceIn(-limit, limit)
        }
        return ImageTransform(next, Offset(bound(proposed.x, image.width, view.width), bound(proposed.y, image.height, view.height)))
    }
}

@Composable internal fun PostImageViewer(
    painter: Painter, description: String, save: (() -> Unit)? = null, saveError: String? = null, close: () -> Unit
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var viewport by remember { mutableStateOf(Size.Zero) }
        var transform by remember(painter) { mutableStateOf(ImageTransform()) }
        fun change(zoom: Float, center: Offset = Offset.Zero, drag: Offset = Offset.Zero) {
            transform = transform.change(viewport, painter.intrinsicSize, zoom, center, drag)
        }
        Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { viewport = it.toSize(); change(1f) }) {
            Image(painter, description, Modifier.fillMaxSize()
                .pointerInput(painter) {
                    detectTransformGestures { centroid, pan, zoom, _ -> change(zoom, centroid - Offset(size.width / 2f, size.height / 2f), pan) }
                }.pointerInput(painter) {
                    detectTapGestures(onDoubleTap = {
                        if (transform.scale > 1f) transform = ImageTransform()
                        else change(2f, it - Offset(size.width / 2f, size.height / 2f))
                    })
                }.graphicsLayer {
                    scaleX = transform.scale; scaleY = transform.scale
                    translationX = transform.offset.x; translationY = transform.offset.y
                })
            @Composable fun ViewerButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
                val interactions = remember { MutableInteractionSource() }
                IconButton(onClick, interactionSource = interactions) {
                    Icon(icon, label, tint = Color.White, modifier = Modifier.pressGlyph(interactions))
                }
            }
            Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().background(Color.Black.copy(alpha = .7f))) {
                if (save != null) ViewerButton("Lưu ảnh…", Icons.Default.Download, save)
                ViewerButton("Thu nhỏ", Icons.Default.Remove) { change(.5f) }
                ViewerButton("Đặt lại", Icons.Default.Refresh) { transform = ImageTransform() }
                ViewerButton("Phóng to", Icons.Default.Add) { change(2f) }
                ViewerButton("Đóng", Icons.Default.Close, close)
            }
            if (save != null && saveError != null) Text(saveError, color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().background(Color.Black))
        }
    }
}
