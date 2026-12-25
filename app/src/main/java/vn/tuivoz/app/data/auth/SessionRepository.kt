/** Server-backed account session operations. */
package vn.tuivoz.app.data.auth

import vn.tuivoz.app.data.api.TuiVozApi
import vn.tuivoz.app.data.api.SessionStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

class SessionRepository(private val api: TuiVozApi) {
    val activation: String get() = api.sessionStore.activation
    private val json = Json { ignoreUnknownKeys = true }
    fun status(): String {
        val snapshot = api.sessionStore.snapshot()
        val raw = api.readWithSnapshot("/api/v1/auth/status", snapshot)
        persist(raw, snapshot)
        return raw
    }

    fun current(): SessionStatus {
        val snapshot = api.sessionStore.snapshot()
        val raw = api.readWithSnapshot("/api/v1/auth/status", snapshot)
        val value = json.decodeFromString<SessionStatus>(raw)
        val applied = persist(raw, snapshot)
        val identityVerified = value.loggedIn && (value.me?.userId ?: 0) > 0
        val loggedOut = value.loggedOut && value.accounts.isEmpty() && value.token == null
        return value.copy(verified = applied && (identityVerified || loggedOut || confirmedGuest(value, raw)))
    }
    fun exchange(code: String, verifier: String, expectedActivation: String = activation): SessionStatus {
        check(expectedActivation == activation && !api.retired)
        return transition("/api/v1/auth/exchange", buildJsonObject { put("code", code); put("verifier", verifier) }.toString())
    }
    fun switchAccount(userId: Long): SessionStatus {
        return transition("/api/v1/auth/switch", buildJsonObject { put("user_id", userId) }.toString())
    }
    fun logout(userId: Long? = null): SessionStatus {
        return transition("/api/v1/auth/logout", buildJsonObject { if (userId != null) put("user_id", userId) }.toString())
    }

    private fun transition(path: String, body: String): SessionStatus = api.sessionStore.transition { snapshot ->
        val response = api.callSession(path, "POST", body, snapshot)
        check(persist(response.body, snapshot, response.headerToken)) { "Session transition became stale" }
        current()
    }

    private fun persist(raw: String, snapshot: SessionTokenStore.Snapshot, headerToken: String? = null): Boolean {
        val value = runCatching { json.decodeFromString<SessionStatus>(raw) }.getOrNull() ?: return false
        if (!api.sessionStore.isCurrent(snapshot)) return false
        val bodyToken = runCatching {
            json.parseToJsonElement(raw).jsonObject["token"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { SessionTokenStore.validToken(it) }
        val accepted = bodyToken?.let { api.sessionStore.accept(snapshot, it) }
            ?: headerToken?.let { api.sessionStore.accept(snapshot, it) }
            ?: true
        if (!accepted) return false
        if ((value.loggedOut || confirmedGuest(value, raw)) && value.accounts.isEmpty() && bodyToken == null && headerToken == null) {
            return api.sessionStore.clear(snapshot)
        }
        return true
    }

    private fun confirmedGuest(value: SessionStatus, raw: String): Boolean {
        val fields = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return false
        return fields["loggedIn"] == JsonPrimitive(false) && fields["me"] == JsonNull &&
            fields["accounts"] is JsonArray && value.accounts.isEmpty() && value.token == null &&
            (fields["token"] == null || fields["token"] == JsonNull)
    }
}
