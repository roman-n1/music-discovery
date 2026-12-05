package music.discovery.persistence

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

internal object LibraryMigrations {
    val from1To2 =
        object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `optional_connections` (
                      `provider` TEXT NOT NULL PRIMARY KEY,
                      `reference` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS `index_optional_connections_reference`
                    ON `optional_connections` (`reference`)
                    """.trimIndent(),
                )
            }
        }
}
