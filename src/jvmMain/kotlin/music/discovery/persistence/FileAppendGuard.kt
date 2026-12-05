package music.discovery.persistence

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import music.discovery.provider.spotify.AppendGuard
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap

/**
 * The lock file stays on disk. Never unlink it, or another process could lock a different inode.
 * Use a process mutex as well: closing a second descriptor can interfere with a POSIX file lock.
 */
internal class FileAppendGuard(
    private val database: Path,
) : AppendGuard {
    override suspend fun <T> exclusively(
        unavailable: T,
        busy: T,
        work: suspend () -> T,
    ): T =
        withContext(Dispatchers.IO) {
            val key = canonicalLockPath(database) ?: return@withContext unavailable
            val mutex = localLocks.computeIfAbsent(key) { Mutex() }
            if (!mutex.tryLock()) return@withContext busy
            try {
                underFileLock(key, unavailable, busy, work)
            } finally {
                mutex.unlock()
            }
        }
}

private val localLocks = ConcurrentHashMap<Path, Mutex>()

private suspend fun <T> underFileLock(
    path: Path,
    unavailable: T,
    busy: T,
    work: suspend () -> T,
): T {
    val file = openLock(path) ?: return unavailable
    return file.use {
        when (val result = file.acquire()) {
            FileLockResult.Busy -> busy
            FileLockResult.Unavailable -> unavailable
            is FileLockResult.Held -> result.lock.use { work() }
        }
    }
}

private fun canonicalLockPath(database: Path): Path? =
    try {
        val absolute = database.toAbsolutePath()
        val parent = absolute.parent.toRealPath()
        val canonical = absolute.toRealPath()
        if (canonical.parent == parent) parent.resolve("${canonical.fileName}.append-lock") else null
    } catch (_: IOException) {
        null
    }

private fun openLock(path: Path): FileChannel? =
    try {
        FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
    } catch (_: IOException) {
        null
    }

private sealed interface FileLockResult {
    data class Held(
        val lock: FileLock,
    ) : FileLockResult

    data object Busy : FileLockResult

    data object Unavailable : FileLockResult
}

private fun FileChannel.acquire(): FileLockResult =
    try {
        tryLock()?.let(FileLockResult::Held) ?: FileLockResult.Busy
    } catch (_: OverlappingFileLockException) {
        FileLockResult.Busy
    } catch (_: IOException) {
        FileLockResult.Unavailable
    }
