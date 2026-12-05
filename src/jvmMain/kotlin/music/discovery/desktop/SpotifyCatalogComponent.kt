package music.discovery.desktop

import actron.core.Action
import actron.decompose.retainedMachine
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.ScreenMachineBuilder
import actron.statechart.machine.screenMachine
import com.arkivanov.decompose.ComponentContext
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCodeLookup
import music.discovery.provider.RecordingCodes
import music.discovery.provider.RecordingMbid
import music.discovery.provider.spotify.AccountAvailability
import music.discovery.provider.spotify.ExactIsrc
import music.discovery.provider.spotify.SPOTIFY_SEARCH_LIMIT
import music.discovery.provider.spotify.SPOTIFY_SEARCH_MAX_OFFSET
import music.discovery.provider.spotify.SpotifyCatalogCandidate
import music.discovery.provider.spotify.SpotifyCatalogLookup
import music.discovery.provider.spotify.SpotifyCatalogSelection
import music.discovery.provider.spotify.SpotifyExactCatalog
import music.discovery.provider.spotify.SpotifyProblem
import music.discovery.provider.spotify.SpotifyTrackUri

internal interface SpotifyCatalogActions {
    suspend fun lookup(
        isrc: ExactIsrc,
        offset: Int,
    ): SpotifyCatalogLookup

    suspend fun confirm(
        isrc: ExactIsrc,
        selected: SpotifyTrackUri,
    ): SpotifyCatalogSelection
}

internal class DesktopSpotifyCatalog(
    private val engine: HttpClientEngine,
    private val access: SpotifyTokenAccess,
) : SpotifyCatalogActions {
    override suspend fun lookup(
        isrc: ExactIsrc,
        offset: Int,
    ): SpotifyCatalogLookup =
        access.useToken<SpotifyCatalogLookup>(
            SpotifyCatalogLookup.Failed(SpotifyProblem.AuthenticationRequired),
        ) { token ->
            SpotifyExactCatalog(engine, token).use { it.lookup(isrc, offset) }
        }

    override suspend fun confirm(
        isrc: ExactIsrc,
        selected: SpotifyTrackUri,
    ): SpotifyCatalogSelection =
        access.useToken<SpotifyCatalogSelection>(
            SpotifyCatalogSelection.Failed(SpotifyProblem.AuthenticationRequired),
        ) { token ->
            SpotifyExactCatalog(engine, token).use { it.confirm(isrc, selected) }
        }
}

internal sealed interface SpotifyCatalogPage {
    data class Entry(
        val problem: CatalogInputProblem? = null,
    ) : SpotifyCatalogPage

    data class ReadingRecording(
        val mbid: RecordingMbid,
        val draft: DraftTrackRef? = null,
    ) : SpotifyCatalogPage

    data class CodeReview(
        val result: PublicRead<RecordingCodes>,
        val draft: DraftTrackRef?,
    ) : SpotifyCatalogPage {
        val codes: List<ExactIsrc>
            get() = (result as? PublicRead.Available)?.value?.codes.orEmpty()
    }

    data class Looking(
        val isrc: ExactIsrc,
        val offset: Int,
        val draft: DraftTrackRef? = null,
    ) : SpotifyCatalogPage

    data class Review(
        val request: Looking,
        val result: SpotifyCatalogLookup,
    ) : SpotifyCatalogPage {
        val candidates: List<SpotifyCatalogCandidate>
            get() = (result as? SpotifyCatalogLookup.Review)?.candidates.orEmpty()

        val next: Int?
            get() {
                val providerHasMore = (result as? SpotifyCatalogLookup.Review)?.hasMore == true
                val nextOffset = request.offset + SPOTIFY_SEARCH_LIMIT
                return nextOffset.takeIf { it <= SPOTIFY_SEARCH_MAX_OFFSET && providerHasMore }
            }

        fun permits(selection: SpotifyTrackUri): Boolean =
            candidates.any { it.uri == selection && it.availability == AccountAvailability.Available }
    }

    data class Confirming(
        val review: Review,
        val selected: SpotifyTrackUri,
    ) : SpotifyCatalogPage

    data class Result(
        val review: Review,
        val result: SpotifyCatalogSelection,
        val stored: Boolean? = null,
    ) : SpotifyCatalogPage {
        val draft: DraftTrackRef? get() = review.request.draft
        val verified: SpotifyCatalogSelection.Confirmed?
            get() = result as? SpotifyCatalogSelection.Confirmed
    }

    data class Keeping(
        val previous: Result,
        val draft: DraftTrackRef,
        val verified: SpotifyCatalogSelection.Confirmed,
    ) : SpotifyCatalogPage
}

internal enum class CatalogInputProblem { Isrc, MusicBrainzId }

internal data class LookupRecordingCodes(
    val mbid: RecordingMbid?,
) : Action

internal data class SearchWithCode(
    val code: ExactIsrc,
) : Action

private data class RecordingCodesRead(
    val result: PublicRead<RecordingCodes>,
) : Action

internal data class SearchSpotify(
    val code: ExactIsrc?,
) : Action

internal data class PickSpotifyCandidate(
    val selected: SpotifyTrackUri,
) : Action

internal data class LookupDraftRecording(
    val ref: DraftTrackRef,
    val mbid: RecordingMbid,
) : Action

internal data object KeepDraftRecording : Action

private data class DraftRecordingKept(
    val stored: Boolean,
) : Action

internal data object ClearSpotifyCatalog : Action

internal data object MoreSpotifyCandidates : Action

internal data object BackToSpotifyCandidates : Action

private data class CatalogFound(
    val result: SpotifyCatalogLookup,
) : Action

private data class CatalogConfirmed(
    val result: SpotifyCatalogSelection,
) : Action

internal fun spotifyCatalogMachine(
    actions: SpotifyCatalogActions,
    metadata: RecordingCodeLookup,
    drafts: SpotifyAwardDraftShelf? = null,
) = screenMachine<SpotifyCatalogPage, Action, Nothing>(
    id = DefinitionId("desktop-spotify-exact-catalog"),
    version = DefinitionVersion("1"),
    initial = SpotifyCatalogPage.Entry(),
) {
    inputStates(metadata, drafts)
    verifiedStates(drafts)
    state<SpotifyCatalogPage.Looking> {
        onEnter {
            val job = state as SpotifyCatalogPage.Looking
            dispatch(CatalogFound(actions.lookup(job.isrc, job.offset)))
        }
        on<CatalogFound> {
            target { SpotifyCatalogPage.Review(state as SpotifyCatalogPage.Looking, it.result) }
        }
    }
    state<SpotifyCatalogPage.Review> {
        on<ClearSpotifyCatalog> { target { SpotifyCatalogPage.Entry() } }
        on<MoreSpotifyCandidates> {
            guard { (state as SpotifyCatalogPage.Review).next != null }
            target {
                val current = state as SpotifyCatalogPage.Review
                current.request.copy(offset = requireNotNull(current.next))
            }
        }
        on<PickSpotifyCandidate> {
            guard { (state as SpotifyCatalogPage.Review).permits(it.selected) }
            target { SpotifyCatalogPage.Confirming(state as SpotifyCatalogPage.Review, it.selected) }
        }
    }
    state<SpotifyCatalogPage.Confirming> {
        onEnter {
            val job = state as SpotifyCatalogPage.Confirming
            dispatch(CatalogConfirmed(actions.confirm(job.review.request.isrc, job.selected)))
        }
        on<CatalogConfirmed> {
            target { SpotifyCatalogPage.Result((state as SpotifyCatalogPage.Confirming).review, it.result) }
        }
    }
}

private typealias CatalogGraph = ScreenMachineBuilder<SpotifyCatalogPage, Action, Nothing>

private fun CatalogGraph.inputStates(
    metadata: RecordingCodeLookup,
    drafts: SpotifyAwardDraftShelf?,
) {
    state<SpotifyCatalogPage.Entry> {
        on<SearchSpotify> {
            guard { it.code != null }
            target { SpotifyCatalogPage.Looking(requireNotNull(it.code), 0) }
        }
        on<SearchSpotify> {
            guard { it.code == null }
            target { SpotifyCatalogPage.Entry(CatalogInputProblem.Isrc) }
        }
        on<LookupRecordingCodes> {
            guard { it.mbid != null }
            target { SpotifyCatalogPage.ReadingRecording(requireNotNull(it.mbid)) }
        }
        on<LookupRecordingCodes> {
            guard { it.mbid == null }
            target { SpotifyCatalogPage.Entry(CatalogInputProblem.MusicBrainzId) }
        }
        on<LookupDraftRecording> {
            guard { drafts?.recording(it.ref)?.mbid == it.mbid }
            target { SpotifyCatalogPage.ReadingRecording(it.mbid, it.ref) }
        }
    }
    state<SpotifyCatalogPage.ReadingRecording> {
        onEnter {
            val job = state as SpotifyCatalogPage.ReadingRecording
            dispatch(RecordingCodesRead(metadata.recordingCodes(job.mbid)))
        }
        on<RecordingCodesRead> {
            target { SpotifyCatalogPage.CodeReview(it.result, (state as SpotifyCatalogPage.ReadingRecording).draft) }
        }
    }
    state<SpotifyCatalogPage.CodeReview> {
        on<ClearSpotifyCatalog> { target { SpotifyCatalogPage.Entry() } }
        on<SearchWithCode> {
            guard { it.code in (state as SpotifyCatalogPage.CodeReview).codes }
            target { SpotifyCatalogPage.Looking(it.code, 0, (state as SpotifyCatalogPage.CodeReview).draft) }
        }
    }
}

private fun CatalogGraph.verifiedStates(drafts: SpotifyAwardDraftShelf?) {
    state<SpotifyCatalogPage.Result> {
        on<BackToSpotifyCandidates> { target { (state as SpotifyCatalogPage.Result).review } }
        on<ClearSpotifyCatalog> { target { SpotifyCatalogPage.Entry() } }
        on<KeepDraftRecording> {
            guard { (state as SpotifyCatalogPage.Result).canKeepDraft() }
            target {
                val current = state as SpotifyCatalogPage.Result
                SpotifyCatalogPage.Keeping(current, requireNotNull(current.draft), requireNotNull(current.verified))
            }
        }
    }
    state<SpotifyCatalogPage.Keeping> {
        onEnter {
            val ready = state as SpotifyCatalogPage.Keeping
            dispatch(DraftRecordingKept(drafts?.remember(ready.draft, ready.verified) == true))
        }
        on<DraftRecordingKept> {
            target { (state as SpotifyCatalogPage.Keeping).previous.copy(stored = it.stored) }
        }
    }
}

internal fun SpotifyCatalogPage.Result.canKeepDraft(): Boolean = draft != null && verified != null && stored == null

internal class SpotifyCatalogComponent(
    context: ComponentContext,
    actions: SpotifyCatalogActions,
    metadata: RecordingCodeLookup,
    draftShelf: SpotifyAwardDraftShelf? = null,
) {
    val draft: StateFlow<SpotifyAwardDraft?> = draftShelf?.state ?: MutableStateFlow(null)

    private val store =
        context.retainedMachine(
            key = "desktop-spotify-exact-catalog",
            machine = spotifyCatalogMachine(actions, metadata, draftShelf),
            initial = SpotifyCatalogPage.Entry(),
        )

    val state = store.state

    fun dispatch(action: Action) {
        store.dispatch(action)
    }
}
