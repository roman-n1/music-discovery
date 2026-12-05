package music.discovery.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import music.discovery.provider.spotify.isSpotifyClientId
import java.awt.Component
import javax.swing.JOptionPane

internal class SpotifyClientIdDialog(
    private val owner: Component,
) : SpotifyClientPrompt {
    override suspend fun choose(): SpotifyClientChoice =
        withContext(Dispatchers.Swing) {
            val chosen =
                JOptionPane
                    .showInputDialog(
                        owner,
                        desktopText("spotifyClientHelp"),
                        desktopText("spotifyClientTitle"),
                        JOptionPane.QUESTION_MESSAGE,
                    )?.trim()
            when {
                chosen == null -> SpotifyClientChoice.Cancelled
                !isSpotifyClientId(chosen) -> SpotifyClientChoice.Invalid
                else -> SpotifyClientChoice.Entered(chosen)
            }
        }
}
