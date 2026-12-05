package music.discovery.desktop

internal fun DiscoveryGraph.draftStates(drafts: DraftStore) {
    state<DraftScreen.LoadingDraft> {
        onEnter { dispatch(DiscoveryAction.DraftLoaded(drafts.load())) }
        on<DiscoveryAction.DraftLoaded> {
            guard { action -> action.result is DraftLoad.Found }
            target { action ->
                val checkpoint = (action.result as DraftLoad.Found).checkpoint
                DraftScreen.SavedDraft(DiscoverySession(checkpoint.input, checkpoint.confirmed, checkpoint.omitted))
            }
        }
        on<DiscoveryAction.DraftLoaded> {
            guard { action -> action.result !is DraftLoad.Found }
            target { action -> DraftScreen.DraftReadProblem(action.result) }
        }
    }
    state<DraftScreen.SavedDraft> {
        on<DiscoveryAction.ContinueDraft> {
            guard {
                val session = (state as DraftScreen.SavedDraft).session
                session.completed < session.input.tracks.size
            }
            target { DiscoveryState.CatalogConsent((state as DraftScreen.SavedDraft).session) }
        }
        on<DiscoveryAction.ContinueDraft> {
            guard {
                val session = (state as DraftScreen.SavedDraft).session
                session.completed == session.input.tracks.size && session.confirmed.isNotEmpty()
            }
            target { DiscoveryState.CountConsent((state as DraftScreen.SavedDraft).session) }
        }
        on<DiscoveryAction.DeleteDraft> { target { DraftScreen.RemovingDraft } }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DraftScreen.DraftReadProblem> {
        on<DiscoveryAction.LoadDraft> { target { DraftScreen.LoadingDraft } }
        on<DiscoveryAction.DeleteDraft> { target { DraftScreen.RemovingDraft } }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    draftWrites(drafts)
}

private fun DiscoveryGraph.draftWrites(drafts: DraftStore) {
    state<DraftScreen.SavingDraft> {
        onEnter {
            val session = (state as DraftScreen.SavingDraft).session
            dispatch(DiscoveryAction.DraftWritten(drafts.save(session.checkpoint())))
        }
        on<DiscoveryAction.DraftWritten> {
            guard { action -> action.result == DraftWrite.Success }
            target { DraftScreen.SavedDraft((state as DraftScreen.SavingDraft).session) }
        }
        on<DiscoveryAction.DraftWritten> {
            guard { action -> action.result == DraftWrite.Unavailable }
            target { DraftScreen.DraftWriteFailed((state as DraftScreen.SavingDraft).session) }
        }
    }
    state<DraftScreen.DraftWriteFailed> {
        on<DiscoveryAction.SaveDraft> {
            target { DraftScreen.SavingDraft((state as DraftScreen.DraftWriteFailed).session) }
        }
        on<DiscoveryAction.ContinueDraft> {
            guard {
                val session = (state as DraftScreen.DraftWriteFailed).session
                session.completed < session.input.tracks.size
            }
            target { DiscoveryState.CatalogConsent((state as DraftScreen.DraftWriteFailed).session) }
        }
        on<DiscoveryAction.ContinueDraft> {
            guard {
                val session = (state as DraftScreen.DraftWriteFailed).session
                session.completed == session.input.tracks.size && session.confirmed.isNotEmpty()
            }
            target { DiscoveryState.CountConsent((state as DraftScreen.DraftWriteFailed).session) }
        }
        on<DiscoveryAction.Reset> { target { DiscoveryState.Start } }
    }
    state<DraftScreen.RemovingDraft> {
        onEnter { dispatch(DiscoveryAction.DraftDeleted(drafts.delete())) }
        on<DiscoveryAction.DraftDeleted> {
            guard { action -> action.result == DraftWrite.Success }
            target { DiscoveryState.Start }
        }
        on<DiscoveryAction.DraftDeleted> {
            guard { action -> action.result == DraftWrite.Unavailable }
            target { DraftScreen.DraftReadProblem(DraftLoad.Unavailable) }
        }
    }
}
