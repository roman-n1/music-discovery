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
    val from2To3 =
        object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `spotify_append_jobs` (
                      `id` TEXT NOT NULL PRIMARY KEY,
                      `account` TEXT NOT NULL,
                      `playlist` TEXT NOT NULL,
                      `revision` INTEGER NOT NULL,
                      `payload` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS `index_spotify_append_jobs_account_playlist`
                    ON `spotify_append_jobs` (`account`, `playlist`)
                    """.trimIndent(),
                )
            }
        }

    val from3To4 =
        object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `award_run_input` (
                      `id` INTEGER NOT NULL PRIMARY KEY,
                      `payload` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

    val from4To5 =
        object : Migration(4, 5) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `spotify_create_jobs` (
                      `account` TEXT NOT NULL,
                      `name` TEXT NOT NULL,
                      `state` TEXT NOT NULL,
                      `evidence` TEXT,
                      PRIMARY KEY (`account`, `name`)
                    )
                    """.trimIndent(),
                )
            }
        }
}
