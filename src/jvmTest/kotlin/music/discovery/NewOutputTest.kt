package music.discovery

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NewOutputTest {
    @Test
    fun competingWriterKeepsItsFileAndNoTemporaryFileRemains() {
        val directory = createTempDirectory()
        val target = directory.resolve("report.zip")
        try {
            assertFailsWith<FileAlreadyExistsException> {
                atomicWrite(target, OutputCollision.Reject) { temp ->
                    Files.writeString(temp, "finished export")
                    Files.writeString(target, "competing writer")
                }
            }
            assertEquals("competing writer", Files.readString(target))
            assertEquals(listOf(target), Files.list(directory).use { it.toList() })
        } finally {
            Files.deleteIfExists(target)
            Files.delete(directory)
        }
    }
}
