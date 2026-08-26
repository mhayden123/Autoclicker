package dev.mhayden.autoclicker.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.mhayden.autoclicker.core.ClickProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "autoclicker")

/**
 * Stores the single active profile as JSON in DataStore.
 *
 * Room would be overkill for one document. Decoding is deliberately
 * fault-tolerant: the config model validates in its `init` blocks, so a
 * hand-edited or truncated file throws, and a run must never start from a
 * half-parsed profile.
 */
class ProfileRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val profile: Flow<ClickProfile> = context.dataStore.data.map { preferences ->
        val stored = preferences[KEY_PROFILE] ?: return@map ClickProfile()
        try {
            json.decodeFromString<ClickProfile>(stored)
        } catch (failure: Exception) {
            // Corrupt or from an incompatible older build: fall back rather
            // than crash on launch, and say so in the log.
            Log.w(TAG, "stored profile could not be read, using defaults", failure)
            ClickProfile()
        }
    }

    /** True when the user opted into making the bubble untouchable during each gesture. */
    val passOverlayTouches: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_PASS_OVERLAY_TOUCHES] ?: false
    }

    suspend fun save(profile: ClickProfile) {
        val encoded = json.encodeToString(profile)
        context.dataStore.edit { it[KEY_PROFILE] = encoded }
    }

    suspend fun setPassOverlayTouches(enabled: Boolean) {
        context.dataStore.edit { it[KEY_PASS_OVERLAY_TOUCHES] = enabled }
    }

    private companion object {
        const val TAG = "Autoclicker"
        val KEY_PROFILE = stringPreferencesKey("profile_json")
        val KEY_PASS_OVERLAY_TOUCHES = booleanPreferencesKey("pass_overlay_touches")
    }
}
