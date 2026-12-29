package cn.trumpcard.jarvis.minilinux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuntimeHealthManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `promotes to NORMAL and writes lkg json after 2-minute stability window`() {
        val filesDir = tempFolder.newFolder("files")
        var now = 1_000_000L
        val mgr = RuntimeHealthManager(
            filesDir = filesDir,
            pluginVersion = "0.2.0",
            abiProvider = { "arm64-v8a" },
            clock = { now }
        )

        mgr.recordBootStart()
        assertEquals(RuntimeHealthManager.HealthState.STARTING, mgr.getState())
        assertFalse(mgr.isCurrentBootStable())

        // Before 120s window: not yet stable
        now += 60_000L
        assertFalse(mgr.evaluateStability(mapOf("python3" to "Python 3.12", "node" to "v22.0.0", "git" to "git 2.47")))
        assertFalse(mgr.isCurrentBootStable())

        // At 120s window: promotes to NORMAL and writes lkg.json outside rootfs/
        now += 60_000L
        assertTrue(mgr.evaluateStability(mapOf("python3" to "Python 3.12", "node" to "v22.0.0", "git" to "git 2.47")))
        assertEquals(RuntimeHealthManager.HealthState.NORMAL, mgr.getState())
        assertTrue(mgr.isCurrentBootStable())
        assertEquals(0, mgr.getConsecutiveCrashes())

        val lkgFile = File(filesDir, "lkg.json")
        assertTrue(lkgFile.isFile)
        val lkg = mgr.getLastKnownGood()
        assertNotNull(lkg)
        assertEquals("0.2.0", lkg!!.pluginVersion)
        assertEquals("arm64-v8a", lkg.abi)
        assertEquals("healthy", lkg.bootStatus)
        assertEquals("Python 3.12", lkg.tools["python3"])
    }

    @Test
    fun `enters SAFE_MODE after 2 consecutive crashes and supports recover_retry and recover_rebuild`() {
        val filesDir = tempFolder.newFolder("files")
        val workspacesDir = File(filesDir, "workspaces/default").apply { mkdirs() }
        val userFile = File(workspacesDir, "keep_me.txt").apply { writeText("important") }

        var now = 5_000_000L
        val mgr = RuntimeHealthManager(
            filesDir = filesDir,
            pluginVersion = "0.2.0",
            abiProvider = { "arm64-v8a" },
            clock = { now }
        )

        mgr.recordBootStart()
        mgr.recordCrash("crash 1")
        assertFalse(mgr.isSafeMode())
        assertEquals(1, mgr.getConsecutiveCrashes())

        now += 1_000L
        mgr.recordCrash("crash 2")
        assertTrue(mgr.isSafeMode())
        assertEquals(RuntimeHealthManager.HealthState.SAFE_MODE, mgr.getState())
        assertEquals(2, mgr.getConsecutiveCrashes())

        // SAFE_MODE persists across restarts
        val reloaded = RuntimeHealthManager(
            filesDir = filesDir,
            pluginVersion = "0.2.0",
            abiProvider = { "arm64-v8a" },
            clock = { now }
        )
        assertTrue(reloaded.isSafeMode())

        // recover_retry transitions to PROBATION
        val retryResp = JSONObject(reloaded.handleActionJson("""{"action":"recover_retry"}"""))
        assertTrue(retryResp.getBoolean("ok"))
        assertEquals("PROBATION", retryResp.getJSONObject("health").getString("state"))

        // After 2-min stability window in PROBATION -> promotes to NORMAL
        now += RuntimeHealthManager.STABILITY_WINDOW_MS
        val evalResp = JSONObject(
            reloaded.handleActionJson(
                actionJson = """{"action":"evaluate_stability"}""",
                toolsProvider = { mapOf("python3" to "Python 3.12", "node" to "v22", "git" to "git 2.47") }
            )
        )
        assertTrue(evalResp.getBoolean("ok"))
        assertTrue(evalResp.getBoolean("promoted"))
        assertEquals("NORMAL", evalResp.getJSONObject("health").getString("state"))
        assertEquals(0, evalResp.getJSONObject("health").getInt("consecutiveCrashes"))

        // Trigger SAFE_MODE again and test recover_rebuild preserves workspaces
        reloaded.recordCrash("err a")
        reloaded.recordCrash("err b")
        assertTrue(reloaded.isSafeMode())

        var rebuildCalled = false
        val rebuildResp = JSONObject(
            reloaded.handleActionJson(
                actionJson = """{"action":"recover_rebuild"}""",
                rebuildFn = {
                    rebuildCalled = true
                    true
                }
            )
        )
        assertTrue(rebuildCalled)
        assertTrue(rebuildResp.getBoolean("ok"))
        assertEquals("PROBATION", rebuildResp.getJSONObject("health").getString("state"))
        assertTrue(userFile.isFile)
        assertEquals("important", userFile.readText())
    }
}
