package com.xingclass.app.data.datasource

import android.content.Context
import com.xingclass.app.domain.datasource.ActiveDataSourceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists only the active data source id. The id is not a secret; credentials, sessions and
 * caches live in their own namespaces and are never deleted when the selection changes.
 */
class SharedPreferencesActiveDataSourceStore(
    context: Context,
    defaultSourceId: String,
    private val knownSourceIds: Set<String>,
) : ActiveDataSourceStore {

    private val preferences = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val state = MutableStateFlow(readValid(defaultSourceId))

    override val activeSourceId: StateFlow<String> = state.asStateFlow()

    override fun setActiveSource(id: String) {
        if (id !in knownSourceIds) return
        preferences.edit().putString(KEY_ACTIVE, id).apply()
        state.value = id
    }

    private fun readValid(defaultSourceId: String): String {
        val stored = preferences.getString(KEY_ACTIVE, null)
        return if (stored != null && stored in knownSourceIds) stored else defaultSourceId
    }

    private companion object {
        const val FILE_NAME = "xingclass_datasource"
        const val KEY_ACTIVE = "active_data_source"
    }
}
