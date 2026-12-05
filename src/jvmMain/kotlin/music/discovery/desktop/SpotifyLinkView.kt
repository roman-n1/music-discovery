package music.discovery.desktop

import actron.core.Action

internal data class SpotifyLinkView(
    val text: String,
    val controls: List<SpotifyControl>,
)

internal data class SpotifyControl(
    val label: String,
    val action: Action,
)

internal fun SpotifyPhase.view(storage: KeyStorage): SpotifyLinkView =
    when (this) {
        is SpotifyPhase.Running -> {
            val controls = if (operation.canCancel()) listOf(control("spotifyCancel", SpotifyCancel)) else emptyList()
            SpotifyLinkView(desktopText("spotifyWorking"), controls)
        }

        is SpotifyPhase.Ready -> {
            SpotifyLinkView(desktopText(status.labelKey), options(storage))
        }
    }

internal fun SpotifyLinkOperation.canCancel(): Boolean =
    when (this) {
        SpotifyLinkOperation.Remember, SpotifyLinkOperation.Session -> true
        else -> false
    }

private fun options(storage: KeyStorage): List<SpotifyControl> =
    buildList {
        when (storage) {
            KeyStorage.MacKeychain -> add(control("spotifyRemember", SpotifyLinkOperation.Remember))
            KeyStorage.SessionOnly -> Unit
        }
        add(control("spotifySession", SpotifyLinkOperation.Session))
        add(control("spotifyTest", SpotifyLinkOperation.Test))
        add(control("spotifyDisconnect", SpotifyLinkOperation.Disconnect))
    }

private fun control(
    key: String,
    action: Action,
): SpotifyControl = SpotifyControl(desktopText(key), action)
