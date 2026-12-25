package vn.tuivoz.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import vn.tuivoz.app.data.api.ApiOrigin
import java.util.UUID

internal val Context.endpoints by preferencesDataStore(
    "tuivoz_endpoint",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

internal class EndpointStore(private val store: DataStore<Preferences>, val default: ApiOrigin) {
    constructor(context: Context, default: ApiOrigin) : this(context.endpoints, default)

    data class Selection(
        val origin: ApiOrigin,
        val activation: String?,
        internal val storedActivation: String?
    )

    private val override = stringPreferencesKey("origin_override")
    private val confirmed = stringPreferencesKey("confirmed_origin")
    private val activation = stringPreferencesKey("activation")
    private val legacyOwner = stringPreferencesKey("legacy_draft_owner")

    private fun read(prefs: Preferences): Selection {
        val saved = prefs[override]
        val parsed = saved?.let(ApiOrigin::parse)
        val effective = parsed ?: default
        val id = prefs[activation]
        val validId = id?.let { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) } == true
        val validOverride = saved == null || parsed?.value == saved
        val ready = validOverride && prefs[confirmed] == effective.value && validId
        return Selection(effective, id.takeIf { ready }, id)
    }

    val selection = store.data.map(::read).distinctUntilChanged()

    suspend fun commit(expected: Selection, origin: ApiOrigin, useDefault: Boolean): Boolean {
        require(if (useDefault) origin == default else origin.isHttps)
        var accepted = false
        store.edit { prefs ->
            val current = read(prefs)
            if (current != expected) return@edit
            if (useDefault) prefs.remove(override) else prefs[override] = origin.value
            prefs[confirmed] = origin.value
            prefs[activation] = current.activation?.takeIf { current.origin == origin } ?: UUID.randomUUID().toString()
            accepted = true
        }
        return accepted
    }

    val legacyDraftOwner = store.data.map { it[legacyOwner] }.distinctUntilChanged()

    suspend fun associateLegacy(selection: Selection): Boolean {
        var accepted = false
        store.edit { prefs ->
            val current = read(prefs)
            if (current != selection || current.activation == null) return@edit
            val owner = prefs[legacyOwner]
            val namespace = current.origin.namespace
            if (owner == null) prefs[legacyOwner] = namespace
            accepted = owner == null || owner == namespace
        }
        return accepted
    }
}
