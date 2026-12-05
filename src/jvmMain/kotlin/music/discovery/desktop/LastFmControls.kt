package music.discovery.desktop

internal data class LastFmControls(
    val message: String,
    val buttons: List<LastFmControl>,
)

internal data class LastFmControl(
    val label: String,
    val operation: LastFmOperation,
)

internal fun IntegrationPhase.controls(storage: KeyStorage): LastFmControls =
    when (this) {
        is IntegrationPhase.Working -> LastFmControls(desktopText("lastFmWorking"), emptyList())
        is IntegrationPhase.Ready -> LastFmControls(desktopText(status.textKey), availableControls(storage))
    }

private fun availableControls(storage: KeyStorage): List<LastFmControl> {
    val remember =
        when (storage) {
            KeyStorage.MacKeychain -> listOf(control("lastFmRemember", LastFmOperation.Remember))
            KeyStorage.SessionOnly -> emptyList()
        }
    return remember +
        listOf(
            control("lastFmSession", LastFmOperation.SessionOnly),
            control("lastFmTest", LastFmOperation.Test),
            control("lastFmDisconnect", LastFmOperation.Disconnect),
        )
}

private fun control(
    key: String,
    operation: LastFmOperation,
): LastFmControl = LastFmControl(desktopText(key), operation)

private val LastFmStatus.textKey: String
    get() =
        when (this) {
            LastFmStatus.NotConfigured, LastFmStatus.Unchanged -> "lastFmNotConfigured"
            LastFmStatus.Stored -> "lastFmStored"
            LastFmStatus.SessionOnly -> "lastFmSessionActive"
            LastFmStatus.KeychainLocked -> "lastFmLocked"
            LastFmStatus.Unavailable -> "lastFmVaultUnavailable"
            LastFmStatus.Verified -> "lastFmVerified"
            LastFmStatus.Rejected -> "lastFmRejected"
            LastFmStatus.TestFailed -> "lastFmTestFailed"
            LastFmStatus.InvalidInput -> "lastFmInvalidInput"
            LastFmStatus.Disconnected -> "lastFmDisconnected"
        }
