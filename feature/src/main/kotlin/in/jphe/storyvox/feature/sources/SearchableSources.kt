package `in`.jphe.storyvox.feature.sources

import `in`.jphe.storyvox.data.source.plugin.SourcePluginDescriptor

/**
 * Which sources a spoken or typed search may ask: the ones the user has switched on (an explicit
 * `sourcePluginsEnabled[id]` wins, else the plugin's `defaultEnabled`, the same projection the Browse screen uses) that
 * implement search. One definition for the chat tool and the voice loop (#1908), so voice never queries a source the
 * screen would not.
 */
object SearchableSources {
    fun isSearchable(id: String, defaultEnabled: Boolean, supportsSearch: Boolean, enabled: Map<String, Boolean>): Boolean =
        defaultEnabled /* MUTANT A+B: no supportsSearch, no explicit setting */

    fun filter(descriptors: List<SourcePluginDescriptor>, enabled: Map<String, Boolean>): List<SourcePluginDescriptor> =
        descriptors.filter { isSearchable(it.id, it.defaultEnabled, it.supportsSearch, enabled) }
}
