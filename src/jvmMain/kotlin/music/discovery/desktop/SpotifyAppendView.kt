package music.discovery.desktop

import actron.compose.collectAsUiState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import music.discovery.provider.spotify.AppendInputResult
import music.discovery.provider.spotify.AppendPreview

private const val SHOW_INVALID_ROWS = 12

@Composable
internal fun spotifyAppend(component: SpotifyAppendComponent) {
    val snapshot by component.state.collectAsUiState()
    val draft by component.draft.collectAsState()
    var playlist by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf("") }
    Text(desktopText("spotifyAppendIntro"))
    when (val page = snapshot.context) {
        is SpotifyAppendPage.Enter -> {
            page.error?.let { Text(it.message()) }
            draft?.let { staged ->
                Text(desktopText("spotifyDraftStatus", staged.title, staged.additions.size, staged.tracks.size))
                if (staged.additions.isNotEmpty()) {
                    OutlinedButton(onClick = { tracks = staged.additions.joinToString("\n") { it.value } }) {
                        Text(staged.appendDraftLabel())
                    }
                }
            }
            OutlinedTextField(
                playlist,
                { playlist = it },
                label = { Text(desktopText("spotifyAppendId")) },
                singleLine = true,
            )
            OutlinedTextField(
                tracks,
                { tracks = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(desktopText("spotifyAppendUris")) },
                minLines = 4,
                maxLines = 12,
            )
            Button(onClick = { component.dispatch(previewRequest(playlist, tracks)) }) {
                Text(desktopText("spotifyAppendPreview"))
            }
            OutlinedButton(onClick = { component.dispatch(ResumeAppend(playlist)) }) {
                Text(desktopText("spotifyAppendResume"))
            }
        }

        is SpotifyAppendPage.Looking -> {
            Text(desktopText("spotifyAppendLooking"))
        }

        is SpotifyAppendPage.Review -> {
            spotifyAppendReview(page)
            page.proposal?.let {
                Button(onClick = { component.dispatch(ApproveAppend) }) { Text(desktopText("spotifyAppendApprove")) }
            }
            OutlinedButton(onClick = { component.dispatch(EditAppend) }) { Text(desktopText("spotifyAppendEdit")) }
        }

        is SpotifyAppendPage.Writing -> {
            Text(desktopText("spotifyAppendWriting"))
        }

        is SpotifyAppendPage.Finished -> {
            spotifyAppendFinished(page, component)
        }
    }
}

@Composable
private fun spotifyAppendReview(page: SpotifyAppendPage.Review) {
    when (val result = page.result) {
        SpotifyAppendPreviewResult.NoAccess -> Text(desktopText("spotifyAppendNoAccess"))
        is SpotifyAppendPreviewResult.Show -> spotifyPreviewResult(result.preview)
    }
}

@Composable
private fun spotifyPreviewResult(preview: AppendPreview) {
    when (preview) {
        is AppendPreview.Proposed -> {
            val plan = preview.checkpoint
            Text(
                desktopText(
                    "spotifyAppendReview",
                    plan.additions.size,
                    plan.target.playlist,
                    preview.alreadyPresent,
                    preview.duplicateRows,
                ),
            )
            SelectionContainer { Text(plan.additions.joinToString("\n") { it.value }) }
        }

        is AppendPreview.Unchanged -> {
            Text(desktopText("spotifyAppendUnchanged", preview.alreadyPresent, preview.duplicateRows))
        }

        is AppendPreview.Blocked -> {
            Text(preview.cause.appendMessage())
        }

        AppendPreview.UnstablePlaylist -> {
            Text(desktopText("spotifyAppendUnstable"))
        }

        AppendPreview.WrongAccount -> {
            Text(desktopText("spotifyAppendWrongAccount"))
        }
    }
}

private fun AppendInputResult.message(): String =
    when (this) {
        AppendInputResult.InvalidPlaylist -> {
            desktopText("spotifyAppendInvalidId")
        }

        is AppendInputResult.InvalidTracks -> {
            desktopText("spotifyAppendInvalidRows", rows.take(SHOW_INVALID_ROWS).joinToString(", "), rows.size)
        }

        AppendInputResult.NothingToAppend -> {
            desktopText("spotifyAppendEmpty")
        }

        AppendInputResult.TooManyTracks -> {
            desktopText("spotifyAppendTooMany")
        }

        is AppendInputResult.Valid -> {
            error("Valid input is not an error")
        }
    }

private fun SpotifyAwardDraft.appendDraftLabel(): String =
    if (unresolved == 0) {
        desktopText("spotifyDraftLoad", additions.size)
    } else {
        desktopText("spotifyDraftLoadPartial", additions.size, unresolved)
    }
