package music.discovery.desktop

internal sealed interface DraftScreen : DiscoveryState {
    data object LoadingDraft : DraftScreen

    data object RemovingDraft : DraftScreen

    data class SavedDraft(
        val session: DiscoverySession,
    ) : DraftScreen

    data class SavingDraft(
        val session: DiscoverySession,
    ) : DraftScreen

    data class DraftWriteFailed(
        val session: DiscoverySession,
    ) : DraftScreen

    data class DraftReadProblem(
        val problem: DraftLoad,
    ) : DraftScreen
}
