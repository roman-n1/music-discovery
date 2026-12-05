package music.discovery.desktop

import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.ScreenMachineBuilder
import actron.statechart.machine.screenMachine
import music.discovery.OmittedReason
import music.discovery.enrichCsvTracks
import music.discovery.lookupCsvRows
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.PublicRead
import java.time.Instant

internal fun discoveryMachine(
    files: DiscoveryFiles,
    discovery: OpenDiscovery,
    drafts: DraftStore,
    now: () -> Instant,
) = screenMachine<DiscoveryState, DiscoveryAction, Nothing>(
    id = DefinitionId("desktop-online-discovery"),
    version = DefinitionVersion("1"),
    initial = DiscoveryState.Start,
) {
    importStates(files)
    catalogStates(discovery, now)
    reviewStates()
    countStates(discovery, now)
    outputStates(files)
    draftStates(drafts)
}

internal typealias DiscoveryGraph = ScreenMachineBuilder<DiscoveryState, DiscoveryAction, Nothing>

private fun DiscoveryGraph.importStates(files: DiscoveryFiles) {
    state<DiscoveryState.Start> {
        on<DiscoveryAction.OpenCsv> { target { DiscoveryState.Importing } }
        on<DiscoveryAction.LoadDraft> { target { DraftScreen.LoadingDraft } }
    }
    state<DiscoveryState.Importing> {
        onEnter { dispatch(DiscoveryAction.Imported(files.importCsv())) }
        on<DiscoveryAction.Imported> {
            guard { action -> action.result is CsvInput.Accepted }
            target { action ->
                val input = (action.result as CsvInput.Accepted).playlist
                DiscoveryState.CatalogConsent(DiscoverySession(input))
            }
        }
        on<DiscoveryAction.Imported> {
            guard { action -> action.result is CsvInput.Rejected }
            target { action -> DiscoveryState.ImportFailed((action.result as CsvInput.Rejected).reason) }
        }
        on<DiscoveryAction.Imported> {
            guard { action -> action.result is CsvInput.NoSelection }
            target { DiscoveryState.Start }
        }
    }
    state<DiscoveryState.ImportFailed> {
        on<DiscoveryAction.OpenCsv> { target { DiscoveryState.Importing } }
    }
}

private fun DiscoveryGraph.catalogStates(
    discovery: OpenDiscovery,
    now: () -> Instant,
) {
    state<DiscoveryState.CatalogConsent> {
        on<DiscoveryAction.ApproveCatalog> {
            target { DiscoveryState.LookingUp((state as DiscoveryState.CatalogConsent).session) }
        }
        on<DiscoveryAction.SaveDraft> {
            target { DraftScreen.SavingDraft((state as DiscoveryState.CatalogConsent).session) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DiscoveryState.LookingUp> {
        onEnter {
            val work = state as DiscoveryState.LookingUp
            val result = lookupCsvRows(listOf(work.track), discovery).single().lookup
            dispatch(DiscoveryAction.CatalogRead(work.request, result))
        }
        on<DiscoveryAction.CatalogRead> {
            guard { action ->
                val work = state as DiscoveryState.LookingUp
                work.request == action.request && action.result is PublicRead.Failure
            }
            target { action ->
                val failure = ReadFailure(action.result as PublicRead.Failure, now())
                DiscoveryState.CatalogFailed((state as DiscoveryState.LookingUp).session, failure)
            }
        }
        on<DiscoveryAction.CatalogRead> {
            guard { action ->
                val work = state as DiscoveryState.LookingUp
                work.request == action.request && action.hasCandidates()
            }
            target { action ->
                val work = state as DiscoveryState.LookingUp
                val candidates = (action.result as PublicRead.Available).value
                DiscoveryState.Review(work.session, work.track, candidates, work.request)
            }
        }
        on<DiscoveryAction.CatalogRead> {
            guard { action ->
                val work = state as DiscoveryState.LookingUp
                work.request == action.request && action.hasNoCandidates()
            }
            target {
                val work = state as DiscoveryState.LookingUp
                DiscoveryState.Advancing(work.session.omit(work.track, OmittedReason.NoCandidate))
            }
        }
        on<DiscoveryAction.CancelLookup> {
            target { DiscoveryState.CatalogConsent((state as DiscoveryState.LookingUp).session) }
        }
    }
    state<DiscoveryState.CatalogFailed> {
        on<DiscoveryAction.Retry> {
            guard { (state as DiscoveryState.CatalogFailed).failure.allowsRetry(now()) }
            target { DiscoveryState.LookingUp((state as DiscoveryState.CatalogFailed).session) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
}

private fun DiscoveryGraph.reviewStates() {
    state<DiscoveryState.Review> {
        on<DiscoveryAction.Select> {
            guard { action -> (state as DiscoveryState.Review).accepts(action) }
            target { action ->
                val review = state as DiscoveryState.Review
                DiscoveryState.Advancing(review.session.confirm(review.track, review.candidates, action.id))
            }
        }
        on<DiscoveryAction.Skip> {
            guard { action -> action.request == (state as DiscoveryState.Review).request }
            target {
                val review = state as DiscoveryState.Review
                DiscoveryState.Advancing(review.session.omit(review.track, OmittedReason.Skipped))
            }
        }
        on<DiscoveryAction.SaveDraft> {
            target { DraftScreen.SavingDraft((state as DiscoveryState.Review).session) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DiscoveryState.Advancing> {
        always {
            guard { (state as DiscoveryState.Advancing).hasMore }
            target { DiscoveryState.LookingUp((state as DiscoveryState.Advancing).session) }
        }
        always {
            guard {
                val advanced = state as DiscoveryState.Advancing
                advanced.session.confirmed.isNotEmpty() && !advanced.hasMore
            }
            target { DiscoveryState.CountConsent((state as DiscoveryState.Advancing).session) }
        }
        always {
            guard {
                val advanced = state as DiscoveryState.Advancing
                advanced.session.confirmed.isEmpty() && !advanced.hasMore
            }
            target { DiscoveryState.NoSelections((state as DiscoveryState.Advancing).session) }
        }
    }
}

private fun DiscoveryGraph.countStates(
    discovery: OpenDiscovery,
    now: () -> Instant,
) {
    state<DiscoveryState.CountConsent> {
        on<DiscoveryAction.ApproveCounts> {
            target { DiscoveryState.Counting((state as DiscoveryState.CountConsent).session) }
        }
        on<DiscoveryAction.SaveDraft> {
            target { DraftScreen.SavingDraft((state as DiscoveryState.CountConsent).session) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DiscoveryState.Counting> {
        onEnter {
            val work = state as DiscoveryState.Counting
            val result = enrichCsvTracks(work.session.confirmed, discovery) { now().toString() }
            dispatch(DiscoveryAction.CountsRead(work.request, result))
        }
        on<DiscoveryAction.CountsRead> {
            guard { action ->
                val work = state as DiscoveryState.Counting
                work.request == action.request && action.result is PublicRead.Available
            }
            target { action ->
                val result = (action.result as PublicRead.Available).value
                DiscoveryState.Preview((state as DiscoveryState.Counting).session.report(result))
            }
        }
        on<DiscoveryAction.CountsRead> {
            guard { action ->
                val work = state as DiscoveryState.Counting
                work.request == action.request && action.result is PublicRead.Failure
            }
            target { action ->
                val failure = ReadFailure(action.result as PublicRead.Failure, now())
                DiscoveryState.CountsFailed((state as DiscoveryState.Counting).session, failure)
            }
        }
        on<DiscoveryAction.CancelCounts> {
            target { DiscoveryState.CountConsent((state as DiscoveryState.Counting).session) }
        }
    }
    state<DiscoveryState.CountsFailed> {
        on<DiscoveryAction.Retry> {
            guard { (state as DiscoveryState.CountsFailed).failure.allowsRetry(now()) }
            target { DiscoveryState.Counting((state as DiscoveryState.CountsFailed).session) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
}

private fun DiscoveryGraph.outputStates(files: DiscoveryFiles) {
    state<DiscoveryState.NoSelections> {
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DiscoveryState.Preview> {
        on<DiscoveryAction.Save> {
            target { DiscoveryState.Saving((state as DiscoveryState.Preview).report) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DiscoveryState.Saving> {
        onEnter { dispatch(DiscoveryAction.Saved(files.save((state as DiscoveryState.Saving).report))) }
        on<DiscoveryAction.Saved> {
            target { action -> DiscoveryState.Preview((state as DiscoveryState.Saving).report, action.result) }
        }
    }
}

private fun DiscoveryState.Review.accepts(action: DiscoveryAction.Select): Boolean =
    request == action.request && candidates.any { it.id == action.id }

private fun DiscoveryAction.CatalogRead.hasCandidates(): Boolean {
    val read = result
    return read is PublicRead.Available && read.value.isNotEmpty()
}

private fun DiscoveryAction.CatalogRead.hasNoCandidates(): Boolean {
    val read = result
    return read is PublicRead.Available && read.value.isEmpty()
}
