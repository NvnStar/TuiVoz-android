/** Application container for the native TuiVoz client. */
package vn.tuivoz.app

import android.app.Application
import android.content.Context
import android.util.LruCache
import androidx.annotation.VisibleForTesting
import androidx.room.Room
import androidx.room.withTransaction
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path.Companion.toOkioPath
import java.io.File
import java.security.MessageDigest
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.api.TuiVozApi
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.auth.SessionTokenStore
import vn.tuivoz.app.data.auth.SessionRepository
import vn.tuivoz.app.data.cache.CachePolicy
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.local.AppDatabase
import vn.tuivoz.app.data.local.DraftRepository
import vn.tuivoz.app.data.preferences.PreferencesStore
import vn.tuivoz.app.data.preferences.EndpointStore
import vn.tuivoz.app.ui.screens.ForumSnapshotStore

/**
 * App-scoped protected/static image store. Keeps bounded memory bytes plus a bounded
 * disk LRU keyed by endpoint namespace + account/attachment identity. Cleared on
 * logout/account switch, endpoint retirement, and the Settings clear action.
 */
internal class ScopedImageStore(
    rootProvider: () -> File,
    private val maxBytes: Long = 128L * 1024 * 1024,
    maxMemoryBytes: Int = 16 * 1024 * 1024,
    maxBitmapBytes: Int = 8 * 1024 * 1024
) {
    private val root by lazy(rootProvider)
    private val memory = object : LruCache<String, ByteArray>(maxMemoryBytes) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
    private val bitmaps = object : LruCache<String, android.graphics.Bitmap>(maxBitmapBytes) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }
    private class Flight(val work: Deferred<ByteArray>, var waiters: Int = 0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class Request(val key: String, val refresh: Boolean)
    private val flights = mutableMapOf<Request, Flight>()
    private val diskLock = Mutex()
    @Volatile private var generation = 0L
    private var diskBytes = -1L

    private fun fileFor(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(root, "$digest.img")
    }

    fun peek(key: String): ByteArray? = memory.get(key)
    fun peekBitmap(key: String): android.graphics.Bitmap? = bitmaps.get(key)
    fun putBitmap(key: String, bitmap: android.graphics.Bitmap) { bitmaps.put(key, bitmap) }

    suspend fun bytes(key: String, refresh: Boolean = false, loader: suspend () -> ByteArray): ByteArray {
        val request = Request(key, refresh)
        val flight = synchronized(flights) {
            val current = flights[request]?.takeUnless { it.work.isCompleted }
            val entry = current ?: run {
                val admitted = generation
                // A retry must publish after an older read, even if that read fails.
                val prior = flights[Request(key, !refresh)]?.work
                Flight(scope.async(start = CoroutineStart.LAZY) {
                    prior?.join()
                    loadBytes(key, loader, admitted, refresh)
                }).also { flights[request] = it }
            }
            entry.waiters++
            entry
        }
        try {
            flight.work.start()
            return flight.work.await()
        } finally {
            val cancel = synchronized(flights) {
                flight.waiters--
                if (flights[request] === flight && (flight.waiters == 0 || flight.work.isCompleted)) flights.remove(request)
                flight.waiters == 0 && !flight.work.isCompleted
            }
            if (cancel) flight.work.cancel()
        }
    }

    private suspend fun loadBytes(key: String, loader: suspend () -> ByteArray, admitted: Long, refresh: Boolean): ByteArray {
        if (!refresh) diskLock.withLock {
            if (generation != admitted) throw CancellationException("Image cache cleared")
            val file = fileFor(key)
            val cached = memory.get(key) ?: if (file.isFile) {
                runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }?.also { memory.put(key, it) }
            } else null
            if (cached != null) {
                if (file.isFile) file.setLastModified(System.currentTimeMillis())
                return cached
            }
        }
        val loaded = loader()
        write(key, loaded, admitted)
        return loaded
    }

    private suspend fun write(key: String, bytes: ByteArray, admitted: Long) {
        diskLock.withLock {
            currentCoroutineContext().ensureActive()
            if (generation != admitted) throw CancellationException("Image cache cleared")
            memory.put(key, bytes)
            runCatching {
                root.mkdirs()
                val target = fileFor(key)
                if (diskBytes < 0) diskBytes = scanBytesLocked()
                val previous = if (target.isFile) target.length() else 0L
                val temp = File(root, "${target.name}.tmp")
                temp.writeBytes(bytes)
                if (!temp.renameTo(target)) {
                    target.writeBytes(bytes)
                    temp.delete()
                }
                target.setLastModified(System.currentTimeMillis())
                diskBytes = (diskBytes - previous + target.length()).coerceAtLeast(0)
                if (diskBytes > maxBytes) trimLocked()
            }
        }
    }

    private fun scanBytesLocked(): Long =
        root.listFiles()?.filter { it.isFile && it.name.endsWith(".img") }?.sumOf { it.length() } ?: 0L

    private fun trimLocked() {
        val files = root.listFiles()?.filter { it.isFile && it.name.endsWith(".img") }
        if (files == null) {
            diskBytes = 0L
            return
        }
        var total = files.sumOf { it.length() }
        if (total > maxBytes) {
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= maxBytes) break
                val length = file.length()
                if (file.delete()) total -= length
            }
            total = scanBytesLocked()
        }
        diskBytes = total
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        val detached = diskLock.withLock {
            val prior = synchronized(flights) {
                generation++
                flights.values.toList().also { flights.clear() }
            }
            memory.evictAll()
            bitmaps.evictAll()
            root.listFiles()?.forEach { it.delete() }
            diskBytes = 0L
            prior
        }
        detached.forEach { it.work.cancel() }
    }
}

class TuiVozApplication : Application(), coil3.SingletonImageLoader.Factory {
    internal data class EndpointState(
        val selection: EndpointStore.Selection? = null,
        val services: EndpointServices? = null,
        val checking: Boolean = false,
        val committing: Boolean = false,
        val error: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableEndpoint = MutableStateFlow(EndpointState())
    internal val endpoint = mutableEndpoint.asStateFlow()
    internal val defaultOrigin by lazy { ApiOrigin.fromBuild(BuildConfig.TUIVOZ_API_BASE_URL) }
    internal lateinit var endpointStore: EndpointStore
        private set
    private lateinit var database: AppDatabase
    internal lateinit var readCache: ReadCacheRepository
        private set
    internal val forumSnapshots = ForumSnapshotStore()
    internal val images by lazy { ScopedImageStore({ File(filesDir, "scoped_images") }) }
    lateinit var preferences: PreferencesStore
        private set
    private var change: Job? = null
    @VisibleForTesting @Volatile internal var endpointTransport: okhttp3.Interceptor? = null

    internal fun readCacheOrNull(): ReadCacheRepository? = if (::readCache.isInitialized) readCache else null

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .memoryCache {
            MemoryCache.Builder().maxSizeBytes(CachePolicy.IMAGE_MEMORY_MAX_BYTES).build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "image_cache").apply { mkdirs() }.toOkioPath())
                .maxSizeBytes(CachePolicy.IMAGE_DISK_MAX_BYTES)
                .build()
        }
        .components {
            // Let each follower recheck Coil's caches with its own requested decode size.
            class PublicPostImages : coil3.intercept.Interceptor {
                private val locks = mutableMapOf<String, Pair<Mutex, Int>>()
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult {
                    val request = chain.request
                    val key = request.diskCacheKey
                    if (key == null || !key.startsWith("post-image|") || !request.diskCachePolicy.readEnabled ||
                        !request.diskCachePolicy.writeEnabled) return chain.proceed()
                    val mutex = synchronized(locks) {
                        val entry = locks[key] ?: (Mutex() to 0)
                        locks[key] = entry.first to entry.second + 1
                        entry.first
                    }
                    try {
                        return mutex.withLock { chain.proceed() }
                    } finally {
                        synchronized(locks) {
                            val remaining = locks.getValue(key).second - 1
                            if (remaining == 0) locks.remove(key) else locks[key] = mutex to remaining
                        }
                    }
                }
            }
            add(PublicPostImages())
            add(OkHttpNetworkFetcherFactory(callFactory = {
                okhttp3.OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                    .addInterceptor { chain ->
                        if (!chain.request().url.isHttps) throw java.io.IOException("Ảnh yêu cầu HTTPS.")
                        chain.proceed(chain.request())
                    }.build()
            }))
        }.build()

    // Standalone Compose hosts can render fixtures without activating the configured server.
    private val fixture by lazy {
        val loopback = ApiOrigin.fromBuild("http://127.0.0.1:1")
        createServices(EndpointStore.Selection(loopback, "standalone", null), standalone = true)
    }
    internal val repository get() = fixture.repository
    internal val drafts get() = fixture.drafts
    internal val sessions get() = fixture.sessions

    override fun onCreate() {
        super.onCreate()
        preferences = PreferencesStore(applicationContext)
        endpointStore = EndpointStore(applicationContext, defaultOrigin)
        database = Room.databaseBuilder(applicationContext, AppDatabase::class.java, "tuivoz-local.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
        readCache = ReadCacheRepository(database.readCache())
        scope.launch(Dispatchers.IO) {
            DraftRepository(database.drafts()).cleanup()
            readCache.prune()
        }
        scope.launch {
            endpointStore.selection.catch { error ->
                if (error !is java.io.IOException) throw error
                emit(EndpointStore.Selection(defaultOrigin, null, null))
                showEndpointError("Không đọc được lựa chọn máy chủ trên thiết bị.")
            }.collect(::publish)
        }
    }

    private fun publish(selection: EndpointStore.Selection) {
        val current = mutableEndpoint.value
        if (current.selection == selection) return
        val prior = current.services
        val services = when {
            prior != null && prior.activation == selection.activation -> prior
            else -> {
                prior?.retire()
                selection.activation?.let { createServices(selection) }
            }
        }
        mutableEndpoint.value = current.copy(selection = selection, services = services)
    }

    private fun createServices(selection: EndpointStore.Selection, standalone: Boolean = false): EndpointServices {
        val tokenStore = SessionTokenStore(
            applicationContext, selection.origin.value,
            file = if (standalone) "fixture_cookie" else "session_cookie",
            activation = requireNotNull(selection.activation)
        )
        val repository = TuiVozRepository(selection.origin, tokenStore, endpointTransport)
        if (::readCache.isInitialized) repository.readCache = readCache
        repository.onReadCacheInvalidated = { origin -> forumSnapshots.clearOrigin(origin) }
        val drafts = DraftRepository(
            database.drafts(),
            namespace = if (standalone) null else selection.origin.namespace,
            legacyOwner = if (standalone) ({ null }) else ({ endpointStore.legacyDraftOwner.first() }),
            transaction = { action ->
                database.withTransaction {
                    if (repository.api.retired) throw CancellationException("Endpoint changed")
                    action()
                }
            }
        )
        val onRetire: () -> Unit = {
            val origin = selection.origin.namespace
            forumSnapshots.clearOrigin(origin)
            scope.launch(Dispatchers.IO) {
                if (::readCache.isInitialized) readCache.clearOrigin(origin)
                images.clear()
                clearImageCaches()
            }
        }
        return EndpointServices(
            selection, tokenStore, repository, SessionRepository(repository.api), drafts,
            if (::readCache.isInitialized) readCache else ReadCacheRepository(database.readCache()),
            onRetire
        )
    }

    /** Clears viewer-scoped snapshots and both image caches on logout/account switch. */
    internal suspend fun clearViewerCaches(repository: TuiVozRepository? = null) {
        forumSnapshots.clear()
        if (::readCache.isInitialized) {
            repository?.origin?.namespace?.let { readCache.clearViewerScopes(it) }
                ?: readCache.clearViewerScopes(defaultOrigin.namespace)
            val current = mutableEndpoint.value.selection?.origin?.namespace
            if (current != null && current != repository?.origin?.namespace) readCache.clearViewerScopes(current)
        }
        images.clear()
        clearImageCaches()
    }

    internal suspend fun clearAllCaches() {
        forumSnapshots.clear()
        if (::readCache.isInitialized) readCache.clearAll()
        images.clear()
        clearImageCaches()
    }

    private suspend fun clearImageCaches() {
        val loader = SingletonImageLoader.get(applicationContext)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }

    internal fun candidate(input: String): ApiOrigin? = ApiOrigin.parse(input)
        ?: defaultOrigin.takeIf { !it.isHttps && ApiOrigin.parseGuest(input) == it }

    internal fun clearEndpointError() {
        mutableEndpoint.value = mutableEndpoint.value.copy(error = null)
    }

    internal fun choose(origin: ApiOrigin, useDefault: Boolean, offlineReset: Boolean = false) {
        val current = mutableEndpoint.value
        val expected = current.selection ?: return
        if (current.checking || current.committing || (offlineReset && current.services == null)) return
        mutableEndpoint.value = current.copy(checking = !offlineReset, committing = offlineReset, error = null)
        change = scope.launch {
            try {
                if (!offlineReset) {
                    try {
                        TuiVozApi.probe(origin, endpointTransport, configuredGuestOrigin = origin.takeIf { !it.isHttps })
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        showEndpointError("Không kiểm tra được máy chủ. Hãy kiểm tra HTTPS, kết nối và cấu hình TuiVoz rồi thử lại.")
                        return@launch
                    }
                }
                ensureActive()
                mutableEndpoint.value = mutableEndpoint.value.copy(checking = false, committing = true)
                val committed = endpointStore.commit(expected, origin, useDefault)
                if (committed) publish(endpointStore.selection.first())
                else showEndpointError("Máy chủ đã thay đổi. Hãy kiểm tra lại địa chỉ.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showEndpointError("Không lưu được máy chủ. Hãy thử lại.")
            } finally {
                mutableEndpoint.value = mutableEndpoint.value.copy(checking = false, committing = false)
            }
        }
    }

    internal fun cancelEndpointCheck() {
        if (mutableEndpoint.value.checking) change?.cancel()
    }

    private fun showEndpointError(message: String) {
        mutableEndpoint.value = mutableEndpoint.value.copy(error = message)
    }
}
