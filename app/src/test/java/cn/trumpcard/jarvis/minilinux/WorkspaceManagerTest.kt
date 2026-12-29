package cn.trumpcard.jarvis.minilinux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspaceManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `auto-creates default workspace and persists metadata outside workspace dirs`() {
        val filesDir = tempFolder.newFolder("files")
        val manager = WorkspaceManager(filesDir)

        assertEquals("default", manager.getActiveWorkspaceId())
        assertTrue(File(filesDir, "workspaces/default").isDirectory)
        assertTrue(File(filesDir, "workspaces_meta.json").isFile)

        val listResp = JSONObject(manager.handleActionJson("""{"action":"list"}"""))
        assertTrue(listResp.getBoolean("ok"))
        assertEquals("default", listResp.getString("activeWorkspaceId"))
        val arr = listResp.getJSONArray("workspaces")
        assertEquals(1, arr.length())
        assertEquals("default", arr.getJSONObject(0).getString("id"))
        assertTrue(arr.getJSONObject(0).getBoolean("isActive"))
    }

    @Test
    fun `create switch rename delete lifecycle and recursive size stats`() {
        val filesDir = tempFolder.newFolder("files")
        val manager = WorkspaceManager(filesDir)

        val createResp = JSONObject(
            manager.handleActionJson("""{"action":"create","name":"Project Alpha","id":"alpha"}""")
        )
        assertTrue(createResp.getBoolean("ok"))
        assertEquals("alpha", createResp.getJSONObject("workspace").getString("id"))

        // Write files inside alpha to verify recursive sizeBytes and fileCount
        val subDir = File(filesDir, "workspaces/alpha/src").apply { mkdirs() }
        File(subDir, "a.txt").writeText("hello")
        File(filesDir, "workspaces/alpha/b.txt").writeText("world!")

        // Switch by display name
        val switchResp = JSONObject(
            manager.handleActionJson("""{"action":"switch","id":"Project Alpha"}""")
        )
        assertTrue(switchResp.getBoolean("ok"))
        assertEquals("alpha", switchResp.getString("activeWorkspaceId"))
        assertEquals(11L, switchResp.getJSONObject("workspace").getLong("sizeBytes"))
        assertEquals(2, switchResp.getJSONObject("workspace").getInt("fileCount"))
        assertTrue(switchResp.getJSONObject("workspace").getBoolean("isActive"))

        // Rename
        val renameResp = JSONObject(
            manager.handleActionJson("""{"action":"rename","id":"alpha","newName":"Alpha Renamed"}""")
        )
        assertTrue(renameResp.getBoolean("ok"))
        assertEquals("Alpha Renamed", renameResp.getJSONObject("workspace").getString("name"))

        // Deleting busy workspace is blocked
        val busyDelete = JSONObject(
            manager.handleActionJson("""{"action":"delete","id":"alpha"}""") { wsId -> wsId == "alpha" }
        )
        assertFalse(busyDelete.getBoolean("ok"))
        assertTrue(busyDelete.getString("error").contains("busy"))

        // Deleting active workspace switches back to default
        val delResp = JSONObject(
            manager.handleActionJson("""{"action":"delete","id":"alpha"}""") { false }
        )
        assertTrue(delResp.getBoolean("ok"))
        assertEquals("default", delResp.getString("activeWorkspaceId"))
        assertFalse(File(filesDir, "workspaces/alpha").exists())

        // Cannot delete last remaining workspace
        val lastDelete = JSONObject(
            manager.handleActionJson("""{"action":"delete","id":"default"}""") { false }
        )
        assertFalse(lastDelete.getBoolean("ok"))
        assertTrue(lastDelete.getString("error").contains("last remaining"))
    }

    @Test
    fun `rejects path traversal slashes and null bytes in ids and names`() {
        val filesDir = tempFolder.newFolder("files")
        val manager = WorkspaceManager(filesDir)

        val badPayloads = listOf(
            """{"action":"create","name":"bad/../name"}""",
            """{"action":"create","name":"bad/name"}""",
            """{"action":"create","name":"bad\\name"}""",
            """{"action":"create","name":"ok","id":"../escape"}""",
            """{"action":"create","name":"ok","id":"a/b"}""",
            """{"action":"create","name":"ok","id":"bad\u0000id"}"""
        )

        for (payload in badPayloads) {
            val resp = JSONObject(manager.handleActionJson(payload))
            assertFalse("Expected failure for $payload", resp.getBoolean("ok"))
        }
    }

    @Test
    fun `persists workspaces across reloads`() {
        val filesDir = tempFolder.newFolder("files")
        val m1 = WorkspaceManager(filesDir)
        m1.handleActionJson("""{"action":"create","name":"Backend","id":"backend"}""")
        m1.handleActionJson("""{"action":"switch","id":"backend"}""")

        val m2 = WorkspaceManager(filesDir)
        assertEquals("backend", m2.getActiveWorkspaceId())
        val listResp = JSONObject(m2.handleActionJson("""{"action":"list"}"""))
        assertEquals(2, listResp.getJSONArray("workspaces").length())
    }
}
