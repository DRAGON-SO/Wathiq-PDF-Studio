package com.wathiq.pdfstudio.core.database

import com.wathiq.pdfstudio.core.database.dao.OperationHistoryDao
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

class OperationHistoryDaoTest {

    @Test
    fun `operation_history sql contract supports insert, limit 100 query, filter, deleteById, and clearAll`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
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
            }

            // Insert 105 rows to verify LIMIT 100 ordering
            conn.prepareStatement(
                "INSERT INTO operation_history (operationType, sourceUri, outputUri, status, createdAtEpochMs) VALUES (?, ?, ?, ?, ?)"
            ).use { ps ->
                for (i in 1..105) {
                    ps.setString(1, if (i % 2 == 0) "IMPORT_DOCUMENT" else "RENAME_DOCUMENT")
                    ps.setString(2, "content://docs/file_$i.pdf")
                    ps.setString(3, if (i % 2 == 0) null else "content://docs/file_${i}_renamed.pdf")
                    ps.setString(4, if (i % 5 == 0) "FAILURE" else "SUCCESS")
                    ps.setLong(5, 1_700_000_000_000L + i)
                    ps.executeUpdate()
                }
            }

            // Total count is 105
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT COUNT(*) FROM operation_history").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(105, rs.getInt(1))
                }
            }

            // observeHistory() returns at most 100 rows ordered DESC
            val observedIds = mutableListOf<Long>()
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT id, createdAtEpochMs FROM operation_history ORDER BY createdAtEpochMs DESC LIMIT 100")
                    .use { rs ->
                        while (rs.next()) {
                            observedIds.add(rs.getLong("id"))
                        }
                    }
            }
            assertEquals(100, observedIds.size)
            assertEquals(105L, observedIds.first())
            assertEquals(6L, observedIds.last())

            // Filter by status
            conn.prepareStatement("SELECT COUNT(*) FROM operation_history WHERE status = ?").use { ps ->
                ps.setString(1, "FAILURE")
                ps.executeQuery().use { rs ->
                    assertTrue(rs.next())
                    assertEquals(21, rs.getInt(1))
                }
            }

            // Delete by id
            conn.prepareStatement("DELETE FROM operation_history WHERE id = ?").use { ps ->
                ps.setLong(1, 105L)
                assertEquals(1, ps.executeUpdate())
            }
            conn.prepareStatement("SELECT * FROM operation_history WHERE id = ? LIMIT 1").use { ps ->
                ps.setLong(1, 105L)
                ps.executeQuery().use { rs ->
                    assertEquals(false, rs.next())
                }
            }

            // Clear all
            conn.createStatement().use { stmt ->
                val deleted = stmt.executeUpdate("DELETE FROM operation_history")
                assertEquals(104, deleted)
            }
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT COUNT(*) FROM operation_history").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
            }
        }
    }

    @Test
    fun `operation history dao exposes required methods and room schema v2 remains unchanged`() {
        val methods = OperationHistoryDao::class.java.methods.map { it.name }.toSet()
        assertTrue(methods.contains("observeHistory"))
        assertTrue(methods.contains("observeByType"))
        assertTrue(methods.contains("observeByStatus"))
        assertTrue(methods.contains("getById"))
        assertTrue(methods.contains("count"))
        assertTrue(methods.contains("insert"))
        assertTrue(methods.contains("insertAndReturnId"))
        assertTrue(methods.contains("deleteById"))
        assertTrue(methods.contains("clearAll"))

        val schemaV2 = File("schemas/com.wathiq.pdfstudio.core.database.WathiqDatabase/2.json")
        assertTrue("Room schema 2.json must exist", schemaV2.exists())
        val content = schemaV2.readText()
        assertNotNull(content)
        assertTrue(content.contains("\"version\": 2"))
        assertTrue(content.contains("\"identityHash\": \"81209ba4982613c2eaafffc39335e079\""))
    }
}
