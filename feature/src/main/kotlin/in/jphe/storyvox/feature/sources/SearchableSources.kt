package `in`.jphe.storyvox.feature.sources

import `in`.jphe.storyvox.data.source.plugin.SourcePluginDescriptor

/**
 * Which sources a spoken or typed search may ask: the ones the user has switched on (an explicit
 * `sourcePluginsEnabled[id]` wins, else the plugin's `defaultEnabled`, the same projection the Browse screen uses) that
 * implement search. One definition for the chat tool and the voice loop (#1908), so voice never queries a source the
 * screen would not.
 */
object SearchableSources {
    /** "Switched on": an explicit setting wins, else the plugin's default. The one definition of the half that every
     *  caller (the Browse projection, the chat tool, voice) shares. */
    fun isEnabled(id: String, defaultEnabled: Boolean, enabled: Map<String, Boolean>): Boolean = enabled[id] ?: defaultEnabled

    fun isSearchable(id: String, defaultEnabled: Boolean, supportsSearch: Boolean, enabled: Map<String, Boolean>): Boolean =
        supportsSearch && isEnabled(id, defaultEnabled, enabled)

    fun enabledOnly(descriptors: List<SourcePluginDescriptor>, enabled: Map<String, Boolean>): List<SourcePluginDescriptor> =
        descriptors.filter { isEnabled(it.id, it.defaultEnabled, enabled) }

    fun filter(descriptors: List<SourcePluginDescriptor>, enabled: Map<String, Boolean>): List<SourcePluginDescriptor> =
        descriptors.filter { isSearchable(it.id, it.defaultEnabled, it.supportsSearch, enabled) }
}
