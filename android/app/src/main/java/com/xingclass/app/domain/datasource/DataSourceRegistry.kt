package com.xingclass.app.domain.datasource

import com.xingclass.app.domain.model.DataSourceDescriptor
import com.xingclass.app.domain.model.DataSourceOption

/**
 * Registry of every compiled-in data source.
 *
 * The registry is the only place that knows the complete list; the login UI renders [options]
 * and resolves the selected id back through [require]. There is no `when (source)` in Core/UI.
 */
class DataSourceRegistry(sources: List<CourseDataSource>) {

    init {
        require(sources.isNotEmpty()) { "At least one data source must be registered" }
        val ids = sources.map { it.descriptor.id }
        require(ids.size == ids.toSet().size) { "Duplicate data source ids: $ids" }
        require(sources.count { it.descriptor.isDefault } <= 1) {
            "At most one data source can be the default"
        }
    }

    val all: List<CourseDataSource> = sources.toList()

    val default: CourseDataSource =
        all.firstOrNull { it.descriptor.isDefault } ?: all.first()

    val options: List<DataSourceOption> = (
        listOf(default) + all.filter { it !== default }
        ).map {
        DataSourceOption(
            id = it.descriptor.id,
            displayName = it.descriptor.displayName,
            subtitle = it.descriptor.subtitle,
            isDefault = it.descriptor.isDefault,
        )
    }

    fun find(id: String): CourseDataSource? = all.firstOrNull { it.descriptor.id == id }

    fun require(id: String): CourseDataSource =
        find(id) ?: throw IllegalArgumentException("Unknown data source: $id")

    fun descriptor(id: String): DataSourceDescriptor = require(id).descriptor
}

/** Persisted selection of the active data source. Only the id is stored (not a secret). */
interface ActiveDataSourceStore {
    val activeSourceId: kotlinx.coroutines.flow.StateFlow<String>

    fun setActiveSource(id: String)
}
