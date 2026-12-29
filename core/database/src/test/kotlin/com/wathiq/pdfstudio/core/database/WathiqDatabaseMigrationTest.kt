package com.wathiq.pdfstudio.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

class WathiqDatabaseMigrationTest {

    @Test
    fun `migrate 1 to 2 preserves existing data and creates authorized_folders table`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            // 1. Create exact v1 schema
            connection.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS recent_documents (
                        uri TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        pageCount INTEGER NOT NULL,
                        lastOpenedAtEpochMs INTEGER NOT NULL,
                        isFavorite INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS operation_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        operationType TEXT NOT NULL,
                        sourceUri TEXT NOT NULL,
                        outputUri TEXT,
                        status TEXT NOT NULL,
                        createdAtEpochMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                // 2. Insert v1 test data (including Arabic name & favorite flag)
                stmt.execute(
                    """
                    INSERT INTO recent_documents (uri, displayName, sizeBytes, pageCount, lastOpenedAtEpochMs, isFavorite)
                    VALUES ('content://provider/docs/contract_ar.pdf', 'عقد_عمل.pdf', 204800, 14, 1700000005000, 1)
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    INSERT INTO operation_history (operationType, sourceUri, outputUri, status, createdAtEpochMs)
                    VALUES ('MERGE', 'content://provider/docs/contract_ar.pdf', 'content://provider/docs/merged.pdf', 'SUCCESS', 1700000006000)
                    """.trimIndent()
                )
            }

            // 3. Execute actual MIGRATION_1_2 against the SQLite connection
            val supportDb = jdbcSupportSqliteDatabase(connection)
            WathiqDatabase.MIGRATION_1_2.migrate(supportDb)

            // 4. Verify old recent_documents data is preserved & new columns have expected defaults
            connection.createStatement().use { stmt ->
                stmt.executeQuery(
                    """
                    SELECT uri, displayName, sizeBytes, pageCount, lastOpenedAtEpochMs, isFavorite,
                           id, mimeType, addedAtEpochMs, lastModifiedEpochMs, isAvailable, sourceType, sourceFolderUri
                    FROM recent_documents
                    WHERE uri = 'content://provider/docs/contract_ar.pdf'
                    """.trimIndent()
                ).use { rs ->
                    assertTrue("Existing document row should be preserved after migration", rs.next())
                    assertEquals("عقد_عمل.pdf", rs.getString("displayName"))
                    assertEquals(204800L, rs.getLong("sizeBytes"))
                    assertEquals(14, rs.getInt("pageCount"))
                    assertEquals(1700000005000L, rs.getLong("lastOpenedAtEpochMs"))
                    assertEquals(1, rs.getInt("isFavorite"))
                    assertEquals("", rs.getString("id"))
                    assertEquals("application/pdf", rs.getString("mimeType"))
                    assertEquals(0L, rs.getLong("addedAtEpochMs"))
                    assertEquals(0L, rs.getLong("lastModifiedEpochMs"))
                    assertEquals(1, rs.getInt("isAvailable"))
                    assertEquals("SINGLE_FILE", rs.getString("sourceType"))
                    assertNull(rs.getString("sourceFolderUri"))
                }
            }

            // 5. Verify operation_history data is preserved
            connection.createStatement().use { stmt ->
                stmt.executeQuery("SELECT operationType, sourceUri, outputUri, status, createdAtEpochMs FROM operation_history")
                    .use { rs ->
                        assertTrue("Operation history row should be preserved after migration", rs.next())
                        assertEquals("MERGE", rs.getString("operationType"))
                        assertEquals("content://provider/docs/contract_ar.pdf", rs.getString("sourceUri"))
                        assertEquals("content://provider/docs/merged.pdf", rs.getString("outputUri"))
                        assertEquals("SUCCESS", rs.getString("status"))
                        assertEquals(1700000006000L, rs.getLong("createdAtEpochMs"))
                    }
            }

            // 6. Verify authorized_folders table & all required columns exist and accept inserts
            val folderColumns = linkedMapOf<String, Pair<String, Boolean>>()
            connection.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info(authorized_folders)").use { rs ->
                    while (rs.next()) {
                        val name = rs.getString("name")
                        val type = rs.getString("type")
                        val notNull = rs.getInt("notnull") == 1
                        folderColumns[name] = type to notNull
                    }
                }
            }
            assertEquals(
                setOf("uri", "displayName", "addedAtEpochMs", "lastSyncedAtEpochMs"),
                folderColumns.keys
            )
            assertEquals("TEXT" to true, folderColumns["uri"])
            assertEquals("TEXT" to true, folderColumns["displayName"])
            assertEquals("INTEGER" to true, folderColumns["addedAtEpochMs"])
            assertEquals("INTEGER" to true, folderColumns["lastSyncedAtEpochMs"])

            // Insert and read back a row in authorized_folders
            connection.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT INTO authorized_folders (uri, displayName, addedAtEpochMs, lastSyncedAtEpochMs)
                    VALUES ('content://provider/tree/contracts', 'Contracts', 1700000010000, 1700000010000)
                    """.trimIndent()
                )
                stmt.executeQuery("SELECT uri, displayName FROM authorized_folders").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("content://provider/tree/contracts", rs.getString("uri"))
                    assertEquals("Contracts", rs.getString("displayName"))
                }
            }
        }
    }

    @Test
    fun `exported room v2 schema exists and contains authorized_folders`() {
        val schemaFile = listOf(
            File("schemas/com.wathiq.pdfstudio.core.database.WathiqDatabase/2.json"),
            File("core/database/schemas/com.wathiq.pdfstudio.core.database.WathiqDatabase/2.json")
        ).firstOrNull { it.exists() }

        assertNotNull("Exported Room v2 schema JSON must exist", schemaFile)
        val json = schemaFile!!.readText()
        assertTrue(json.contains("\"tableName\": \"recent_documents\""))
        assertTrue(json.contains("\"tableName\": \"authorized_folders\""))
        assertTrue(json.contains("\"tableName\": \"operation_history\""))
        assertTrue(json.contains("\"columnName\": \"sourceFolderUri\""))
        assertTrue(json.contains("\"columnName\": \"lastSyncedAtEpochMs\""))
    }

    private fun jdbcSupportSqliteDatabase(connection: Connection): SupportSQLiteDatabase {
        return Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    val sql = args[0] as String
                    if (args.size == 1) {
                        connection.createStatement().use { it.execute(sql) }
                    } else {
                        val bindArgs = args[1] as Array<*>
                        connection.prepareStatement(sql).use { ps ->
                            bindArgs.forEachIndexed { index, value ->
                                ps.setObject(index + 1, value)
                            }
                            ps.execute()
                        }
                    }
                    null
                }
                "isOpen" -> !connection.isClosed
                "getVersion" -> 1
                else -> throw UnsupportedOperationException("Unexpected SupportSQLiteDatabase call: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }
}
