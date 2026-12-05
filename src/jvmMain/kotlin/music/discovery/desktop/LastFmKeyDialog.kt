package music.discovery.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import music.discovery.credential.CredentialMaterial
import java.awt.Component
import javax.swing.JOptionPane
import javax.swing.JPasswordField

private const val MAX_KEY_LENGTH = 128
private const val KEY_FIELD_COLUMNS = 32
private const val MAX_ASCII = 127

internal class LastFmKeyDialog(
    private val owner: Component,
) : LastFmCredentialPrompt {
    override suspend fun withKey(use: suspend (CredentialMaterial) -> LastFmStatus): LastFmStatus =
        withContext(Dispatchers.Swing) {
            val field = JPasswordField(KEY_FIELD_COLUMNS)
            val choice =
                JOptionPane.showConfirmDialog(
                    owner,
                    arrayOf(desktopText("lastFmKeyHelp"), field),
                    desktopText("lastFmKeyTitle"),
                    JOptionPane.OK_CANCEL_OPTION,
                )
            val chars = field.password
            try {
                if (choice != JOptionPane.OK_OPTION) return@withContext LastFmStatus.Unchanged
                if (chars.isEmpty() || chars.size > MAX_KEY_LENGTH || chars.any { !it.isAsciiLetterOrDigit() }) {
                    return@withContext LastFmStatus.InvalidInput
                }
                val bytes = ByteArray(chars.size) { chars[it].code.toByte() }
                try {
                    CredentialMaterial(bytes).use { use(it) }
                } finally {
                    bytes.fill(0)
                }
            } finally {
                chars.fill('\u0000')
                field.text = ""
            }
        }
}

private fun Char.isAsciiLetterOrDigit(): Boolean = code <= MAX_ASCII && isLetterOrDigit()
