/** Device contract for Room read-cache persistence, 1 -> 2 migration, scoped clearing and pruning. */
package vn.tuivoz.app

import android.database.sqlite.SQLiteDatabase
import android.os.StrictMode
import androidx.test.filters.SdkSuppress
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.cache.CachePolicy
import vn.tuivoz.app.data.cache.CacheScope
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.local.AppDatabase
import vn.tuivoz.app.data.local.DraftEntity
import java.io.File
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath

class ReadCacheStoreTest {
    private fun imageTest(block: suspend kotlinx.coroutines.CoroutineScope.(File) -> Unit) = runBlocking {
        val dir = File(context.cacheDir, "image-regression-${System.nanoTime()}")
        try { withTimeout(10000) { block(dir) } } finally { dir.deleteRecursively() }
    }

    @SdkSuppress(minSdkVersion = 28)
    @Test fun imageDiskAccessStaysOffMain() = imageTest { dir ->
        val violations = mutableListOf<Throwable>()
        withContext(Dispatchers.Main) {
            val old = StrictMode.getThreadPolicy()
            try {
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites()
                    .penaltyListener({ it.run() }) { violation ->
                        if (violation.stackTrace.any { it.className.contains("ScopedImageStore") }) violations.add(violation)
                    }.build())
                val store = ScopedImageStore({ dir }, maxBytes = 3)
                store.bytes("large") { ByteArray(5) }
                store.bytes("small") { byteArrayOf(1) }
                store.bytes("small") { error("memory miss") }
                val reopened = ScopedImageStore({ dir })
                reopened.bytes("small") { error("disk miss") }
                reopened.clear()
                yield()
            } finally { StrictMode.setThreadPolicy(old) }
        }
        assertTrue(violations.toString(), violations.isEmpty())
    }

    @Test fun cancellingFirstImageConsumerPreservesOtherWaiters() = imageTest { dir ->
        val store = ScopedImageStore({ dir })
        val calls = AtomicInteger()
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        suspend fun load() = store.bytes("shared") {
            calls.incrementAndGet(); entered.complete(Unit); gate.await(); byteArrayOf(1)
        }
        val first = async { load() }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { load() }
        try { first.cancelAndJoin() } finally { gate.complete(Unit) }
        assertArrayEquals(byteArrayOf(1), second.await())
        assertEquals(1, calls.get())
    }

    @Test fun lastImageWaiterCancelsAndFailureIsRetryable() = imageTest { dir ->
        val store = ScopedImageStore({ dir })
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val only = async { store.bytes("one") {
            entered.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        } }
        entered.await()
        only.cancelAndJoin()
        stopped.await()
        val failure = runCatching { store.bytes("one") { error("offline") } }.exceptionOrNull()
        assertEquals("offline", failure?.message)
        assertArrayEquals(byteArrayOf(2), store.bytes("one") { byteArrayOf(2) })
    }

    @Test fun refreshWaitsForNormalLoadAndReplacesOnlyItsKey() = imageTest { dir ->
        val store = ScopedImageStore({ dir })
        store.bytes("other") { byteArrayOf(3) }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val initial = async { store.bytes("image") {
            entered.complete(Unit); release.await(); byteArrayOf(1)
        } }
        entered.await()
        val calls = AtomicInteger()
        val retries = List(2) {
            async(start = CoroutineStart.UNDISPATCHED) {
                store.bytes("image", refresh = true) { calls.incrementAndGet(); byteArrayOf(2) }
            }
        }
        release.complete(Unit)
        assertArrayEquals(byteArrayOf(1), initial.await())
        retries.awaitAll().forEach { assertArrayEquals(byteArrayOf(2), it) }
        assertEquals(1, calls.get())
        assertArrayEquals(byteArrayOf(2), store.peek("image"))
        val reopened = ScopedImageStore({ dir })
        assertArrayEquals(byteArrayOf(2), reopened.bytes("image") { error("disk miss") })
        assertArrayEquals(byteArrayOf(3), reopened.bytes("other") { error("unrelated eviction") })
    }

    @Test fun clearDetachesInFlightImageBeforeReload() = imageTest { dir ->
        val store = ScopedImageStore({ dir })
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = async { store.bytes("one") {
            entered.complete(Unit)
            withContext(kotlinx.coroutines.NonCancellable) { withTimeout(5000) { release.await() } }
            byteArrayOf(1)
        } }
        entered.await()
        try {
            store.clear()
            val fresh = async(start = CoroutineStart.UNDISPATCHED) { store.bytes("one") { byteArrayOf(2) } }
            release.complete(Unit)
            old.join()
            assertArrayEquals(byteArrayOf(2), fresh.await())
            assertTrue(old.isCancelled)
            assertArrayEquals(byteArrayOf(2), store.peek("one"))
            assertArrayEquals(byteArrayOf(2), ScopedImageStore({ dir }).bytes("one") { error("disk miss") })
        } finally { release.complete(Unit) }
    }

    @Test fun concurrentPublicImagesReuseTransport() = runBlocking {
        val dir = File(context.cacheDir, "coil-test-${System.nanoTime()}")
        val count = AtomicInteger()
        val gate = java.util.concurrent.CountDownLatch(2)
        val distinct = java.util.concurrent.CountDownLatch(2)
        val retries = AtomicInteger()
        val png = java.io.ByteArrayOutputStream().apply {
            android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            count.incrementAndGet()
            when (chain.request().url.query) {
                null -> { gate.countDown(); gate.await(1, java.util.concurrent.TimeUnit.SECONDS) }
                "retry" -> if (retries.incrementAndGet() == 1) throw java.io.IOException("Synthetic failure")
                else -> {
                    distinct.countDown()
                    check(distinct.await(3, java.util.concurrent.TimeUnit.SECONDS))
                }
            }
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").header("Cache-Control", "public, max-age=3600")
                .header("Content-Type", "image/png").body(png.toResponseBody()).build()
        }.build()
        val disk = coil3.disk.DiskCache.Builder().directory(dir.toOkioPath()).build()
        val guard = coil3.SingletonImageLoader.get(context).components.interceptors.first { it.javaClass.simpleName == "PublicPostImages" }
        val loader = coil3.ImageLoader.Builder(context).diskCache(disk).components {
            add(guard)
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { client }))
        }.build()
        try {
            val url = "https://images.invalid/test.png"
            val key = "post-image|fixture|public|$url"
            val request = coil3.request.ImageRequest.Builder(context).data(url).size(32, 32)
                .memoryCacheKey(key).diskCacheKey(key).build()
            suspend fun load(suffix: String = "") {
                val result = loader.execute(request.newBuilder().data(url + suffix)
                    .memoryCacheKey(key + suffix).diskCacheKey(key + suffix).build())
                if (result is coil3.request.ErrorResult) throw result.throwable
            }
            List(2) { async(Dispatchers.Default) { load() } }.awaitAll()
            val cold = count.get()
            load()
            android.util.Log.i("ReaderTest", "cold=$cold warm=${count.get() - cold}")
            assertEquals(cold, count.get())
            assertEquals(1, cold)
            listOf("?one", "?two").map { async(Dispatchers.Default) { load(it) } }.awaitAll()
            assertEquals(3, count.get())
            assertTrue(runCatching { load("?retry") }.exceptionOrNull() is java.io.IOException)
            load("?retry")
            assertEquals(2, retries.get())
        } finally {
            loader.shutdown()
            disk.shutdown()
            dir.deleteRecursively()
        }
    }

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withDatabase(
        name: String = "read-cache-test-${System.nanoTime()}.db",
        createV1: Boolean = false,
        seedV1: (SQLiteDatabase) -> Unit = {},
        maxBytes: Long = CachePolicy.MAX_BYTES,
        maxEntries: Int = CachePolicy.MAX_ENTRIES,
        test: suspend (AppDatabase, ReadCacheRepository) -> Unit
    ) {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        if (createV1) {
            val v1 = SQLiteDatabase.openOrCreateDatabase(file, null)
            try {
                v1.execSQL(
                    "CREATE TABLE `drafts` (`accountId` INTEGER NOT NULL, `kind` TEXT NOT NULL, " +
                        "`destinationId` TEXT NOT NULL, `text` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`accountId`, `kind`, `destinationId`))"
                )
                seedV1(v1)
                v1.version = 1
            } finally {
                v1.close()
            }
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            val cache = ReadCacheRepository(db.readCache(), clock = { 1_000_000L }, maxBytes = maxBytes, maxEntries = maxEntries)
            runBlocking { test(db, cache) }
        } finally {
            db.close()
            file.delete()
            File(file.path + "-wal").delete()
            File(file.path + "-shm").delete()
        }
    }

    @Test fun migrationOneToTwoCreatesCacheAndPreservesDrafts() {
        val draft = DraftEntity(42, "thread", "900", "Bản nháp trước nâng cấp", 123_456L)
        withDatabase(createV1 = true, seedV1 = { db ->
            db.execSQL(
                "INSERT INTO drafts(accountId, kind, destinationId, text, updatedAt) VALUES(?,?,?,?,?)",
                arrayOf<Any>(draft.accountId, draft.kind, draft.destinationId, draft.text, draft.updatedAt)
            )
        }) { db, cache ->
            val restored = db.drafts().get(42, "thread", "900")
            assertEquals(draft, restored)
            assertEquals(0, cache.stats().count)
            cache.put(CacheScope.public("https://origin.test"), CacheKind.DIRECTORY, "nodes", "directory")
            assertEquals("directory", cache.read(CacheScope.public("https://origin.test"), CacheKind.DIRECTORY, "nodes")?.payload)
            assertEquals(draft, db.drafts().get(42, "thread", "900"))
        }
    }

    @Test fun cachePersistsAcrossReopenAndIsolatesOriginAccountAndPage() {
        val name = "read-cache-test-${System.nanoTime()}.db"
        val alice = CacheScope.account("origin-a", 1)
        val bob = CacheScope.account("origin-a", 2)
        val aliceOtherOrigin = CacheScope.account("origin-b", 1)
        val file = context.getDatabasePath(name)
        try {
            var db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_1_2)
                .allowMainThreadQueries()
                .build()
            runBlocking {
                val cache = ReadCacheRepository(db.readCache(), clock = { 10_000L })
                cache.put(alice, CacheKind.THREAD_PAGE, "42", "alice-page-1", page = 1)
                cache.put(alice, CacheKind.THREAD_PAGE, "42", "alice-page-2", page = 2)
                cache.put(bob, CacheKind.THREAD_PAGE, "42", "bob-page-1", page = 1)
                cache.put(aliceOtherOrigin, CacheKind.THREAD_PAGE, "42", "other-origin", page = 1)
                cache.put(CacheScope.public("origin-a"), CacheKind.REACTION_CATALOG, "all", "public-reactions")
            }
            db.close()

            db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_1_2)
                .allowMainThreadQueries()
                .build()
            runBlocking {
                val cache = ReadCacheRepository(db.readCache(), clock = { 10_000L })
                assertEquals("alice-page-1", cache.read(alice, CacheKind.THREAD_PAGE, "42", 1)?.payload)
                assertEquals("alice-page-2", cache.read(alice, CacheKind.THREAD_PAGE, "42", 2)?.payload)
                assertEquals("bob-page-1", cache.read(bob, CacheKind.THREAD_PAGE, "42", 1)?.payload)
                assertEquals("other-origin", cache.read(aliceOtherOrigin, CacheKind.THREAD_PAGE, "42", 1)?.payload)
                assertEquals("public-reactions", cache.read(CacheScope.public("origin-a"), CacheKind.REACTION_CATALOG, "all")?.payload)
                assertNull(cache.read(alice, CacheKind.THREAD_PAGE, "42", 3))
                // Freshness windows survive persistence: 61s later thread page is stale but retained.
                val stale = cache.read(alice, CacheKind.THREAD_PAGE, "42", 1, now = 71_000L)
                assertNotNull(stale)
                assertEquals(false, stale?.fresh)
                val directory = cache.load(CacheScope.public("origin-a"), CacheKind.DIRECTORY, "nodes") { "fresh-directory" }
                assertEquals("fresh-directory", directory.payload)
            }
            db.close()
        } finally {
            file.delete()
            File(file.path + "-wal").delete()
            File(file.path + "-shm").delete()
        }
    }

    @Test fun invalidationAndClearOperationsStayScopedAndNeverTouchDrafts() = withDatabase { db, cache ->
        val draft = DraftEntity(7, "reply", "42", "Giữ nguyên nháp", 99L)
        db.drafts().put(draft)
        val aliceA = CacheScope.account("origin-a", 7)
        val bobA = CacheScope.account("origin-a", 8)
        val aliceB = CacheScope.account("origin-b", 7)
        val publicA = CacheScope.public("origin-a")
        val guestA = CacheScope.guest("origin-a")
        cache.put(aliceA, CacheKind.THREAD_PAGE, "42", "a1", page = 1, now = 10)
        cache.put(aliceA, CacheKind.THREAD_PAGE, "42", "a2", page = 2, now = 20)
        cache.put(aliceA, CacheKind.THREAD_LIST, "forum:1", "list", now = 30)
        cache.put(bobA, CacheKind.THREAD_PAGE, "42", "b1", page = 1, now = 40)
        cache.put(aliceB, CacheKind.THREAD_PAGE, "42", "b-origin", now = 50)
        cache.put(publicA, CacheKind.DIRECTORY, "nodes", "dir", now = 60)
        cache.put(guestA, CacheKind.THREAD_PAGE, "42", "guest", now = 70)
        cache.put(aliceA, CacheKind.THREAD_PAGE, "43", "other-resource", now = 80)

        cache.invalidate(aliceA, CacheKind.THREAD_PAGE, "42", page = 2)
        assertNull(cache.read(aliceA, CacheKind.THREAD_PAGE, "42", 2))
        assertNotNull(cache.read(aliceA, CacheKind.THREAD_PAGE, "42", 1))
        cache.invalidate(aliceA, CacheKind.THREAD_PAGE, "42")
        assertNull(cache.read(aliceA, CacheKind.THREAD_PAGE, "42", 1))
        assertNotNull(cache.read(aliceA, CacheKind.THREAD_PAGE, "43"))
        assertEquals("b1", cache.read(bobA, CacheKind.THREAD_PAGE, "42")?.payload)
        cache.invalidateKindAllAccounts("origin-a", CacheKind.THREAD_PAGE)
        assertNull(cache.read(bobA, CacheKind.THREAD_PAGE, "42"))
        assertNull(cache.read(guestA, CacheKind.THREAD_PAGE, "42"))
        assertEquals("b-origin", cache.read(aliceB, CacheKind.THREAD_PAGE, "42")?.payload)

        cache.clearViewerScopes("origin-a")
        assertNull(cache.read(aliceA, CacheKind.THREAD_LIST, "forum:1"))
        assertNull(cache.read(aliceA, CacheKind.THREAD_PAGE, "43"))
        assertNotNull(cache.read(publicA, CacheKind.DIRECTORY, "nodes"))
        assertEquals("b-origin", cache.read(aliceB, CacheKind.THREAD_PAGE, "42")?.payload)

        cache.clearScope(aliceB)
        assertNull(cache.read(aliceB, CacheKind.THREAD_PAGE, "42"))

        cache.put(aliceA, CacheKind.THREAD_PAGE, "42", "again", now = 90)
        cache.clearOrigin("origin-a")
        assertNull(cache.read(publicA, CacheKind.DIRECTORY, "nodes"))
        assertEquals(0, cache.stats("origin-a").count)

        cache.put(aliceA, CacheKind.THREAD_PAGE, "42", "again", now = 100)
        cache.put(aliceB, CacheKind.THREAD_PAGE, "42", "again-b", now = 110)
        val stats = cache.stats()
        assertEquals(2, stats.count)
        assertTrue(stats.sizeBytes > 0)
        cache.clearAll()
        assertEquals(0, cache.stats().count)
        assertEquals(draft, db.drafts().get(7, "reply", "42"))
    }

    @Test fun pruningEvictsExpiredAndLeastRecentlyUsedEntries() = withDatabase(maxBytes = 12, maxEntries = 5) { _, cache ->
        val scope = CacheScope.public("origin-prune")
        cache.put(scope, CacheKind.SMILIES, "expired", "old", now = 0)
        // Advance beyond the 7-day retention window: the expired row is removed on prune.
        cache.prune(now = 8L * 24 * 3600 * 1000)
        assertNull(cache.read(scope, CacheKind.SMILIES, "expired", now = 8L * 24 * 3600 * 1000))
        val base = 10_000L
        cache.put(scope, CacheKind.SMILIES, "a", "1234", now = base)
        cache.put(scope, CacheKind.SMILIES, "b", "1234", now = base + 1)
        cache.put(scope, CacheKind.SMILIES, "c", "1234", now = base + 2)
        // Touch "a" so "b" becomes the least-recently-used row.
        assertNotNull(cache.read(scope, CacheKind.SMILIES, "a", now = base + 3))
        cache.put(scope, CacheKind.SMILIES, "d", "1234", now = base + 4)
        assertNotNull(cache.read(scope, CacheKind.SMILIES, "a", now = base + 5))
        assertNull(cache.read(scope, CacheKind.SMILIES, "b", now = base + 5))
        assertTrue(cache.stats().sizeBytes <= 12)
    }

    @Test fun pruningEnforcesEntryCountLimit() = withDatabase(maxEntries = 2) { _, cache ->
        val scope = CacheScope.public("origin-count")
        cache.put(scope, CacheKind.SMILIES, "1", "x", now = 1)
        cache.put(scope, CacheKind.SMILIES, "2", "x", now = 2)
        cache.put(scope, CacheKind.SMILIES, "3", "x", now = 3)
        assertEquals(2, cache.stats().count)
        assertNull(cache.read(scope, CacheKind.SMILIES, "1", now = 4))
        assertNotNull(cache.read(scope, CacheKind.SMILIES, "2", now = 4))
        assertNotNull(cache.read(scope, CacheKind.SMILIES, "3", now = 4))
    }

    @Test fun scopedStatsAggregateOriginAndAccountWithoutLeakingOtherScopes() = withDatabase { _, cache ->
        val aliceA = CacheScope.account("origin-a", 1)
        val bobA = CacheScope.account("origin-a", 2)
        val aliceB = CacheScope.account("origin-b", 1)
        val publicA = CacheScope.public("origin-a")
        cache.put(aliceA, CacheKind.SMILIES, "a", "alpha", now = 10)
        cache.put(aliceA, CacheKind.SMILIES, "b", "beta!", now = 20)
        cache.put(bobA, CacheKind.SMILIES, "c", "bob", now = 30)
        cache.put(aliceB, CacheKind.SMILIES, "d", "other", now = 40)
        cache.put(publicA, CacheKind.SMILIES, "e", "pub", now = 50)
        assertEquals(ReadCacheRepository.Stats(2, 10), cache.stats(aliceA))
        assertEquals(ReadCacheRepository.Stats(1, 3), cache.stats(bobA))
        assertEquals(0, cache.stats(CacheScope.account("origin-b", 2)).count)
        assertEquals(5, cache.stats().count)
        assertEquals(4, cache.stats("origin-a").count)
        assertTrue(cache.stats("origin-b").sizeBytes > 0)
    }

    @Test fun scopedImageStoreSingleFlightSharesSameKeyAndLoadsDistinctKeysConcurrently() = runBlocking {
        val dir = File(context.cacheDir, "scoped-image-flight-${System.nanoTime()}").apply { mkdirs() }
        try {
            val store = ScopedImageStore({ dir }, maxBytes = 4096)
            val sameStarts = AtomicInteger()
            val sameGate = CompletableDeferred<Unit>()
            val same = List(8) {
                async(Dispatchers.Default) {
                    store.bytes("same-key") {
                        sameStarts.incrementAndGet()
                        sameGate.await()
                        byteArrayOf(1, 2, 3)
                    }
                }
            }
            withTimeout(5_000) { while (sameStarts.get() == 0) delay(5) }
            delay(50)
            assertEquals(1, sameStarts.get())
            sameGate.complete(Unit)
            same.awaitAll().forEach { assertArrayEquals(byteArrayOf(1, 2, 3), it) }
            assertEquals(1, sameStarts.get())

            val distinctStarts = AtomicInteger()
            val gateA = CompletableDeferred<Unit>()
            val gateB = CompletableDeferred<Unit>()
            val first = async(Dispatchers.Default) {
                store.bytes("key-a") { distinctStarts.incrementAndGet(); gateA.await(); byteArrayOf(4) }
            }
            val second = async(Dispatchers.Default) {
                store.bytes("key-b") { distinctStarts.incrementAndGet(); gateB.await(); byteArrayOf(5) }
            }
            withTimeout(5_000) { while (distinctStarts.get() < 2) delay(5) }
            gateA.complete(Unit)
            gateB.complete(Unit)
            assertArrayEquals(byteArrayOf(4), first.await())
            assertArrayEquals(byteArrayOf(5), second.await())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun scopedImageStoreReusesDiskBytesAcrossInstancesAndClears() = runBlocking {
        val dir = File(context.cacheDir, "scoped-image-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            var loads = 0
            val key = "attachment|origin-a|user:7|55|image"
            val store = ScopedImageStore({ dir }, maxBytes = 1024)
            val first = store.bytes(key) { loads++; byteArrayOf(1, 2, 3) }
            assertArrayEquals(byteArrayOf(1, 2, 3), first)
            assertEquals(1, loads)
            assertEquals(3, store.peek(key)?.size)

            // A fresh app-scoped instance (simulating re-entry/restart) reads the disk copy.
            val reopened = ScopedImageStore({ dir }, maxBytes = 1024)
            val cached = reopened.bytes(key) { loads++; byteArrayOf(9, 9) }
            assertEquals(1, loads)
            assertArrayEquals(byteArrayOf(1, 2, 3), cached)

            // Different origin/account scopes are distinct keys and never share bytes.
            val other = reopened.bytes("attachment|origin-a|user:8|55|image") { loads++; byteArrayOf(4, 5) }
            assertArrayEquals(byteArrayOf(4, 5), other)
            assertEquals(2, loads)

            reopened.clear()
            assertTrue(dir.listFiles().isNullOrEmpty())
            val reloaded = reopened.bytes(key) { loads++; byteArrayOf(7) }
            assertArrayEquals(byteArrayOf(7), reloaded)
            assertEquals(3, loads)
        } finally {
            dir.deleteRecursively()
        }
    }
}
