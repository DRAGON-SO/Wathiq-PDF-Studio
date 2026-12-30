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
    fun `combined type and status filter returns latest 100 matching rows only`() {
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

            val base = 1_700_000_000_000L
            conn.prepareStatement(
                "INSERT INTO operation_history (operationType, sourceUri, outputUri, status, createdAtEpochMs) VALUES (?, ?, ?, ?, ?)"
            ).use { ps ->
                fun insert(type: String, uri: String, status: String, createdAt: Long) {
                    ps.setString(1, type)
                    ps.setString(2, uri)
                    ps.setString(3, null)
                    ps.setString(4, status)
                    ps.setLong(5, createdAt)
                    ps.executeUpdate()
                }

                // 120 rows matching both conditions. Newer partial matches are
                // interleaved so filtering after LIMIT 100 would lose matches.
                for (i in 1..120) {
                    insert(
                        type = "IMPORT_DOCUMENT",
                        uri = "content://docs/matching_$i.pdf",
                        status = "FAILURE",
                        createdAt = base + i * 10L
                    )
                    if (i <= 30) {
                        insert(
                            type = "IMPORT_DOCUMENT",
                            uri = "content://docs/type_only_$i.pdf",
                            status = "SUCCESS",
                            createdAt = base + i * 10L + 5L
                        )
                        insert(
                            type = "RENAME_DOCUMENT",
                            uri = "content://docs/status_only_$i.pdf",
                            status = "FAILURE",
                            createdAt = base + i * 10L + 7L
                        )
                        insert(
                            type = "RENAME_DOCUMENT",
                            uri = "content://docs/neither_$i.pdf",
                            status = "SUCCESS",
                            createdAt = base + i * 10L + 9L
                        )
                    }
                }
            }

            // Exact SQL contract used by OperationHistoryDao.observeFiltered.
            val rows = mutableListOf<Triple<String, String, Long>>()
            val uris = mutableListOf<String>()
            conn.prepareStatement(
                "SELECT * FROM operation_history " +
                    "WHERE (? IS NULL OR operationType = ?) " +
                    "AND (? IS NULL OR status = ?) " +
                    "ORDER BY createdAtEpochMs DESC, id DESC LIMIT ?"
            ).use { ps ->
                ps.setString(1, "IMPORT_DOCUMENT")
                ps.setString(2, "IMPORT_DOCUMENT")
                ps.setString(3, "FAILURE")
                ps.setString(4, "FAILURE")
                ps.setInt(5, 100)
                ps.executeQuery().use { rs ->
                    while (rs.next()) {
                        rows.add(
                            Triple(
                                rs.getString("operationType"),
                                rs.getString("status"),
                                rs.getLong("createdAtEpochMs")
                            )
                        )
                        uris.add(rs.getString("sourceUri"))
                    }
                }
            }

            assertEquals(100, rows.size)
            assertTrue(rows.all { it.first == "IMPORT_DOCUMENT" && it.second == "FAILURE" })
            assertTrue(uris.none { it.contains("type_only") || it.contains("status_only") || it.contains("neither") })
            assertEquals("content://docs/matching_120.pdf", uris.first())
            assertEquals("content://docs/matching_21.pdf", uris.last())
            assertEquals(
                rows.map { it.third }.sortedDescending(),
                rows.map { it.third }
            )
        }
    }

    @Test
    fun `keyset pages walk filtered rows once in newest first order`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE operation_history (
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
            conn.prepareStatement(
                "INSERT INTO operation_history (operationType, sourceUri, outputUri, status, createdAtEpochMs) VALUES (?, ?, ?, ?, ?)"
            ).use { ps ->
                // 150 matches sharing 3 timestamps, plus non-matches.
                for (i in 1..150) {
                    ps.setString(1, "SHARE_DOCUMENT")
                    ps.setString(2, "content://docs/report_$i.pdf")
                    ps.setString(3, null)
                    ps.setString(4, "SUCCESS")
                    ps.setLong(5, (i % 3) * 1000L)
                    ps.executeUpdate()
                }
                for (i in 1..10) {
                    ps.setString(1, "IMPORT_DOCUMENT")
                    ps.setString(2, "content://docs/other_$i.pdf")
                    ps.setString(3, null)
                    ps.setString(4, "SUCCESS")
                    ps.setLong(5, 9999L)
                    ps.executeUpdate()
                }
            }
            // Exact SQL contract of OperationHistoryDao.getFilteredPage.
            val sql = "SELECT id, createdAtEpochMs FROM operation_history " +
                "WHERE (? IS NULL OR operationType = ?) " +
                "AND (? IS NULL OR status = ?) " +
                "AND (? IS NULL OR createdAtEpochMs < ? " +
                "OR (createdAtEpochMs = ? AND id < ?)) " +
                "ORDER BY createdAtEpochMs DESC, id DESC LIMIT ?"
            val seen = mutableListOf<Pair<Long, Long>>()
            var afterCreated: Long? = null
            var afterId: Long? = null
            var pages = 0
            while (true) {
                val page = mutableListOf<Pair<Long, Long>>()
                conn.prepareStatement(sql).use { ps ->
                    ps.setString(1, "SHARE_DOCUMENT"); ps.setString(2, "SHARE_DOCUMENT")
                    ps.setString(3, "SUCCESS"); ps.setString(4, "SUCCESS")
                    if (afterCreated == null) {
                        ps.setObject(5, null); ps.setObject(6, null)
                        ps.setObject(7, null); ps.setObject(8, null)
                    } else {
                        ps.setLong(5, afterCreated!!); ps.setLong(6, afterCreated!!)
                        ps.setLong(7, afterCreated!!); ps.setLong(8, afterId!!)
                    }
                    ps.setInt(9, 64)
                    ps.executeQuery().use { rs ->
                        while (rs.next()) page += rs.getLong(1) to rs.getLong(2)
                    }
                }
                if (page.isEmpty()) break
                pages++
                seen += page
                if (page.size < 64) break
                afterId = page.last().first
                afterCreated = page.last().second
            }
            assertEquals(3, pages)
            assertEquals(150, seen.size)
            assertEquals(150, seen.map { it.first }.distinct().size)
            val expected = seen.sortedWith(
                compareByDescending<Pair<Long, Long>> { it.second }
                    .thenByDescending { it.first }
            )
            assertEquals(expected, seen)
        }
    }

    @Test
    fun `operation history dao exposes required methods and room schema v2 remains unchanged`() {
        val methods = OperationHistoryDao::class.java.methods.map { it.name }.toSet()
        assertTrue(methods.contains("observeFiltered"))
        assertTrue(methods.contains("getFilteredPage"))
        assertTrue(methods.contains("observeFilteredVersion"))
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
