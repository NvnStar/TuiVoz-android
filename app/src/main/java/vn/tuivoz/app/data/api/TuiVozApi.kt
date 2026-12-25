/** HTTP API client for the envelope based TuiVoz API v1. */
package vn.tuivoz.app.data.api

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import vn.tuivoz.app.data.auth.OAuthCoordinator
import vn.tuivoz.app.data.auth.SessionTokenStore
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TuiVozApi internal constructor(
    origin: String,
    store: SessionTokenStore? = null,
    private val fixture: Boolean = false,
    transport: Interceptor? = null,
    configureTestTls: (OkHttpClient.Builder.() -> Unit)? = null
) {
    private val endpoint = ApiOrigin.fromBuild(origin)
    private val base = endpoint.value
    val sessionStore: SessionTokenStore = store ?: SessionTokenStore(MemoryTokenStorage(), endpoint.url, "memory")
    @Volatile internal var retired = false
        private set
    private val client = restrictedClient(45).addInterceptor { chain ->
        val request = chain.request()
        if (retired || !endpoint.matches(request.url)) throw IOException("Inactive API connection")
        chain.proceed(request)
    }.apply {
        if (transport != null) addInterceptor(transport)
        configureTestTls?.invoke(this)
    }.build()
    private val media = restrictedClient(45).addInterceptor { chain ->
        if (retired) throw IOException("Inactive media connection")
        chain.proceed(chain.request())
    }.apply {
        if (transport != null) addInterceptor(transport)
        configureTestTls?.invoke(this)
    }.build()

    internal fun retire() {
        retired = true
        sessionStore.retire()
        client.dispatcher.cancelAll(); media.dispatcher.cancelAll()
        client.connectionPool.evictAll(); media.connectionPool.evictAll()
    }

    private fun request(
        path: String,
        encodedQuery: String = "",
        authenticate: Boolean = true,
        snapshotOverride: SessionTokenStore.Snapshot? = null
    ): Request.Builder {
        val url = requireNotNull(("$base$path" + if (encodedQuery.isEmpty()) "" else "?$encodedQuery").toHttpUrlOrNull())
        require(path.startsWith('/') && endpoint.matches(url))
        if (retired) throw ApiError(400, "inactive_origin", "Máy chủ đã thay đổi.")
        return Request.Builder().url(url).header("Accept", "application/json").apply {
            val canAuthenticate = url.isHttps || (fixture && url.host in setOf("localhost", "127.0.0.1", "::1"))
            val snapshot = if (authenticate && canAuthenticate) snapshotOverride ?: sessionStore.snapshot() else null
            tag(SessionTokenStore.Snapshot::class.java, snapshot)
            if (!snapshot?.token.isNullOrBlank()) header("Authorization", "Bearer ${snapshot?.token}")
        }
    }

    private fun requireV1(path: String) {
        require(path.startsWith("/api/v1/")) { "API v1 path required" }
    }

    private fun requireWriteAccess() {
        if (!endpoint.isHttps && !fixture) throw ApiError(403, "guest_only", "Máy chủ HTTP chỉ hỗ trợ đọc với tư cách khách.")
    }

    internal suspend fun loginConfig(): OAuthConfig {
        requireWriteAccess()
        requireV1("/api/v1/config")
        return client.await(request("/api/v1/config").build()) { response ->
            val config = decodeConfig(envelope(response, write = false))
            OAuthCoordinator.validateConfig(config, endpoint.value)
            config
        }
    }

    fun query(values: Map<String, Any?>): String = values.flatMap { (key, value) -> when {
        value == null || value == "" -> emptyList()
        value is Iterable<*> -> value.filterNotNull().map { "${enc(key)}%5B%5D=${enc(it.toString())}" }
        value is Boolean -> listOf("${enc(key)}=${if (value) "1" else "0"}")
        else -> listOf("${enc(key)}=${enc(value.toString())}")
    } }.joinToString("&")

    fun call(path: String, method: String = "GET", values: Map<String, Any?> = emptyMap(), jsonBody: String? = null): String {
        requireV1(path)
        return callRaw(path, method, if (method == "GET" || method == "DELETE") values else emptyMap(), if (method == "GET" || method == "DELETE") emptyMap() else values, jsonBody)
    }

    suspend fun read(path: String, values: Map<String, Any?> = emptyMap()): String {
        requireV1(path)
        return client.await(request(path, query(values)).build()) { envelope(it, write = false) }
    }

    internal fun readWithSnapshot(path: String, snapshot: SessionTokenStore.Snapshot): String {
        requireV1(path)
        return client.execute(request(path, snapshotOverride = snapshot).build()) { envelope(it, write = false) }
    }

    fun attachment(id: Long, name: String? = null): ByteArray = client.execute(attachmentRequest(id, name), ::attachmentBytes)
    suspend fun attachmentCancellable(id: Long, name: String? = null): ByteArray = client.await(attachmentRequest(id, name), ::attachmentBytes)

    private fun attachmentRequest(id: Long, name: String?): Request {
        require(id > 0)
        if (!endpoint.isHttps && !fixture) throw IOException("Tệp đính kèm yêu cầu HTTPS.")
        return request("/api/attachment-download", query(mapOf("id" to id, "name" to name))).build()
    }

    private fun attachmentBytes(response: Response): ByteArray {
        if (!response.isSuccessful) throw ApiError(response.code, null, "Không tải được tệp.")
        return response.body.boundedBytes(MAX_SAVED_BYTES)
    }

    suspend fun downloadImage(url: String, maxBytes: Long = MAX_SAVED_BYTES): ByteArray {
        val parsed = requireNotNull(url.toHttpUrlOrNull())
        require(parsed.isHttps && parsed.encodedUsername.isEmpty() && parsed.encodedPassword.isEmpty() && !retired)
        return media.await(Request.Builder().url(parsed).build()) { response ->
            if (!response.isSuccessful) throw IOException("Không tải được ảnh.")
            response.body.boundedBytes(maxBytes)
        }
    }

    fun callRaw(path: String, method: String = "GET", query: Map<String, Any?> = emptyMap(), fields: Map<String, Any?> = emptyMap(), jsonBody: String? = null): String {
        return callRaw(path, method, query, fields, jsonBody, null)
    }

    private fun callRaw(path: String, method: String, query: Map<String, Any?>, fields: Map<String, Any?>, jsonBody: String?, snapshot: SessionTokenStore.Snapshot?): String {
        requireV1(path)
        val write = method != "GET" && method != "HEAD"
        if (write) requireWriteAccess()
        val body = if (write && method != "DELETE") (jsonBody ?: jsonObject(fields).toString()).toRequestBody(JSON)
            else null
        val request = request(path, query(query), snapshotOverride = snapshot).method(method, body?.oneShot(write)).build()
        return try { client.execute(request) { envelope(it, write) } }
        catch (error: IOException) { if (write) throw uncertainWrite() else throw error }
    }

    internal data class SessionResponse(val body: String, val headerToken: String?)

    internal fun callSession(path: String, method: String, jsonBody: String, snapshot: SessionTokenStore.Snapshot): SessionResponse {
        requireV1(path)
        requireWriteAccess()
        val body = jsonBody.toRequestBody(JSON)
        val request = request(path, authenticate = true, snapshotOverride = snapshot)
            .method(method, body.oneShot(true)).build()
        return try {
            client.execute(request) { response ->
                val header = response.header("X-Voz-Session")?.trim()?.takeIf { it.isNotEmpty() }
                SessionResponse(envelope(response, write = true), header)
            }
        } catch (_: IOException) {
            throw uncertainWrite()
        }
    }

    fun upload(path: String, fields: Map<String, String>, fileName: String, bytes: ByteArray, mimeType: String, filePart: String = "attachment"): String =
        try { requireV1(path); client.execute(uploadRequest(path, fields, fileName, bytes, mimeType, filePart)) { envelope(it, true) } }
        catch (_: IOException) { throw uncertainWrite() }

    suspend fun uploadCancellable(path: String, fields: Map<String, String>, fileName: String, bytes: ByteArray, mimeType: String, filePart: String = "attachment"): String =
        try { requireV1(path); client.await(uploadRequest(path, fields, fileName, bytes, mimeType, filePart)) { envelope(it, true) } }
        catch (_: IOException) { throw uncertainWrite() }

    private fun uploadRequest(path: String, fields: Map<String, String>, fileName: String, bytes: ByteArray, mimeType: String, filePart: String): Request {
        requireV1(path)
        requireWriteAccess()
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            fields.forEach { (key, value) -> addFormDataPart(key, value) }
            addFormDataPart(filePart, fileName, bytes.toRequestBody(mimeType.toMediaType()))
        }.build()
        return request(path).post(form.oneShot(true)).build()
    }

    private fun envelope(response: Response, write: Boolean): String {
        if (write && (response.code in 300..399 || response.code == 408 || response.code >= 500)) throw uncertainWrite(response.code)
        val raw = response.body.boundedBytes(MAX_JSON_BYTES).decodeToString()
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if (root == null) {
            if (write) throw uncertainWrite(response.code)
            throw IOException("Phản hồi API không hợp lệ.")
        }
        if (response.isSuccessful && root["ok"]?.jsonPrimitive?.booleanOrNull == true && root.containsKey("data")) {
            val snapshot = response.request.tag(SessionTokenStore.Snapshot::class.java)
            val authResponse = response.request.url.encodedPath.startsWith("/api/v1/auth/")
            if (!authResponse) response.header("X-Voz-Session")?.trim()?.takeIf { it.isNotEmpty() }?.let { sessionStore.accept(snapshot ?: return@let, it) }
            return root.getValue("data").toString()
        }
        if (!response.isSuccessful && root["ok"]?.jsonPrimitive?.booleanOrNull == false) throw failure(response.code, root)
        if (write) throw uncertainWrite(response.code)
        throw failure(response.code, root)
    }

    private fun uncertainWrite(status: Int = 0) = ApiError(status, "uncertain_result", "Kết quả gửi chưa rõ; hãy tải lại trước khi gửi lại.", uncertain = true)

    private fun failure(status: Int, payload: JsonObject): ApiError {
        val error = payload["error"] as? JsonObject
        val code = error?.get("code")?.jsonPrimitive?.contentOrNull
        val message = error?.get("message")?.jsonPrimitive?.contentOrNull ?: "HTTP $status"
        val actualStatus = error?.get("status")?.jsonPrimitive?.intOrNull ?: status
        val details = error?.get("details") as? JsonObject
        val scope = details?.get("missing_scope")?.jsonPrimitive?.contentOrNull
        return ApiError(actualStatus, code, message, scope)
    }

    private fun jsonObject(fields: Map<String, Any?>): JsonObject = buildJsonObject {
        fields.forEach { (key, value) -> value?.let { if (it is String && it.isBlank()) return@let; put(key, jsonElement(it)) } }
    }

    private fun jsonElement(value: Any): JsonElement = when (value) {
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> Json.parseToJsonElement(value.toString())
        is Iterable<*> -> buildJsonArray { value.filterNotNull().forEach { add(jsonElement(it)) } }
        is Map<*, *> -> jsonObject(value.entries.associate { it.key.toString() to it.value })
        else -> JsonPrimitive(value.toString())
    }

    private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    companion object {
        const val MAX_AVATAR_BYTES = 4L * 1024 * 1024
        private const val MAX_SAVED_BYTES = 16L * 1024 * 1024
        private const val MAX_JSON_BYTES = 16L * 1024 * 1024
        private val JSON = "application/json".toMediaType()
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        internal suspend fun probe(origin: ApiOrigin, transport: Interceptor? = null, configuredGuestOrigin: ApiOrigin? = null) {
            val request = Request.Builder().url(origin.url.resolve("/api/v1/config")!!).header("Accept", "application/json").build()
            restrictedClient(10).apply { if (transport != null) addInterceptor(transport) }.build().await(request) { response ->
                val config = decodeConfig(envelopeStatic(response))
                OAuthCoordinator.validateProbeConfig(config, origin.value, configuredGuestOrigin?.value)
                config
            }
        }

        internal fun decodeConfig(text: String): OAuthConfig = json.decodeFromString<OAuthConfig>(text)

        private fun envelopeStatic(response: Response): String {
            if (response.code != 200) throw IOException("Máy chủ không trả cấu hình hợp lệ.")
            val root = runCatching { json.parseToJsonElement(response.body.boundedBytes(64 * 1024).decodeToString()) as? JsonObject }.getOrNull()
                ?: throw IOException("Máy chủ không trả cấu hình hợp lệ.")
            if (root["ok"]?.jsonPrimitive?.booleanOrNull != true || !root.containsKey("data")) throw IOException("Máy chủ không hỗ trợ API v1.")
            return root.getValue("data").toString()
        }
    }
}

private class MemoryTokenStorage : vn.tuivoz.app.data.auth.SessionTokenStorage {
    private var value: String? = null
    override fun read() = value
    override fun write(value: String?) { this.value = value }
}

private fun restrictedClient(seconds: Long) = OkHttpClient.Builder()
    .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
    .callTimeout(seconds, TimeUnit.SECONDS)
    .addNetworkInterceptor { chain ->
        val attempt = checkNotNull(chain.request().tag(AtomicBoolean::class.java))
        if (!attempt.compareAndSet(false, true)) throw IOException("HTTP follow-up blocked")
        val response = chain.proceed(chain.request())
        if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build() else response
    }

private fun OkHttpClient.singleCall(request: Request) = newCall(request.newBuilder().tag(AtomicBoolean::class.java, AtomicBoolean()).build())
private fun <T> OkHttpClient.execute(request: Request, consume: (Response) -> T): T = singleCall(request).execute().use(consume)
private suspend fun <T> OkHttpClient.await(request: Request, consume: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    val call = singleCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) { if (continuation.isActive) continuation.resumeWithException(error) }
        override fun onResponse(call: Call, response: Response) {
            try { response.use(consume).also { if (continuation.isActive) continuation.resume(it) } }
            catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
        }
    })
}
private fun ResponseBody.boundedBytes(maxBytes: Long): ByteArray {
    if (contentLength() > maxBytes || source().request(maxBytes + 1)) throw IOException("Tệp quá lớn.")
    return bytes()
}
private fun RequestBody.oneShot(write: Boolean): RequestBody {
    if (!write) return this
    val original = this
    return object : RequestBody() {
        override fun contentType() = original.contentType()
        override fun contentLength() = original.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: okio.BufferedSink) = original.writeTo(sink)
    }
}
