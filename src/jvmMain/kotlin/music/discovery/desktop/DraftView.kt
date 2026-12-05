package music.discovery.desktop

internal val loadDraftButton = button("loadDraft", DiscoveryAction.LoadDraft)
internal val saveDraftButton = button("saveDraft", DiscoveryAction.SaveDraft)
private val continueDraft = button("continueDraft", DiscoveryAction.ContinueDraft)
private val deleteDraft = button("deleteDraft", DiscoveryAction.DeleteDraft)
private val start = button("backToStart", DiscoveryAction.Reset)

internal fun DraftScreen.toDraftView(): DiscoveryView =
    when (this) {
        DraftScreen.LoadingDraft,
        DraftScreen.RemovingDraft,
        is DraftScreen.SavingDraft,
        -> {
            DiscoveryView(desktopText("draftWorking"))
        }

        is DraftScreen.SavedDraft -> {
            DiscoveryView(
                desktopText("draftSaved"),
                listOf(desktopText("draftSummary", session.completed, session.input.tracks.size)),
                listOf(continueDraft, deleteDraft, start),
            )
        }

        is DraftScreen.DraftWriteFailed -> {
            DiscoveryView(
                desktopText("draftWriteFailed"),
                buttons = listOf(saveDraftButton, continueDraft, start),
            )
        }

        is DraftScreen.DraftReadProblem -> {
            problem.toView()
        }
    }

private fun DraftLoad.toView(): DiscoveryView =
    when (this) {
        DraftLoad.Empty -> {
            DiscoveryView(desktopText("noDraft"), buttons = listOf(start))
        }

        DraftLoad.Invalid -> {
            DiscoveryView(desktopText("invalidDraft"), buttons = listOf(deleteDraft, start))
        }

        DraftLoad.Unavailable -> {
            val buttons = listOf(loadDraftButton, start)
            DiscoveryView(desktopText("draftUnavailable"), buttons = buttons)
        }

        is DraftLoad.Found -> {
            error("A loaded draft is handled on a separate screen")
        }
    }
