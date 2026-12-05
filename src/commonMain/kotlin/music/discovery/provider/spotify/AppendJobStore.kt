package music.discovery.provider.spotify

import kotlin.jvm.JvmInline

@JvmInline
internal value class AppendJobId(
    val value: String,
) {
    init {
        require(value.isNotBlank())
    }
}

internal data class AppendJob(
    val id: AppendJobId,
    val revision: Long,
    val checkpoint: AppendCheckpoint,
) {
    init {
        require(revision >= 0)
    }
}

internal sealed interface AppendJobRead {
    data class Found(
        val job: AppendJob,
    ) : AppendJobRead

    data object Missing : AppendJobRead

    data object Invalid : AppendJobRead
}

/** One job per destination. Compare-and-set is the only authority to execute a planned POST. */
internal interface AppendJobStore {
    suspend fun insert(
        id: AppendJobId,
        checkpoint: AppendCheckpoint,
    ): Boolean

    suspend fun get(id: AppendJobId): AppendJobRead

    suspend fun advance(
        from: AppendJob,
        to: AppendCheckpoint,
    ): Boolean
}
