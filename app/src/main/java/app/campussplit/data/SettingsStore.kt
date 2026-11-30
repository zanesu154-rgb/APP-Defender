package app.campussplit.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.campussplit.core.Policy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "campussplit")

class SettingsStore(context: Context) {
    private val store = context.applicationContext.dataStore

    val defaultPolicy: Flow<Policy> = store.data.map { prefs ->
        Policy.fromWire(prefs[KEY_POLICY])
    }

    val hideSystemApps: Flow<Boolean> = store.data.map { prefs ->
        prefs[KEY_HIDE_SYSTEM] ?: true
    }

    suspend fun setDefaultPolicy(policy: Policy) {
        store.edit { it[KEY_POLICY] = policy.wire }
    }

    suspend fun setHideSystemApps(hide: Boolean) {
        store.edit { it[KEY_HIDE_SYSTEM] = hide }
    }

    companion object {
        private val KEY_POLICY = stringPreferencesKey("default_policy")
        private val KEY_HIDE_SYSTEM = booleanPreferencesKey("hide_system_apps")
    }
}
