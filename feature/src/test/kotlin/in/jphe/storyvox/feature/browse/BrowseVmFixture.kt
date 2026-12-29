package `in`.jphe.storyvox.feature.browse

import `in`.jphe.storyvox.data.auth.SessionState
import `in`.jphe.storyvox.data.network.ConnectivityObserver
import `in`.jphe.storyvox.data.network.ConnectivityState
import `in`.jphe.storyvox.data.repository.AuthRepository
import `in`.jphe.storyvox.data.source.FictionSource
import `in`.jphe.storyvox.data.source.SourceIds
import `in`.jphe.storyvox.data.source.model.ChapterContent
import `in`.jphe.storyvox.data.source.model.FictionDetail
import `in`.jphe.storyvox.data.source.model.FictionResult
import `in`.jphe.storyvox.data.source.model.FictionSummary
import `in`.jphe.storyvox.data.source.model.ListPage
import `in`.jphe.storyvox.data.source.model.SearchQuery
import `in`.jphe.storyvox.data.source.plugin.SourceCategory
import `in`.jphe.storyvox.data.source.plugin.SourcePluginDescriptor
import `in`.jphe.storyvox.data.source.plugin.SourcePluginRegistry
import `in`.jphe.storyvox.feature.api.BrowsePaginator
import `in`.jphe.storyvox.feature.api.BrowseRepositoryUi
import `in`.jphe.storyvox.feature.api.BrowseSource
import `in`.jphe.storyvox.feature.api.GoogleDriveConnector
import `in`.jphe.storyvox.feature.api.GoogleDriveConnectorState
import `in`.jphe.storyvox.feature.api.SettingsRepositoryUi
import `in`.jphe.storyvox.feature.api.SuggestedFeed
import `in`.jphe.storyvox.feature.api.ThemeOverride
import `in`.jphe.storyvox.feature.api.UiFiction
import `in`.jphe.storyvox.feature.api.UiSettings
import `in`.jphe.storyvox.feature.api.UiSigil
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The minimal fakes a [BrowseViewModel] needs to be built in a JVM test (#1871): a registry, a settings repository, an
 * auth repository whose Royal Road session a test can move, a connectivity observer, a Drive connector, and a Browse
 * repository that records every paginator it builds and how often each was refreshed.
 */
internal object BrowseVmFixture {

    /** A descriptor for [id]; the source behind it answers every call with an empty page. */
    fun descriptor(id: String, name: String, defaultEnabled: Boolean = true) = SourcePluginDescriptor(
        id = id,
        displayName = name,
        defaultEnabled = defaultEnabled,
        category = SourceCategory.Text,
        supportsFollow = false,
        supportsSearch = true,
        source = EmptySource(id),
    )

    fun registry(vararg descriptors: SourcePluginDescriptor) = SourcePluginRegistry(descriptors.toSet())

    /** Browse reads UiSettings only through the fields these tests set; everything else is a default. */
    fun uiSettings(royalRoadLegacySignedIn: Boolean, enabled: Map<String, Boolean> = emptyMap()) = UiSettings(
        ttsEngine = "VoxSherpa",
        defaultVoiceId = null,
        defaultSpeed = 1.0f,
        defaultPitch = 1.0f,
        themeOverride = ThemeOverride.System,
        downloadOnWifiOnly = true,
        pollIntervalHours = 6,
        isSignedIn = royalRoadLegacySignedIn,
        sigil = UiSigil.UNKNOWN,
        sourcePluginsEnabled = enabled,
    )

    /**
     * A [SettingsRepositoryUi] with 96 abstract members, of which Browse reads four. A proxy answers: [settings] with
     * [state], the three other Flows Browse builds at construction with empty ones, and anything else with a neutral
     * default (a Flow is empty, Unit for a suspend function, false/0 for primitives, null otherwise).
     */
    fun settingsRepo(state: MutableStateFlow<UiSettings>): SettingsRepositoryUi =
        Proxy.newProxyInstance(
            SettingsRepositoryUi::class.java.classLoader,
            arrayOf(SettingsRepositoryUi::class.java),
        ) { _, method, _ ->
            val rt = method.returnType
            when {
                method.name == "getSettings" -> state
                method.name == "getEpubFolderUri" -> flowOf<String?>(null)
                method.name == "getRssSubscriptions" -> flowOf(emptyList<String>())
                method.name == "getSuggestedRssFeeds" -> flowOf(emptyList<SuggestedFeed>())
                Flow::class.java.isAssignableFrom(rt) -> emptyFlow<Any?>()
                rt == java.lang.Boolean.TYPE -> false
                rt == java.lang.Integer.TYPE -> 0
                rt == java.lang.Long.TYPE -> 0L
                rt == java.lang.Float.TYPE -> 0f
                rt == Void.TYPE -> null
                // a suspend function returns Object: Unit suits every Unit one, the only kind Browse calls here
                rt == Any::class.java -> Unit
                else -> null
            }
        } as SettingsRepositoryUi

    /** An [AuthRepository] whose per-source sessions a test sets by hand. */
    class FakeAuth : AuthRepository {
        private val states = ConcurrentHashMap<String, MutableStateFlow<SessionState>>()
        private fun flow(sourceId: String) = states.getOrPut(sourceId) { MutableStateFlow(SessionState.Anonymous) }
        fun set(sourceId: String, state: SessionState) { flow(sourceId).value = state }
        override val sessionState: StateFlow<SessionState> get() = flow(SourceIds.ROYAL_ROAD).asStateFlow()
        override fun sessionState(sourceId: String): StateFlow<SessionState> = flow(sourceId).asStateFlow()
        override suspend fun captureSession(
            cookieHeader: String,
            userDisplayName: String?,
            userId: String?,
            expiresAt: Long?,
            sourceId: String,
        ) = Unit
        override suspend fun clearSession(sourceId: String) = Unit
        override suspend fun cookieHeader(sourceId: String): String? = null
        override suspend fun verifyOrExpire(sourceId: String): SessionState = flow(sourceId).value
    }

    class FakeConnectivity : ConnectivityObserver {
        override val state: StateFlow<ConnectivityState> = MutableStateFlow(ConnectivityState.Connected)
    }

    class FakeDrive : GoogleDriveConnector {
        override val state: Flow<GoogleDriveConnectorState> = flowOf(GoogleDriveConnectorState())
        override suspend fun beginConnect(): String? = null
        override suspend fun pickerUrl(): String? = null
        override suspend fun disconnect() = Unit
    }

    class RecordingPaginator : BrowsePaginator {
        @Volatile var refreshes = 0
        override val items: Flow<List<UiFiction>> = flowOf(emptyList())
        override val isLoading: Flow<Boolean> = flowOf(false)
        override val isAppending: Flow<Boolean> = flowOf(false)
        override val hasMore: Flow<Boolean> = flowOf(false)
        override val error: Flow<String?> = flowOf(null)
        override suspend fun loadNext() = Unit
        override suspend fun refresh() { refreshes++ }
    }

    /** Builds a [RecordingPaginator] per request and remembers it with the source id it was asked for. */
    class RecordingRepo : BrowseRepositoryUi {
        val built = java.util.concurrent.CopyOnWriteArrayList<Pair<String, RecordingPaginator>>()
        override fun paginator(source: BrowseSource, sourceId: String): BrowsePaginator =
            RecordingPaginator().also { built += sourceId to it }
        override suspend fun genres(sourceId: String): List<String> = emptyList()
        fun latest(sourceId: String): RecordingPaginator? = built.lastOrNull { it.first == sourceId }?.second
    }

    private class EmptySource(override val id: String) : FictionSource {
        override val displayName: String = id
        override suspend fun popular(page: Int) =
            FictionResult.Success(ListPage<FictionSummary>(items = emptyList(), page = page, hasNext = false))
        override suspend fun latestUpdates(page: Int) = popular(page)
        override suspend fun byGenre(genre: String, page: Int) = popular(page)
        override suspend fun search(query: SearchQuery) = popular(1)
        override suspend fun fictionDetail(fictionId: String): FictionResult<FictionDetail> = FictionResult.NotFound("fake")
        override suspend fun chapter(fictionId: String, chapterId: String): FictionResult<ChapterContent> = FictionResult.NotFound("fake")
        override suspend fun followsList(page: Int) = popular(page)
        override suspend fun setFollowed(fictionId: String, followed: Boolean) = FictionResult.Success(Unit)
        override suspend fun genres() = FictionResult.Success(emptyList<String>())
    }
}
