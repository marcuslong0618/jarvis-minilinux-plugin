package cn.trumpcard.jarvis.minilinux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class WorkspaceFileServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `write read append mkdir rename list and delete work within workspace`() {
        val filesDir = tempFolder.newFolder("files")
        val wsManager = WorkspaceManager(filesDir)
        val fileService = WorkspaceFileService()

        // Write creates parent directories automatically
        val writeResp = JSONObject(
            fileService.handleOpJson(
                """{"op":"write","path":"src/hello.py","content":"print('hello')\n"}""",
                wsManager
            )
        )
        assertTrue(writeResp.getBoolean("ok"))
        assertEquals("src/hello.py", writeResp.getString("path"))

        // Append
        val appendResp = JSONObject(
            fileService.handleOpJson(
                """{"op":"write","path":"src/hello.py","content":"print('world')\n","append":true}""",
                wsManager
            )
        )
        assertTrue(appendResp.getBoolean("ok"))

        // Read full file
        val readResp = JSONObject(
            fileService.handleOpJson("""{"op":"read","path":"src/hello.py"}""", wsManager)
        )
        assertTrue(readResp.getBoolean("ok"))
        assertEquals("print('hello')\nprint('world')\n", readResp.getString("content"))
        assertFalse(readResp.getBoolean("readOnlyLargeFile"))

        // Read by line range
        val lineResp = JSONObject(
            fileService.handleOpJson(
                """{"op":"read","path":"src/hello.py","startLine":2,"endLine":2}""",
                wsManager
            )
        )
        assertTrue(lineResp.getBoolean("ok"))
        assertEquals("print('world')", lineResp.getString("content"))
        assertEquals(2, lineResp.getInt("totalLines"))

        // Mkdir + Rename
        val mkdirResp = JSONObject(
            fileService.handleOpJson("""{"op":"mkdir","path":"archive"}""", wsManager)
        )
        assertTrue(mkdirResp.getBoolean("ok"))

        val renameResp = JSONObject(
            fileService.handleOpJson(
                """{"op":"rename","path":"src/hello.py","newPath":"archive/app.py"}""",
                wsManager
            )
        )
        assertTrue(renameResp.getBoolean("ok"))
        assertEquals("archive/app.py", renameResp.getString("newPath"))

        // Recursive list returns extension and children
        val listResp = JSONObject(
            fileService.handleOpJson("""{"op":"list","recursive":true,"maxDepth":4}""", wsManager)
        )
        assertTrue(listResp.getBoolean("ok"))
        val entries = listResp.getJSONArray("entries")
        var foundArchive = false
        for (i in 0 until entries.length()) {
            val e = entries.getJSONObject(i)
            if (e.getString("name") == "archive") {
                foundArchive = true
                val children = e.getJSONArray("children")
                assertEquals(1, children.length())
                assertEquals("py", children.getJSONObject(0).getString("extension"))
            }
        }
        assertTrue(foundArchive)

        // Delete file
        val delResp = JSONObject(
            fileService.handleOpJson("""{"op":"delete","path":"archive/app.py"}""", wsManager)
        )
        assertTrue(delResp.getBoolean("ok"))
        assertTrue(delResp.getBoolean("deleted"))
    }

    @Test
    fun `read handles utf8 safe chunking and readOnlyLargeFile flag`() {
        val filesDir = tempFolder.newFolder("files")
        val wsManager = WorkspaceManager(filesDir)
        val fileService = WorkspaceFileService()

        // Multi-byte UTF-8 test (each CJK char is 3 bytes)
        fileService.handleOpJson(
            """{"op":"write","path":"utf8.txt","content":"你好世界测试"}""",
            wsManager
        )
        val chunkResp = JSONObject(
            fileService.handleOpJson(
                """{"op":"read","path":"utf8.txt","offsetBytes":0,"maxBytes":5}""",
                wsManager
            )
        )
        assertTrue(chunkResp.getBoolean("ok"))
        assertEquals("你", chunkResp.getString("content"))
        assertFalse(chunkResp.getString("content").contains("\uFFFD"))
        assertTrue(chunkResp.getBoolean("truncated"))

        // Large file > 128 KB sets readOnlyLargeFile = true
        val largeFile = File(filesDir, "workspaces/default/big.log")
        largeFile.writeBytes(ByteArray(140 * 1024) { 'A'.code.toByte() })
        val largeResp = JSONObject(
            fileService.handleOpJson(
                """{"op":"read","path":"big.log","maxBytes":1024}""",
                wsManager
            )
        )
        assertTrue(largeResp.getBoolean("ok"))
        assertTrue(largeResp.getBoolean("readOnlyLargeFile"))
        assertEquals(1024, largeResp.getInt("bytesRead"))
        assertTrue(largeResp.getBoolean("truncated"))
    }

    @Test
    fun `search skips git node_modules and binary files and respects glob`() {
        val filesDir = tempFolder.newFolder("files")
        val wsManager = WorkspaceManager(filesDir)
        val fileService = WorkspaceFileService()
        val wsDir = File(filesDir, "workspaces/default")

        File(wsDir, ".git").apply { mkdirs() }
        File(wsDir, ".git/config").writeText("needle in git")
        File(wsDir, "node_modules/pkg").apply { mkdirs() }
        File(wsDir, "node_modules/pkg/index.js").writeText("needle in node_modules")
        File(wsDir, "image.bin").writeBytes(byteArrayOf(0, 1, 2) + "needle".toByteArray(StandardCharsets.UTF_8))
        File(wsDir, "app.kt").writeText("val x = \"needle here\"\n")
        File(wsDir, "notes.txt").writeText("needle in txt\n")

        val allSearch = JSONObject(
            fileService.handleOpJson("""{"op":"search","query":"needle"}""", wsManager)
        )
        assertTrue(allSearch.getBoolean("ok"))
        val matches = allSearch.getJSONArray("matches")
        assertEquals(2, matches.length())
        val paths = (0 until matches.length()).map { matches.getJSONObject(it).getString("path") }.toSet()
        assertEquals(setOf("app.kt", "notes.txt"), paths)

        val globSearch = JSONObject(
            fileService.handleOpJson("""{"op":"search","query":"needle","glob":"*.kt"}""", wsManager)
        )
        assertTrue(globSearch.getBoolean("ok"))
        assertEquals(1, globSearch.getJSONArray("matches").length())
        assertEquals("app.kt", globSearch.getJSONArray("matches").getJSONObject(0).getString("path"))
    }

    @Test
    fun `blocks path traversal absolute paths null bytes and root deletion or overwrite`() {
        val filesDir = tempFolder.newFolder("files")
        val wsManager = WorkspaceManager(filesDir)
        val fileService = WorkspaceFileService()

        val blockedOps = listOf(
            """{"op":"read","path":"../workspaces_meta.json"}""",
            """{"op":"read","path":"/etc/passwd"}""",
            """{"op":"write","path":"a/../../escape.txt","content":"x"}""",
            """{"op":"write","path":"bad\u0000.txt","content":"x"}""",
            """{"op":"write","path":"","content":"x"}""",
            """{"op":"delete","path":""}""",
            """{"op":"delete","path":"."}"""
        )

        for (op in blockedOps) {
            val resp = JSONObject(fileService.handleOpJson(op, wsManager))
            assertFalse("Expected op to be blocked: $op", resp.getBoolean("ok"))
        }
    }
}
