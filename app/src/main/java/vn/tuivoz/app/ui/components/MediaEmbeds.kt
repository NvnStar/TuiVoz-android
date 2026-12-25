/** Douyin and Flickr rich media parsing, validation, and native rendering. */
package vn.tuivoz.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import vn.tuivoz.app.LocalMediaPreferencesReady
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.api.effectiveDataSaving
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class FlickrEmbed(
    val provider: String,
    val type: String,
    val title: String,
    val imageUrl: String?,
    val thumbnailUrl: String?,
    val width: Int,
    val height: Int,
    val webPage: String?,
    val url: String?
)

data class DouyinVideo(
    val id: String,
    val embedUrl: String,
    val pageUrl: String
)

sealed interface DouyinTarget {
    data class Video(val video: DouyinVideo, val originalUrl: String? = null) : DouyinTarget
    data class ShortLink(val url: String) : DouyinTarget
}

object MediaEmbeds {
    private val flickrKeyRegex = Regex("[A-Za-z0-9_-]{3,32}")
    private val douyinIdRegex = Regex("\\d{6,25}")
    private val douyinShortPath = Regex("^/[A-Za-z0-9_-]{4,32}/?$")
    private val douyinVideoPath = Regex("^/(?:share/)?video/(\\d{6,25})(?:/|$)")
    private val douyinHosts = setOf("www.douyin.com", "douyin.com", "www.iesdouyin.com", "iesdouyin.com")
    private val flickrImageHosts = setOf(
        "live.staticflickr.com", "staticflickr.com",
        "farm1.staticflickr.com", "farm2.staticflickr.com", "farm3.staticflickr.com",
        "farm4.staticflickr.com", "farm5.staticflickr.com", "farm6.staticflickr.com",
        "farm8.staticflickr.com", "farm9.staticflickr.com"
    )
    private val flickrPageHosts = setOf("www.flickr.com", "flickr.com", "flic.kr")
    private val flickrCache = ConcurrentHashMap<String, FlickrEmbed>()

    fun flickrKey(text: String): String? {
        val value = text.trim()
        if (flickrKeyRegex.matches(value)) return value
        val uri = safeHttpsUri(value) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.rawPath.orEmpty()
        return when {
            host == "flic.kr" -> Regex("^/p/([A-Za-z0-9_-]{3,32})/?$").matchEntire(path)?.groupValues?.get(1)
            host in setOf("www.flickr.com", "flickr.com") ->
                path.trimEnd('/').substringAfterLast('/').takeIf { flickrKeyRegex.matches(it) }
            else -> null
        }
    }

    fun flickrTarget(site: String?, text: String): String? =
        if (site.equals("flickr", ignoreCase = true) || site == null) flickrKey(text) else null

    fun cachedFlickr(key: String): FlickrEmbed? = flickrCache[key]

    fun cacheFlickr(key: String, value: FlickrEmbed) { flickrCache[key] = value }

    fun parseFlickrOembed(raw: String, key: String? = null): FlickrEmbed? {
        val root = runCatching { ApiPayloadReader.root(raw) }.getOrNull() ?: return null
        val provider = cleanText(string(root, "provider"), 60).ifBlank { "Flickr" }
        val type = cleanText(string(root, "type"), 40)
        val title = cleanText(string(root, "title"), 200)
        val imageUrl = safeFlickrImage(string(root, "url"))
        val thumbnailUrl = safeFlickrImage(string(root, "thumbnail_url")) ?: imageUrl
        val webPageRaw = string(root, "web_page")
        val webPage = safeFlickrPage(webPageRaw)
        val urlPage = safeFlickrPage(string(root, "url"))
        val fallbackPage = key?.takeIf(::validFlickrKey)?.let { "https://flic.kr/p/$it" }
        val page = webPage ?: urlPage ?: fallbackPage
        val width = intValue(root, "width")
        val height = intValue(root, "height")
        if (thumbnailUrl == null && page == null && title.isBlank()) return null
        return FlickrEmbed(
            provider = provider,
            type = type,
            title = title,
            imageUrl = imageUrl,
            thumbnailUrl = thumbnailUrl,
            width = width,
            height = height,
            webPage = page,
            url = safeFlickrPage(string(root, "url")) ?: page ?: imageUrl
        )
    }

    fun validFlickrKey(key: String): Boolean = flickrKeyRegex.matches(key)

    fun canonicalDouyin(id: String): DouyinVideo? {
        if (!douyinIdRegex.matches(id)) return null
        return DouyinVideo(
            id = id,
            embedUrl = "https://open.douyin.com/player/video?vid=$id&autoplay=0",
            pageUrl = "https://www.douyin.com/video/$id"
        )
    }

    fun isAllowedDouyinEmbed(value: String): Boolean {
        val uri = safeHttpsUri(value) ?: return false
        if (uri.rawFragment != null) return false
        if (uri.host?.lowercase(Locale.ROOT) != "open.douyin.com") return false
        if (uri.rawPath != "/player/video") return false
        val query = uri.rawQuery.orEmpty()
        val id = query.split('&').firstNotNullOfOrNull { part ->
            val pieces = part.split('=', limit = 2)
            if (pieces.size == 2 && pieces[0] == "vid") return@firstNotNullOfOrNull pieces[1]
            null
        } ?: return false
        return douyinIdRegex.matches(id)
    }

    fun isAllowedDouyinPage(value: String): Boolean {
        val uri = safeHttpsUri(value) ?: return false
        if (uri.host?.lowercase(Locale.ROOT) != "www.douyin.com") return false
        return Regex("^/video/\\d{6,25}/?$").matches(uri.rawPath.orEmpty())
    }

    fun douyinVideoId(value: String): String? {
        val uri = safeHttpsUri(value) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host !in douyinHosts) return null
        return douyinVideoPath.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
    }

    fun douyinShortUrl(value: String): String? {
        val uri = safeHttpsUri(value) ?: return null
        if (uri.host?.lowercase(Locale.ROOT) != "v.douyin.com") return null
        if (!douyinShortPath.matches(uri.rawPath.orEmpty())) return null
        return value.trim()
    }

    fun douyinTarget(site: String?, value: String): DouyinTarget? {
        val text = value.trim()
        if (text.isEmpty()) return null
        if (site != null && !site.equals("douyin", true)) return null
        if (site?.equals("douyin", true) == true) {
            canonicalDouyin(text)?.let { return DouyinTarget.Video(it) }
        }
        douyinVideoId(text)?.let { id ->
            return canonicalDouyin(id)?.let { DouyinTarget.Video(it, text) }
        }
        douyinShortUrl(text)?.let { return DouyinTarget.ShortLink(it) }
        return null
    }

    fun douyinLink(value: String): Boolean = douyinVideoId(value) != null || douyinShortUrl(value) != null

    fun parseDouyinResolution(raw: String): DouyinVideo? {
        val root = runCatching { ApiPayloadReader.root(raw) }.getOrNull() ?: return null
        val id = string(root, "id").trim()
        if (!douyinIdRegex.matches(id)) return null
        val embed = string(root, "embed").trim()
        val page = string(root, "page").trim()
        if (!isAllowedDouyinEmbed(embed) || !isAllowedDouyinPage(page)) return null
        return DouyinVideo(id = id, embedUrl = embed, pageUrl = page)
    }

    fun isAllowedMediaNavigation(url: String): Boolean = isAllowedDouyinEmbed(url)

    fun openSafeExternal(context: Context, value: String?, allowedHosts: Set<String>? = null): Boolean {
        val uri = safeHttpsUri(value) ?: return false
        if (allowedHosts != null && uri.host?.lowercase(Locale.ROOT) !in allowedHosts) return false
        return try {
            CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(value))
            true
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value)))
                true
            } catch (_: Exception) { false }
        }
    }

    private fun safeFlickrImage(value: String): String? {
        val uri = safeHttpsUri(value) ?: return null
        if (uri.host?.lowercase(Locale.ROOT) !in flickrImageHosts) return null
        return value.trim()
    }

    private fun safeFlickrPage(value: String): String? {
        val uri = safeHttpsUri(value) ?: return null
        if (uri.host?.lowercase(Locale.ROOT) !in flickrPageHosts) return null
        return value.trim()
    }

    internal fun safeHttpsUri(value: String?): URI? {
        val candidate = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 4096 && it.none(Char::isISOControl) } ?: return null
        return runCatching {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "https" || uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
                uri.rawAuthority.endsWith(':') || (uri.port != -1 && uri.port !in 1..65535)
            ) null else uri
        }.getOrNull()
    }

    private fun string(root: JsonObject, key: String): String =
        (root[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }.orEmpty()

    private fun intValue(root: JsonObject, key: String): Int =
        (root[key] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..100_000 } ?: 0

    private fun cleanText(value: String, max: Int): String =
        value.filter { !it.isISOControl() || it == '\n' || it == '\t' }
            .replace(Regex("\\s+"), " ").trim().take(max)
}

@Composable
internal fun FlickrEmbedCard(repository: TuiVozRepository, key: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = LocalDisplayPreferences.current
    val saving = remember(settings.dataSaving) { effectiveDataSaving(context, settings.dataSaving) }
    val fallback = "https://flic.kr/p/$key"
    var data by remember(key) { mutableStateOf(MediaEmbeds.cachedFlickr(key)) }
    var loading by remember(key) { mutableStateOf(false) }
    var failed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, saving) {
        if (saving) return@LaunchedEffect
        if (data == null) {
            loading = true
            failed = false
            val result = try {
                withContext(Dispatchers.IO) {
                    val raw = repository.oembed("flickr", key)
                    MediaEmbeds.parseFlickrOembed(raw, key)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                null
            }
            loading = false
            if (result != null) {
                data = result
                MediaEmbeds.cacheFlickr(key, result)
            } else {
                failed = true
            }
        }
    }
    if (saving || data == null) {
        Column(modifier) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = { MediaEmbeds.openSafeExternal(context, fallback, setOf("flic.kr", "www.flickr.com")) }) {
                Text(if (saving) "Mở ảnh Flickr (tiết kiệm dữ liệu)" else if (failed) "Mở Flickr trong trình duyệt" else "Đang tải Flickr…")
            }
            if (!saving && !failed && loading) Text("Đang tải thông tin Flickr…", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val value = data ?: return
    val proxy = settings.proxyImages.takeIf { LocalMediaPreferencesReady.current }
    val page = value.webPage ?: fallback
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 1.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val image = value.thumbnailUrl ?: value.imageUrl
            val source = image?.let { ImageDisplayOptions.source(it, repository.origin, proxy) }
            if (source != null) {
                AsyncImage(
                    model = rememberScopedImageRequest(source, "embed"),
                    contentDescription = value.title.ifBlank { "Flickr" },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 320.dp)
                )
            }
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(value.provider, style = MaterialTheme.typography.labelMedium)
                if (value.title.isNotBlank()) Text(value.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { MediaEmbeds.openSafeExternal(context, page, setOf("www.flickr.com", "flickr.com", "flic.kr")) }) {
                    Text("Xem trên Flickr")
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DouyinEmbedCard(repository: TuiVozRepository, target: DouyinTarget, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = LocalDisplayPreferences.current
    val saving = remember(settings.dataSaving) { effectiveDataSaving(context, settings.dataSaving) }
    var resolved by remember(target) {
        mutableStateOf((target as? DouyinTarget.Video)?.video)
    }
    var loading by remember(target) { mutableStateOf(false) }
    var failed by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target, saving) {
        if (saving || resolved != null) return@LaunchedEffect
        if (target is DouyinTarget.ShortLink) {
            loading = true
            failed = false
            val result = try {
                withContext(Dispatchers.IO) { MediaEmbeds.parseDouyinResolution(repository.douyin(target.url)) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                null
            }
            loading = false
            if (result != null) resolved = result else failed = true
        }
    }
    val fallbackUrl = when (target) {
        is DouyinTarget.ShortLink -> target.url
        is DouyinTarget.Video -> target.originalUrl ?: target.video.pageUrl
    }
    if (saving) {
        Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 1.dp) {
            Column(Modifier.padding(8.dp)) {
                Text("Video Douyin · tiết kiệm dữ liệu")
                TextButton(onClick = { MediaEmbeds.openSafeExternal(context, fallbackUrl, setOf("www.douyin.com", "douyin.com", "www.iesdouyin.com", "iesdouyin.com", "v.douyin.com")) }) {
                    Text("Mở trên Douyin")
                }
            }
        }
        return
    }
    if (loading) {
        Column(modifier) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Đang tìm video Douyin…", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val video = resolved
    if (video == null) {
        TextButton(onClick = { MediaEmbeds.openSafeExternal(context, fallbackUrl, setOf("www.douyin.com", "douyin.com", "www.iesdouyin.com", "iesdouyin.com", "v.douyin.com")) }) {
            Text(if (failed) "Mở trên Douyin" else "Mở liên kết Douyin")
        }
        return
    }
    var playing by remember(video.embedUrl) { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) { onDispose { webView?.destroy(); webView = null } }
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 1.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (playing) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            this.settings.javaScriptEnabled = true
                            this.settings.allowFileAccess = false
                            this.settings.allowContentAccess = false
                            @Suppress("DEPRECATION")
                            this.settings.allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            this.settings.allowUniversalAccessFromFileURLs = false
                            this.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            this.settings.setSupportMultipleWindows(false)
                            this.settings.domStorageEnabled = false
                            this.settings.databaseEnabled = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    handleNavigation(view, request.url?.toString().orEmpty())
                                @Deprecated("Deprecated in Java")
                                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                                    handleNavigation(view, url)
                                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                    if (!url.isNullOrBlank() && url != "about:blank" && !MediaEmbeds.isAllowedMediaNavigation(url)) {
                                        view.stopLoading()
                                        MediaEmbeds.openSafeExternal(view.context, url, setOf("open.douyin.com", "www.douyin.com", "douyin.com"))
                                    }
                                }
                                private fun handleNavigation(view: WebView, url: String): Boolean {
                                    if (MediaEmbeds.isAllowedMediaNavigation(url)) return false
                                    MediaEmbeds.openSafeExternal(view.context, url, setOf("open.douyin.com", "www.douyin.com", "douyin.com"))
                                    return true
                                }
                            }
                            webView = this
                            loadUrl(video.embedUrl)
                        }
                    },
                    update = { view -> if (view.url != video.embedUrl) view.loadUrl(video.embedUrl) },
                    modifier = Modifier.fillMaxWidth().height(360.dp)
                )
            } else {
                Column(Modifier.padding(8.dp)) {
                    Text("Video Douyin", style = MaterialTheme.typography.titleSmall)
                    Button(onClick = { playing = true }) { Text("▶ Phát video Douyin") }
                }
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = {
                    MediaEmbeds.openSafeExternal(context, video.pageUrl, setOf("www.douyin.com", "douyin.com"))
                }) { Text("Mở trên Douyin") }
            }
        }
    }
}
