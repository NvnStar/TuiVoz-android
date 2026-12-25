/** Displays remote avatars with an optional frozen first frame and scoped caching. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.tuivoz.app.LocalMediaPreferencesReady
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.TuiVozApi
import vn.tuivoz.app.data.cache.CacheScope
import vn.tuivoz.app.data.preferences.StaticAvatarDecoder
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences

/**
 * Builds a Coil request with a stable cache key scoped to the endpoint namespace.
 * Protected/authenticated resources additionally include the verified account scope
 * (or `pending` while session verification is incomplete).
 */
@Composable
internal fun rememberScopedImageRequest(
    source: String?,
    kind: String,
    accountScoped: Boolean = false
): ImageRequest? {
    val context = LocalContext.current
    val repository = endpointRepository()
    val scopeKey = repository.origin.namespace
    val accountScope = if (accountScoped) repository.viewerCacheScope()?.accountScope ?: CacheScope.PENDING else CacheScope.PUBLIC
    return remember(source, kind, scopeKey, accountScope, context) {
        source?.let { url ->
            val cacheKey = "$kind|$scopeKey|$accountScope|$url"
            ImageRequest.Builder(context).data(url)
                .memoryCacheKey(cacheKey).diskCacheKey(cacheKey).build()
        }
    }
}

@Composable fun MemberLabel(name: String, avatar: String?, style: TextStyle = MaterialTheme.typography.titleSmall) {
    val label = name.ifBlank { "Thành viên" }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MemberAvatar(label, avatar)
        Text(label, style = style)
    }
}

@Composable internal fun MemberAvatar(name: String, avatar: String?, modifier: Modifier = Modifier) {
    AvatarSlot(name, avatar, 36.dp, MaterialTheme.typography.labelLarge, modifier)
}

@Composable
internal fun AvatarSlot(name: String, avatar: String?, size: Dp, initialsStyle: TextStyle, modifier: Modifier = Modifier) {
    val preferences = LocalDisplayPreferences.current
    val repository = endpointRepository()
    val viewerScope = repository.viewerCacheScope()?.accountScope
    val proxy = preferences.proxyImages.takeIf { LocalMediaPreferencesReady.current }
    val source = avatar?.let { ImageDisplayOptions.source(it, repository.origin, proxy) }
    val label = name.ifBlank { "Thành viên" }
    Surface(modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            key(repository, viewerScope, source, preferences.staticAvatars) {
                var loaded by remember { mutableStateOf(false) }
                if (!loaded) Text(label.take(1).uppercase(), style = initialsStyle)
                if (source != null) AvatarImage(source, preferences.staticAvatars, Modifier.fillMaxSize()) { loaded = it }
            }
        }
    }
}

@Composable fun AvatarImage(url: String, static: Boolean, modifier: Modifier = Modifier, onLoaded: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val repository = endpointRepository()
    val scopeKey = repository.origin.namespace
    if (!static) {
        val model = rememberScopedImageRequest(url, "avatar")
        key(repository, model) {
            AsyncImage(model, "Ảnh đại diện", modifier, contentScale = ContentScale.Crop,
                onLoading = { onLoaded(false) }, onSuccess = { onLoaded(true) }, onError = { onLoaded(false) })
        }
        return
    }
    val app = context.applicationContext as TuiVozApplication
    val accountScope = repository.viewerCacheScope()?.accountScope ?: vn.tuivoz.app.data.cache.CacheScope.PENDING
    val cacheKey = "static-avatar|$scopeKey|$accountScope|$url"
    var bitmap by remember(repository, cacheKey) { mutableStateOf(app.images.peekBitmap(cacheKey)) }
    LaunchedEffect(repository, cacheKey) {
        if (bitmap == null) {
            bitmap = try {
                val bytes = app.images.bytes(cacheKey) {
                    repository.api.downloadImage(url, TuiVozApi.MAX_AVATAR_BYTES)
                }
                withContext(Dispatchers.Default) { StaticAvatarDecoder.firstFrame(bytes) }?.also {
                    app.images.putBitmap(cacheKey, it)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                null
            }
        }
        onLoaded(bitmap != null)
    }
    val image = bitmap
    if (image != null) Image(image.asImageBitmap(), "Ảnh đại diện", modifier, contentScale = ContentScale.Crop)
    else Box(modifier)
}
