package music.discovery.desktop

import androidx.sqlite.SQLiteException
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import music.discovery.persistence.openLastFmTransfer
import music.discovery.provider.lastfmimport.LastFmTransferApi
import music.discovery.provider.lastfmimport.SpotifyArchiveDraft
import music.discovery.provider.lastfmimport.TransferError
import music.discovery.provider.lastfmimport.TransferPlan
import music.discovery.provider.lastfmimport.TransferReply
import music.discovery.provider.lastfmimport.TransferReview
import music.discovery.provider.lastfmimport.TransferRun
import music.discovery.provider.lastfmimport.TransferRunner
import music.discovery.provider.lastfmimport.TransferWrite
import music.discovery.provider.lastfmimport.reviewTransfer
import java.awt.Component
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal sealed interface TransferResult {
    data class Status(
        val label: String,
    ) : TransferResult

    data class Authorized(
        val account: String,
    ) : TransferResult

    data object Pending : TransferResult

    data class Review(
        val account: String,
        val value: TransferReview,
    ) : TransferResult

    data class Completed(
        val run: TransferRun,
    ) : TransferResult
}

internal enum class TransferAction : actron.core.Action { Connect, Finish, Forget, Preview }

internal interface LastFmTransferActions {
    suspend fun perform(action: TransferAction): TransferResult

    suspend fun approve(review: TransferResult.Review): TransferResult
}

internal class DesktopLastFmTransfer(
    private val owner: Component,
    private val engine: HttpClientEngine,
    private val access: LastFmTransferAccess,
    private val storage: KeyStorage,
    private val journal: Path,
) : LastFmTransferActions,
    AutoCloseable {
    private val operations = Mutex()
    private var pending: AwaitingAccess? = null

    override suspend fun perform(action: TransferAction): TransferResult =
        operations.withLock {
            when (action) {
                TransferAction.Connect -> connect()
                TransferAction.Finish -> finish()
                TransferAction.Forget -> forget()
                TransferAction.Preview -> preview()
            }
        }

    private suspend fun connect(): TransferResult {
        val setup = promptTransferAccess(owner, storage) ?: return status("lfTransferNoChange")
        pending = null
        return LastFmTransferApi(engine, setup.key).use { api ->
            when (val reply = api.token()) {
                is TransferReply.Failed -> {
                    reply.error.toStatus()
                }

                is TransferReply.Ready -> {
                    withContext(Dispatchers.IO) {
                        if (openBrowser(api.approvalUrl(reply.value))) {
                            pending = AwaitingAccess(setup, reply.value)
                            TransferResult.Pending
                        } else {
                            status("lfTransferBrowser")
                        }
                    }
                }
            }
        }
    }

    private suspend fun finish(): TransferResult {
        val awaiting = pending ?: return status("lfTransferNoAccess")
        return LastFmTransferApi(engine, awaiting.setup.key).use { api ->
            when (val reply = api.session(awaiting.token)) {
                is TransferReply.Failed -> {
                    reply.error.toStatus()
                }

                is TransferReply.Ready -> {
                    val grant = TransferGrant(awaiting.setup.key, reply.value)
                    pending = null
                    if (access.save(grant, awaiting.setup.storage)) {
                        TransferResult.Authorized(reply.value.account)
                    } else {
                        status("lfTransferStorage")
                    }
                }
            }
        }
    }

    private suspend fun forget(): TransferResult {
        pending = null
        return status(if (access.forget()) "lfTransferForgot" else "lfTransferStorage")
    }

    private suspend fun preview(): TransferResult {
        val grant = access.restore() ?: return status("lfTransferNoAccess")
        val selected = withContext(Dispatchers.Swing) { chooseTransferFiles(owner) }
        return if (selected.isEmpty()) status("lfTransferNoChange") else prepareReview(grant, selected)
    }

    private suspend fun prepareReview(
        grant: TransferGrant,
        selected: List<Path>,
    ): TransferResult =
        withContext(Dispatchers.IO) {
            try {
                val plan = readTransferFiles(selected)
                LastFmTransferApi(engine, grant.key).use { api ->
                    when (val checked = checkDestination(api, grant.session.account, plan)) {
                        is TransferReply.Failed -> checked.error.toStatus()
                        is TransferReply.Ready -> TransferResult.Review(grant.session.account, checked.value)
                    }
                }
            } catch (_: IOException) {
                status("lfTransferInvalid")
            } catch (_: IllegalArgumentException) {
                status("lfTransferInvalid")
            }
        }

    override suspend fun approve(review: TransferResult.Review): TransferResult =
        operations.withLock {
            val grant = access.restore()
            if (grant == null || grant.session.account != review.account) {
                status("lfTransferNoAccess")
            } else {
                deliver(grant, review.value.plan)
            }
        }

    private suspend fun deliver(
        grant: TransferGrant,
        plan: TransferPlan,
    ): TransferResult =
        withContext(Dispatchers.IO) {
            try {
                LastFmTransferApi(engine, grant.key).use { api ->
                    when (val refreshed = checkDestination(api, grant.session.account, plan)) {
                        is TransferReply.Failed -> refreshed.error.toStatus()
                        is TransferReply.Ready -> execute(api, grant, refreshed.value)
                    }
                }
            } catch (_: IOException) {
                status("lfTransferStorage")
            } catch (_: SQLiteException) {
                status("lfTransferStorage")
            }
        }

    private suspend fun execute(
        api: LastFmTransferApi,
        grant: TransferGrant,
        data: TransferReview,
    ): TransferResult =
        openLastFmTransfer(journal).use { store ->
            val runner = TransferRunner(store.journal, Instant::now) { delay(PACE_MILLIS) }
            val run =
                runner.execute(grant.session.account, data) { item ->
                    when (item) {
                        is TransferWrite.Like -> api.love(grant.session, item.track)
                        is TransferWrite.Play -> api.scrobble(grant.session, item.play)
                    }
                }
            TransferResult.Completed(run)
        }

    override fun close() {
        pending = null
        access.close()
    }
}

private class AwaitingAccess(
    val setup: TransferSetup,
    val token: String,
)

private suspend fun checkDestination(
    api: LastFmTransferApi,
    account: String,
    plan: TransferPlan,
) = reviewTransfer(plan, Instant.now()) { from, through, page ->
    if (page > 1) delay(PACE_MILLIS)
    api.recent(account, from, through, page)
}

private fun chooseTransferFiles(owner: Component): List<Path> =
    JFileChooser()
        .apply {
            dialogTitle = desktopText("lfTransferChoose")
            isMultiSelectionEnabled = true
            fileFilter = FileNameExtensionFilter("JSON", "json")
        }.let { chooser ->
            if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
                chooser.selectedFiles.map { it.toPath() }
            } else {
                emptyList()
            }
        }

private fun readTransferFiles(paths: List<Path>): TransferPlan {
    require(paths.size in 1..MAX_FILES && paths.size == paths.distinct().size)
    val draft = SpotifyArchiveDraft()
    for (path in paths) {
        val text =
            Files.newInputStream(path).use {
                val bytes = it.readNBytes(MAX_BYTES + 1)
                require(bytes.size <= MAX_BYTES)
                bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
            }
        if (path.fileName.toString().equals("YourLibrary.json", ignoreCase = true)) {
            draft.addLibrary(text)
        } else {
            draft.addHistory(text)
        }
    }
    return draft.preview(Instant.now())
}

private fun status(label: String): TransferResult.Status = TransferResult.Status(label)

internal fun TransferError.toStatus(): TransferResult.Status =
    status(
        when (this) {
            TransferError.Pro -> "lfTransferPro"
            TransferError.SignIn -> "lfTransferNoAccess"
            TransferError.Pending -> "lfTransferPending"
            TransferError.Limited -> "lfTransferLimited"
            TransferError.Rejected -> "lfTransferRejected"
            TransferError.Unknown -> "lfTransferUnknown"
        },
    )

private const val PACE_MILLIS = 1_000L
private const val MAX_FILES = 16
private const val MAX_BYTES = 24 * 1024 * 1024
