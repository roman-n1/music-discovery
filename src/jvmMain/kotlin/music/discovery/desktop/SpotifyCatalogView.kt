package music.discovery.desktop

import actron.compose.collectAsUiState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalUriHandler
import music.discovery.provider.PublicRead
import music.discovery.provider.spotify.AccountAvailability
import music.discovery.provider.spotify.SpotifyCatalogCandidate
import music.discovery.provider.spotify.SpotifyCatalogLookup
import music.discovery.provider.spotify.SpotifyCatalogSelection
import music.discovery.provider.spotify.SpotifyProblem

@Composable
internal fun spotifyCatalog(component: SpotifyCatalogComponent) {
    val snapshot by component.state.collectAsUiState()
    val draft by component.draft.collectAsState()
    Text(desktopText("spotifyCatalogIntro"))
    when (val page = snapshot.context) {
        is SpotifyCatalogPage.Entry -> {
            spotifyCatalogEntry(page, component, draft)
        }

        is SpotifyCatalogPage.ReadingRecording -> {
            Text(desktopText("spotifyCatalogReadingCodes"))
        }

        is SpotifyCatalogPage.CodeReview -> {
            recordingCodeReview(page, component)
            OutlinedButton(onClick = { component.dispatch(ClearSpotifyCatalog) }) {
                Text(desktopText("spotifyCatalogEdit"))
            }
        }

        is SpotifyCatalogPage.Looking, is SpotifyCatalogPage.Confirming, is SpotifyCatalogPage.Keeping -> {
            Text(desktopText("spotifyCatalogWorking"))
        }

        is SpotifyCatalogPage.Review -> {
            spotifyCatalogReview(page, component)
            OutlinedButton(onClick = { component.dispatch(ClearSpotifyCatalog) }) {
                Text(desktopText("spotifyCatalogEdit"))
            }
        }

        is SpotifyCatalogPage.Result -> {
            spotifyCatalogResult(page.result)
            if (page.canKeepDraft()) {
                Button(onClick = { component.dispatch(KeepDraftRecording) }) { Text(desktopText("spotifyDraftKeep")) }
            }
            page.stored?.let { Text(desktopText(if (it) "spotifyDraftKept" else "spotifyDraftChanged")) }
            OutlinedButton(onClick = { component.dispatch(BackToSpotifyCandidates) }) {
                Text(desktopText("spotifyCatalogBackToMatches"))
            }
            TextButton(onClick = { component.dispatch(ClearSpotifyCatalog) }) {
                Text(desktopText("spotifyCatalogEdit"))
            }
        }
    }
}

@Composable
private fun recordingCodeReview(
    page: SpotifyCatalogPage.CodeReview,
    component: SpotifyCatalogComponent,
) {
    when (page.result) {
        is PublicRead.Available -> {
            if (page.codes.isEmpty()) Text(desktopText("spotifyCatalogNoCodes"))
            page.codes.forEach { code ->
                Button(onClick = { component.dispatch(SearchWithCode(code)) }) {
                    Text(desktopText("spotifyCatalogSearchCode", code.value))
                }
            }
        }

        is PublicRead.Throttled -> {
            Text(desktopText("spotifyCatalogCodesLimited"))
        }

        PublicRead.Unavailable, PublicRead.InvalidResponse -> {
            Text(desktopText("spotifyCatalogCodesFailed"))
        }
    }
}

@Composable
private fun spotifyCatalogReview(
    page: SpotifyCatalogPage.Review,
    component: SpotifyCatalogComponent,
) {
    when (val result = page.result) {
        is SpotifyCatalogLookup.Review -> {
            if (result.candidates.isEmpty()) Text(desktopText("spotifyCatalogNoMatches"))
            result.candidates.forEach { spotifyCatalogCandidate(it, component) }
            page.next?.let {
                OutlinedButton(onClick = { component.dispatch(MoreSpotifyCandidates) }) {
                    Text(desktopText("spotifyCatalogNext"))
                }
            }
            if (page.reachedSearchLimit()) Text(desktopText("spotifyCatalogLimit"))
        }

        is SpotifyCatalogLookup.Failed -> {
            Text(result.reason.catalogMessage())
        }
    }
}

@Composable
private fun spotifyCatalogCandidate(
    candidate: SpotifyCatalogCandidate,
    component: SpotifyCatalogComponent,
) {
    val links = LocalUriHandler.current
    val artists = candidate.artists.joinToString(", ")
    val subtitle = desktopText("spotifyCatalogCandidate", candidate.title, artists, candidate.album)
    Text(subtitle)
    Text(candidate.availability.marketMessage())
    Row {
        TextButton(onClick = { links.openUri(candidate.providerLink) }) { Text(desktopText("spotifyCatalogOpen")) }
        Button(
            enabled = candidate.canVerify(),
            onClick = { component.dispatch(PickSpotifyCandidate(candidate.uri)) },
        ) {
            Text(desktopText("spotifyCatalogConfirm"))
        }
    }
}

@Composable
private fun spotifyCatalogResult(result: SpotifyCatalogSelection) {
    when (result) {
        is SpotifyCatalogSelection.Confirmed -> {
            Text(desktopText("spotifyCatalogConfirmed"))
            SelectionContainer { Text(result.candidate.uri.value) }
        }

        SpotifyCatalogSelection.IdentityChanged -> {
            Text(desktopText("spotifyCatalogChanged"))
        }

        SpotifyCatalogSelection.MarketNotVerified -> {
            Text(desktopText("spotifyCatalogMarketUnknown"))
        }

        is SpotifyCatalogSelection.Failed -> {
            Text(result.reason.catalogMessage())
        }
    }
}

private fun SpotifyCatalogPage.Review.reachedSearchLimit(): Boolean =
    (result as? SpotifyCatalogLookup.Review)?.hasMore == true && next == null

private fun SpotifyCatalogCandidate.canVerify(): Boolean = availability == AccountAvailability.Available

private fun AccountAvailability.marketMessage(): String =
    when (this) {
        AccountAvailability.Available -> desktopText("spotifyCatalogMarketAvailable")
        AccountAvailability.Unavailable -> desktopText("spotifyCatalogMarketUnavailable")
        AccountAvailability.Unknown -> desktopText("spotifyCatalogMarketUnknown")
    }

private fun SpotifyProblem.catalogMessage(): String =
    when (this) {
        SpotifyProblem.AuthenticationRequired -> desktopText("spotifyCatalogConnect")
        SpotifyProblem.Forbidden -> desktopText("spotifyCatalogPermission")
        SpotifyProblem.QuotaExceeded -> desktopText("spotifyCatalogQuota")
        is SpotifyProblem.Throttled -> desktopText("spotifyCatalogThrottled")
        SpotifyProblem.ReadBudgetExceeded -> desktopText("spotifyCatalogLimit")
        else -> desktopText("spotifyCatalogFailed")
    }
