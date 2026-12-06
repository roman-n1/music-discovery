package music.discovery.desktop

import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import music.discovery.provider.spotify.AuthorizationReturn
import music.discovery.provider.spotify.SpotifyLoopback
import music.discovery.provider.spotify.SpotifyProblem
import music.discovery.provider.spotify.SpotifyProfileWire
import music.discovery.provider.spotify.SpotifyReply
import music.discovery.provider.spotify.SpotifyTokenClient
import music.discovery.provider.spotify.SpotifyTokenResult
import music.discovery.provider.spotify.SpotifyWireClient
import music.discovery.provider.spotify.decodeSpotify
import java.awt.Desktop
import java.io.IOException
import java.net.URI
import java.time.Instant
import kotlin.time.Duration.Companion.minutes

private const val MAX_ACCESS_SECONDS = 86_400L
private const val MILLIS_PER_SECOND = 1_000L

internal sealed interface SpotifyAuthResult {
    data class Granted(
        val grant: SpotifyGrant,
    ) : SpotifyAuthResult

    data class Failed(
        val reason: SpotifyLinkStatus,
    ) : SpotifyAuthResult
}

internal interface SpotifyAuth {
    suspend fun connect(clientId: String): SpotifyAuthResult

    suspend fun refresh(grant: SpotifyGrant): SpotifyAuthResult

    suspend fun verify(grant: SpotifyGrant): SpotifyLinkStatus
}

internal fun interface SystemBrowser {
    suspend fun open(url: URI): Boolean
}

internal class DesktopSpotifyAuth(
    private val engine: HttpClientEngine,
    private val browser: SystemBrowser = SystemBrowser(::openBrowser),
    private val now: () -> Long = { Instant.now().toEpochMilli() },
) : SpotifyAuth {
    override suspend fun connect(clientId: String): SpotifyAuthResult =
        try {
            withContext(Dispatchers.IO) {
                SpotifyLoopback.open(clientId).use { flow ->
                    val request = flow.pkce
                    if (!browser.open(URI.create(request.authorizationUrl.toString()))) {
                        SpotifyAuthResult.Failed(SpotifyLinkStatus.BrowserUnavailable)
                    } else {
                        when (val callback = flow.await(3.minutes)) {
                            is AuthorizationReturn.Granted -> {
                                callback.code.use { code ->
                                    SpotifyTokenClient(engine).use { client ->
                                        client.exchange(request, code).outcome(clientId, now())
                                    }
                                }
                            }

                            AuthorizationReturn.Denied -> {
                                SpotifyAuthResult.Failed(SpotifyLinkStatus.AuthorizationDenied)
                            }

                            AuthorizationReturn.TimedOut -> {
                                SpotifyAuthResult.Failed(SpotifyLinkStatus.TimedOut)
                            }

                            else -> {
                                SpotifyAuthResult.Failed(SpotifyLinkStatus.Unavailable)
                            }
                        }
                    }
                }
            }
        } catch (_: IOException) {
            SpotifyAuthResult.Failed(SpotifyLinkStatus.Unavailable)
        }

    override suspend fun refresh(grant: SpotifyGrant): SpotifyAuthResult =
        SpotifyTokenClient(engine).use {
            it.refresh(grant.clientId, grant.tokens.refresh).outcome(grant.clientId, now())
        }

    override suspend fun verify(grant: SpotifyGrant): SpotifyLinkStatus =
        SpotifyWireClient(engine, grant.tokens.access).use { client ->
            when (val profile = client.account()) {
                is SpotifyReply.Body -> {
                    val account = profile.value.decodeSpotify<SpotifyProfileWire>()
                    when {
                        account?.accountId.isNullOrBlank() -> SpotifyLinkStatus.Unavailable
                        else -> SpotifyLinkStatus.Verified
                    }
                }

                is SpotifyReply.Denied -> {
                    profile.reason.toStatus()
                }

                SpotifyReply.Failed -> {
                    SpotifyLinkStatus.Unavailable
                }
            }
        }
}

private fun SpotifyTokenResult.outcome(
    clientId: String,
    now: Long,
): SpotifyAuthResult =
    when (this) {
        is SpotifyTokenResult.Granted -> {
            val expires = now + tokens.lifetimeSeconds.coerceAtMost(MAX_ACCESS_SECONDS) * MILLIS_PER_SECOND
            SpotifyAuthResult.Granted(SpotifyGrant(clientId, expires, tokens))
        }

        SpotifyTokenResult.Rejected -> {
            SpotifyAuthResult.Failed(SpotifyLinkStatus.AuthorizationDenied)
        }

        SpotifyTokenResult.InsufficientScope -> {
            SpotifyAuthResult.Failed(SpotifyLinkStatus.InsufficientScope)
        }

        SpotifyTokenResult.InvalidResponse, SpotifyTokenResult.Unavailable -> {
            SpotifyAuthResult.Failed(SpotifyLinkStatus.Unavailable)
        }
    }

private fun SpotifyProblem.toStatus(): SpotifyLinkStatus =
    when (this) {
        SpotifyProblem.AuthenticationRequired -> SpotifyLinkStatus.Expired
        SpotifyProblem.Forbidden -> SpotifyLinkStatus.InsufficientScope
        SpotifyProblem.QuotaExceeded -> SpotifyLinkStatus.Quota
        is SpotifyProblem.Throttled -> SpotifyLinkStatus.Limited
        else -> SpotifyLinkStatus.Unavailable
    }

internal fun openBrowser(url: URI): Boolean =
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(url)
            true
        } else {
            false
        }
    } catch (_: IOException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    }
