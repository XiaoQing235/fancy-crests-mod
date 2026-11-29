package dev.fancycrests.core.storage

import dev.fancycrests.core.TestFixtures
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.junit.jupiter.api.io.TempDir

class SqliteStorageSchemaGuardTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `old databases with existing data are rejected without modifying their bytes`() {
        for (version in listOf(0, 1)) {
            val path = directory.resolve("schema-$version.db")
            DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE TABLE ownership(uuid TEXT, titleId TEXT, source TEXT, grantedAt INTEGER)")
                    statement.execute("INSERT INTO ownership VALUES ('test', 'vip', 'local', 1)")
                    statement.execute("PRAGMA user_version = $version")
                }
            }
            assertRefused(path, "unsupported database schema version $version")
        }
    }

    @Test
    fun `incomplete current schema is rejected without creating missing tables`() {
        val path = directory.resolve("incomplete.db")
        SqliteStorage(path, TestFixtures.directExecutor).let { storage ->
            try {
                storage.start()
            } finally {
                storage.stop()
            }
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { it.execute("DROP TABLE ownership") }
        }
        assertRefused(path, "required table 'ownership' is missing")
    }

    private fun assertRefused(path: Path, reason: String) {
        val before = Files.readAllBytes(path)
        val storage = SqliteStorage(path, TestFixtures.directExecutor)
        try {
            assertContains(assertFailsWith<StorageSchemaException> { storage.start() }.message.orEmpty(), reason)
            assertFalse(storage.usable)
        } finally {
            storage.stop()
        }
        assertContentEquals(before, Files.readAllBytes(path))
    }
}
