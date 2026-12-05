package music.discovery.desktop

import actron.compose.collectAsUiState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import music.discovery.provider.spotify.CreatePlaylistOutcome
import music.discovery.provider.spotify.CreatePlaylistResult
import music.discovery.provider.spotify.NewPlaylistName
import music.discovery.provider.spotify.PlaylistDenial

private const val ACCOUNT_SUFFIX_LENGTH = 6

@Composable
internal fun spotifyCreate(component: SpotifyCreateComponent) {
    val snapshot by component.state.collectAsUiState()
    var title by remember { mutableStateOf("") }
    Text(desktopText("spotifyCreateIntro"))
    when (val page = snapshot.context) {
        is SpotifyCreatePage.Entry -> {
            if (page.invalid) Text(desktopText("spotifyCreateInvalid"))
            OutlinedTextField(
                title,
                { title = it },
                label = { Text(desktopText("spotifyCreateName")) },
                singleLine = true,
            )
            Button(onClick = { component.dispatch(ReviewCreation(NewPlaylistName.parse(title))) }) {
                Text(desktopText("spotifyCreateReviewButton"))
            }
            OutlinedButton(onClick = { component.dispatch(CheckCreation(NewPlaylistName.parse(title))) }) {
                Text(desktopText("spotifyCreateInspect"))
            }
        }

        is SpotifyCreatePage.Preparing, is SpotifyCreatePage.Working -> {
            Text(desktopText("spotifyCreateWorking"))
        }

        is SpotifyCreatePage.Review -> {
            spotifyCreateReview(page.result, component)
            OutlinedButton(onClick = { component.dispatch(EditCreation) }) { Text(desktopText("spotifyCreateBack")) }
        }

        is SpotifyCreatePage.Result -> {
            spotifyCreateResult(page.result)
            OutlinedButton(onClick = { component.dispatch(EditCreation) }) { Text(desktopText("spotifyCreateBack")) }
        }
    }
}

@Composable
private fun spotifyCreateReview(
    result: SpotifyCreateReview,
    component: SpotifyCreateComponent,
) {
    when (result) {
        SpotifyCreateReview.NoAccess -> {
            Text(desktopText("spotifyAppendNoAccess"))
        }

        is SpotifyCreateReview.Ready -> {
            val suffix = result.key.account.takeLast(ACCOUNT_SUFFIX_LENGTH)
            Text(desktopText("spotifyCreateReview", result.key.name.value, suffix))
            Text(desktopText("spotifyCreatePrivacy"))
            Button(onClick = { component.dispatch(ApproveCreation) }) { Text(desktopText("spotifyCreateApprove")) }
        }
    }
}

@Composable
private fun spotifyCreateResult(result: SpotifyCreateResult) {
    when (result) {
        SpotifyCreateResult.NoAccess -> Text(desktopText("spotifyAppendNoAccess"))
        SpotifyCreateResult.AccountChanged -> Text(desktopText("spotifyAppendWrongAccount"))
        is SpotifyCreateResult.Outcome -> spotifyCreateRecorded(result.result)
    }
}

@Composable
private fun spotifyCreateRecorded(result: CreatePlaylistResult) {
    when (result) {
        CreatePlaylistResult.NoRecord -> Text(desktopText("spotifyCreateNone"))
        CreatePlaylistResult.Unavailable -> Text(desktopText("spotifyCreateUnavailable"))
        is CreatePlaylistResult.Recorded -> spotifyCreateOutcome(result.outcome)
    }
}

@Composable
private fun spotifyCreateOutcome(outcome: CreatePlaylistOutcome) {
    when (outcome) {
        CreatePlaylistOutcome.InDoubt -> {
            Text(desktopText("spotifyCreateDoubt"))
        }

        is CreatePlaylistOutcome.Created -> {
            val links = LocalUriHandler.current
            Text(desktopText("spotifyCreateReady"))
            SelectionContainer { Text(outcome.playlistId) }
            OutlinedButton(onClick = { links.openUri("https://open.spotify.com/playlist/${outcome.playlistId}") }) {
                Text(desktopText("spotifyCreateOpen"))
            }
        }

        is CreatePlaylistOutcome.Denied -> {
            Text(outcome.reason.userMessage())
        }
    }
}

private fun PlaylistDenial.userMessage(): String =
    when (this) {
        PlaylistDenial.Authorization -> desktopText("spotifyAppendNoAccess")
        PlaylistDenial.Permission -> desktopText("spotifyCreatePermission")
        PlaylistDenial.Limit -> desktopText("spotifyCreateLimit")
        PlaylistDenial.Invalid -> desktopText("spotifyCreateRejected")
    }
