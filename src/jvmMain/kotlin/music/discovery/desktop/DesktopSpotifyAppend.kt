package music.discovery.desktop

import androidx.sqlite.SQLiteException
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import music.discovery.credential.CredentialMaterial
import music.discovery.persistence.RoomLibraryStore
import music.discovery.persistence.openLibrary
import music.discovery.provider.spotify.AppendInput
import music.discovery.provider.spotify.AppendPreview
import music.discovery.provider.spotify.PlaylistTarget
import music.discovery.provider.spotify.SpotifyAccountRead
import music.discovery.provider.spotify.SpotifyAppendCoordinator
import music.discovery.provider.spotify.SpotifyExportStatus
import music.discovery.provider.spotify.SpotifyHttpTransport
import music.discovery.provider.spotify.previewAppend
import java.io.IOException
import java.nio.file.Path

internal enum class SpotifyTokenUse { Active, ExplicitRefresh }

internal interface SpotifyTokenAccess {
    suspend fun <T> useToken(
        unavailable: T,
        mode: SpotifyTokenUse = SpotifyTokenUse.Active,
        operation: suspend (CredentialMaterial) -> T,
    ): T
}

internal sealed interface SpotifyAppendPreviewResult {
    data class Show(
        val preview: AppendPreview,
    ) : SpotifyAppendPreviewResult

    data object NoAccess : SpotifyAppendPreviewResult
}

internal sealed interface SpotifyAppendResult {
    data class Show(
        val status: SpotifyExportStatus,
        val target: PlaylistTarget? = null,
    ) : SpotifyAppendResult

    data object NoAccess : SpotifyAppendResult

    data object AccountChanged : SpotifyAppendResult
}

internal interface SpotifyAppendActions {
    suspend fun preview(input: AppendInput): SpotifyAppendPreviewResult

    suspend fun approve(approved: AppendPreview.Proposed): SpotifyAppendResult

    suspend fun resume(playlistId: String): SpotifyAppendResult

    suspend fun refreshAndResume(expected: PlaylistTarget): SpotifyAppendResult
}

internal class DesktopSpotifyAppend(
    private val path: Path,
    private val access: SpotifyTokenAccess,
    private val engine: HttpClientEngine,
) : SpotifyAppendActions {
    override suspend fun preview(input: AppendInput): SpotifyAppendPreviewResult =
        access.useToken<SpotifyAppendPreviewResult>(SpotifyAppendPreviewResult.NoAccess) { token ->
            SpotifyHttpTransport(engine, token, privateOnly = true).use { transport ->
                val result =
                    when (val account = transport.currentAccount()) {
                        is SpotifyAccountRead.Found -> {
                            val target = PlaylistTarget(account.accountId, input.playlistId)
                            previewAppend(input, transport.read(target))
                        }

                        is SpotifyAccountRead.Blocked -> {
                            AppendPreview.Blocked(account.reason)
                        }

                        SpotifyAccountRead.Invalid -> {
                            AppendPreview.UnstablePlaylist
                        }
                    }
                SpotifyAppendPreviewResult.Show(result)
            }
        }

    override suspend fun approve(approved: AppendPreview.Proposed): SpotifyAppendResult =
        withWorker { transport, worker ->
            val account = transport.currentAccount()
            val target = approved.checkpoint.target
            when (account) {
                is SpotifyAccountRead.Found -> {
                    if (account.accountId == target.account) {
                        SpotifyAppendResult.Show(worker.approveAndRun(approved), target)
                    } else {
                        SpotifyAppendResult.AccountChanged
                    }
                }

                else -> {
                    SpotifyAppendResult.NoAccess
                }
            }
        }

    override suspend fun resume(playlistId: String): SpotifyAppendResult =
        withWorker { transport, worker ->
            when (val account = transport.currentAccount()) {
                is SpotifyAccountRead.Found -> {
                    val target = PlaylistTarget(account.accountId, playlistId)
                    SpotifyAppendResult.Show(worker.resume(target), target)
                }

                else -> {
                    SpotifyAppendResult.NoAccess
                }
            }
        }

    override suspend fun refreshAndResume(expected: PlaylistTarget): SpotifyAppendResult =
        withWorker(SpotifyTokenUse.ExplicitRefresh) { transport, worker ->
            when (val account = transport.currentAccount()) {
                is SpotifyAccountRead.Found -> {
                    if (account.accountId == expected.account) {
                        SpotifyAppendResult.Show(worker.resumeAfterRefresh(expected), expected)
                    } else {
                        SpotifyAppendResult.AccountChanged
                    }
                }

                else -> {
                    SpotifyAppendResult.NoAccess
                }
            }
        }

    private suspend fun withWorker(
        mode: SpotifyTokenUse = SpotifyTokenUse.Active,
        job: suspend (SpotifyHttpTransport, SpotifyAppendCoordinator) -> SpotifyAppendResult,
    ): SpotifyAppendResult =
        access.useToken<SpotifyAppendResult>(SpotifyAppendResult.NoAccess, mode) { token ->
            SpotifyHttpTransport(engine, token, privateOnly = true).use { transport ->
                withLibrary {
                    val coordinator = SpotifyAppendCoordinator(it.appendJobs, it.appendGuard, transport)
                    job(transport, coordinator)
                }
            }
        }

    private suspend fun withLibrary(work: suspend (RoomLibraryStore) -> SpotifyAppendResult): SpotifyAppendResult =
        withContext(Dispatchers.IO) {
            try {
                openLibrary(path).use { work(it) }
            } catch (_: IOException) {
                SpotifyAppendResult.Show(SpotifyExportStatus.Unavailable)
            } catch (_: SQLiteException) {
                SpotifyAppendResult.Show(SpotifyExportStatus.Unavailable)
            }
        }
}
