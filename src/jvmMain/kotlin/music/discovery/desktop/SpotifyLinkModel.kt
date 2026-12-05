package music.discovery.desktop

import actron.core.Action

internal enum class SpotifyLinkOperation : Action { Inspect, Remember, Session, Test, Disconnect }

internal enum class SpotifyLinkStatus(
    val labelKey: String,
) {
    Missing("spotifyMissing"),
    Stored("spotifyStored"),
    SessionOnly("spotifyActiveSession"),
    Verified("spotifyVerified"),
    Expired("spotifyExpired"),
    Locked("spotifyLocked"),
    InvalidClientId("spotifyInvalidClient"),
    InvalidLocalData("spotifyInvalidData"),
    AuthorizationDenied("spotifyDenied"),
    TimedOut("spotifyTimeout"),
    BrowserUnavailable("spotifyBrowser"),
    InsufficientScope("spotifyScope"),
    Quota("spotifyQuota"),
    Limited("spotifyLimited"),
    Unavailable("spotifyUnavailable"),
    Disconnected("spotifyDisconnected"),
    Unchanged("spotifyMissing"),
}

internal sealed interface SpotifyClientChoice {
    data class Entered(
        val id: String,
    ) : SpotifyClientChoice

    data object Invalid : SpotifyClientChoice

    data object Cancelled : SpotifyClientChoice
}

internal fun interface SpotifyClientPrompt {
    suspend fun choose(): SpotifyClientChoice
}

internal fun interface SpotifyActions {
    val storage: KeyStorage get() = KeyStorage.SessionOnly

    suspend fun perform(operation: SpotifyLinkOperation): SpotifyLinkStatus
}
