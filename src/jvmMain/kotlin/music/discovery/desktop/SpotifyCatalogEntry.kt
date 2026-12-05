package music.discovery.desktop

import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import music.discovery.provider.recordingMbidOrNull
import music.discovery.provider.spotify.ExactIsrc

@Composable
internal fun spotifyCatalogEntry(
    page: SpotifyCatalogPage.Entry,
    component: SpotifyCatalogComponent,
    draft: SpotifyAwardDraft?,
) {
    var isrc by remember { mutableStateOf("") }
    var mbid by remember { mutableStateOf("") }
    page.problem?.let { Text(it.message()) }
    draft?.let { spotifyDraftChoices(it, component) }
    OutlinedTextField(
        isrc,
        { isrc = it },
        label = { Text(desktopText("spotifyCatalogIsrc")) },
        singleLine = true,
    )
    Button(onClick = { component.dispatch(SearchSpotify(ExactIsrc.parse(isrc))) }) {
        Text(desktopText("spotifyCatalogSearch"))
    }
    Text(desktopText("spotifyCatalogMbidConsent"))
    OutlinedTextField(
        mbid,
        { mbid = it },
        label = { Text(desktopText("spotifyCatalogMbid")) },
        singleLine = true,
    )
    OutlinedButton(onClick = { component.dispatch(LookupRecordingCodes(recordingMbidOrNull(mbid))) }) {
        Text(desktopText("spotifyCatalogReadCodes"))
    }
}

@Composable
private fun spotifyDraftChoices(
    draft: SpotifyAwardDraft,
    component: SpotifyCatalogComponent,
) {
    Text(desktopText("spotifyDraftStatus", draft.title, draft.additions.size, draft.tracks.size))
    draft.tracks.forEach { row ->
        Text(desktopText("spotifyDraftTrack", row.title, row.artists))
        val choice = row.lookup()
        when {
            row.hasChosen() -> Text(desktopText("spotifyDraftAlready"))
            else -> draftLookupButton(choice, component)
        }
    }
}

@Composable
private fun draftLookupButton(
    request: LookupDraftRecording?,
    component: SpotifyCatalogComponent,
) {
    request?.let {
        OutlinedButton(onClick = { component.dispatch(it) }) { Text(desktopText("spotifyCatalogReadCodes")) }
    } ?: Text(desktopText("spotifyDraftNoId"))
}

private fun DraftRecording.lookup(): LookupDraftRecording? = mbid?.let { LookupDraftRecording(ref, it) }

private fun DraftRecording.hasChosen(): Boolean = chosen != null

private fun CatalogInputProblem.message(): String =
    when (this) {
        CatalogInputProblem.Isrc -> desktopText("spotifyCatalogInvalid")
        CatalogInputProblem.MusicBrainzId -> desktopText("spotifyCatalogMbidInvalid")
    }
