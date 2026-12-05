package music.discovery.desktop

import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import music.discovery.provider.spotify.AppendDecision
import music.discovery.provider.spotify.AppendPause
import music.discovery.provider.spotify.BlockedReason
import music.discovery.provider.spotify.SpotifyExportStatus
import music.discovery.provider.spotify.SpotifyProblem
import java.time.Instant

@Composable
internal fun spotifyAppendFinished(
    page: SpotifyAppendPage.Finished,
    component: SpotifyAppendComponent,
) {
    Text(page.result.message())
    page.refreshTarget()?.let {
        Button(onClick = { component.dispatch(RefreshAuthorizedAppend) }) {
            Text(desktopText("spotifyAppendRefresh"))
        }
    }
    OutlinedButton(onClick = { component.dispatch(EditAppend) }) { Text(desktopText("spotifyAppendEdit")) }
}

private fun SpotifyAppendResult.message(): String =
    when (this) {
        SpotifyAppendResult.NoAccess -> desktopText("spotifyAppendNoAccess")
        SpotifyAppendResult.AccountChanged -> desktopText("spotifyAppendWrongAccount")
        is SpotifyAppendResult.Show -> status.message()
    }

private fun SpotifyExportStatus.message(): String =
    when (this) {
        is SpotifyExportStatus.Verified -> desktopText("spotifyAppendVerified", added)
        is SpotifyExportStatus.Paused -> reason.message()
        is SpotifyExportStatus.Review -> decision.message()
        SpotifyExportStatus.AlreadyRecorded -> desktopText("spotifyAppendRecorded")
        SpotifyExportStatus.MissingJob -> desktopText("spotifyAppendMissing")
        SpotifyExportStatus.WorkerBusy -> desktopText("spotifyAppendBusy")
        SpotifyExportStatus.Unavailable -> desktopText("spotifyAppendUnavailable")
    }

private fun AppendDecision.message(): String =
    when (this) {
        AppendDecision.AwaitingCommitEvidence -> desktopText("spotifyAppendUnknown")
        AppendDecision.ContentsDiverged -> desktopText("spotifyAppendDiverged")
        AppendDecision.DestinationChanged -> desktopText("spotifyAppendWrongAccount")
        is AppendDecision.ProviderBlocked -> reason.appendMessage()
        else -> desktopText("spotifyAppendUnstable")
    }

private fun AppendPause.message(): String =
    when (this) {
        is AppendPause.WaitUntil -> desktopText("spotifyAppendRetryAt", Instant.ofEpochMilli(epochMillis).toString())
        is AppendPause.Blocked -> reason.message()
        AppendPause.None -> desktopText("spotifyAppendUnavailable")
    }

private fun BlockedReason.message(): String =
    when (this) {
        BlockedReason.RefreshRequired -> desktopText("spotifyAppendRefreshNeeded")
        BlockedReason.ReauthorizationRequired -> desktopText("spotifyAppendNoAccess")
        BlockedReason.Permission, BlockedReason.MissingTarget -> desktopText("spotifyAppendNotPrivate")
        BlockedReason.Quota -> desktopText("spotifyAppendQuota")
        BlockedReason.InvalidResponse -> desktopText("spotifyAppendUnstable")
    }

internal fun SpotifyProblem.appendMessage(): String =
    when (this) {
        SpotifyProblem.AuthenticationRequired -> desktopText("spotifyAppendNoAccess")
        SpotifyProblem.Forbidden, SpotifyProblem.NotFound -> desktopText("spotifyAppendNotPrivate")
        SpotifyProblem.QuotaExceeded -> desktopText("spotifyAppendQuota")
        is SpotifyProblem.Throttled -> desktopText("spotifyAppendThrottled")
        SpotifyProblem.InvalidResponse, SpotifyProblem.ReadBudgetExceeded -> desktopText("spotifyAppendUnstable")
        SpotifyProblem.Unavailable -> desktopText("spotifyAppendUnavailable")
    }
