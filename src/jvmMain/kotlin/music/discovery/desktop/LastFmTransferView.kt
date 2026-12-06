package music.discovery.desktop

import actron.compose.collectAsUiState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import music.discovery.provider.lastfmimport.TransferRun
import music.discovery.provider.lastfmimport.TransferTotals

@Composable
internal fun lastFmTransferView(component: LastFmTransferComponent) {
    val state by component.state.collectAsUiState()
    Text(desktopText("lfTransferIntro"))
    when (val page = state.context) {
        is TransferScreen.Entry -> transferEntry(page.result, component)
        is TransferScreen.Working -> Text(desktopText("lfTransferWorking"))
    }
}

@Composable
private fun transferEntry(
    result: TransferResult,
    component: LastFmTransferComponent,
) {
    when (result) {
        is TransferResult.Review -> {
            key(result) { remapReview(result, component) }
        }

        is TransferResult.Completed -> {
            when (val run = result.run) {
                is TransferRun.Complete -> {
                    Text(run.totals.summary())
                }

                is TransferRun.Interrupted -> {
                    Text(run.totals.summary())
                    Text(desktopText(run.error.toStatus().label))
                }
            }
            transferButtons(component)
        }

        else -> {
            Text(transferStatus(result))
            if (result.canCompleteLogin()) {
                Button(onClick = { component.dispatch(TransferAction.Finish) }) {
                    Text(desktopText("lfTransferFinish"))
                }
            }
            transferButtons(component)
        }
    }
}

@Composable
private fun transferButtons(component: LastFmTransferComponent) {
    OutlinedButton(onClick = { component.dispatch(TransferAction.Connect) }) { Text(desktopText("lfTransferConnect")) }
    OutlinedButton(onClick = { component.dispatch(TransferAction.Forget) }) { Text(desktopText("lfTransferForget")) }
    Button(onClick = { component.dispatch(TransferAction.Preview) }) { Text(desktopText("lfTransferChoose")) }
}

@Composable
private fun remapReview(
    result: TransferResult.Review,
    component: LastFmTransferComponent,
) {
    val plan = result.value.plan
    var page by remember { mutableIntStateOf(0) }
    Text(desktopText("lfTransferAccount", result.account))
    Text(desktopText("lfTransferCounts", plan.likes.size, plan.plays.size, plan.excluded, result.value.present))
    SelectionContainer { Text(result.detailPage(page)) }
    if (hasEarlier(page)) {
        OutlinedButton(onClick = { page-- }) { Text(desktopText("lfTransferPrevious")) }
    }
    if (result.hasLater(page)) {
        OutlinedButton(onClick = { page++ }) { Text(desktopText("lfTransferNext")) }
    }
    if (result.readyToSend()) {
        Button(onClick = { component.dispatch(TransferConfirm) }) { Text(desktopText("lfTransferApprove")) }
    }
    OutlinedButton(onClick = { component.dispatch(TransferCancelReview) }) { Text(desktopText("lfTransferBack")) }
}

private fun TransferResult.Review.detailPage(page: Int): String {
    val plan = value.plan
    val likes = plan.likes.asSequence().map { desktopText("lfTransferLike", it.artist, it.title) }
    val plays =
        plan.plays.asSequence().map {
            desktopText("lfTransferPlay", it.track.artist, it.track.title, it.start.toString())
        }
    return (likes + plays).drop(page * REVIEW_PAGE_SIZE).take(REVIEW_PAGE_SIZE).joinToString("\n")
}

private fun hasEarlier(page: Int): Boolean = page > 0

private fun TransferResult.Review.hasLater(page: Int): Boolean = (page + 1) * REVIEW_PAGE_SIZE < value.plan.count

private fun TransferResult.canCompleteLogin(): Boolean =
    this == TransferResult.Pending || this == TransferResult.Status("lfTransferPending")

private fun transferStatus(result: TransferResult): String =
    when (result) {
        is TransferResult.Authorized -> desktopText("lfTransferAccount", result.account)
        is TransferResult.Status -> desktopText(result.label)
        TransferResult.Pending -> desktopText("lfTransferPending")
        else -> ""
    }

private fun TransferTotals.summary(): String = desktopText("lfTransferSummary", written, already, uncertain, skipped)

private const val REVIEW_PAGE_SIZE = 20
