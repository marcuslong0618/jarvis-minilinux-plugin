package cn.trumpcard.jarvis.minilinux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SandboxPolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolveTimeoutMs uses default 60s when non-positive and clamps at 300s`() {
        assertEquals(60_000, SandboxPolicy.resolveTimeoutMs(0))
        assertEquals(60_000, SandboxPolicy.resolveTimeoutMs(-500))
        assertEquals(15_000, SandboxPolicy.resolveTimeoutMs(15_000))
        assertEquals(300_000, SandboxPolicy.resolveTimeoutMs(300_000))
        assertEquals(300_000, SandboxPolicy.resolveTimeoutMs(999_999))
    }

    @Test
    fun `validateRequestId accepts safe ids and rejects blank or special chars`() {
        assertEquals("req-01_a.b", SandboxPolicy.validateRequestId(" req-01_a.b "))

        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.validateRequestId("   ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.validateRequestId("req/with/slash")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.validateRequestId("a".repeat(129))
        }
    }

    @Test
    fun `validateCommand rejects blank and oversized commands`() {
        assertEquals("echo ok", SandboxPolicy.validateCommand("echo ok"))
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.validateCommand("")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.validateCommand("x".repeat(SandboxPolicy.MAX_COMMAND_LENGTH + 1))
        }
    }

    @Test
    fun `resolveWorkspaceDir allows controlled subdirs and rejects sdcard or traversal`() {
        val base = tempFolder.newFolder("workspaces")

        val defaultDir = SandboxPolicy.resolveWorkspaceDir(base, null)
        assertEquals(File(base, "default").canonicalPath, defaultDir.canonicalPath)

        val projectDir = SandboxPolicy.resolveWorkspaceDir(base, "proj-1/sub")
        assertTrue(projectDir.canonicalPath.startsWith(base.canonicalPath + File.separator))

        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.resolveWorkspaceDir(base, "/sdcard/Download")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.resolveWorkspaceDir(base, "/storage/emulated/0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.resolveWorkspaceDir(base, "../escape")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.resolveWorkspaceDir(base, "/tmp/outside")
        }
    }

    @Test
    fun `parseEnvJson blocks protected loader and library variables`() {
        val env = SandboxPolicy.parseEnvJson("""{"FOO":"bar","MY_NUM":"42"}""")
        assertEquals("bar", env["FOO"])
        assertEquals("42", env["MY_NUM"])

        for (blocked in listOf("LD_PRELOAD", "LD_LIBRARY_PATH", "PROOT_LOADER", "PROOT_TMP_DIR")) {
            assertThrows(IllegalArgumentException::class.java) {
                SandboxPolicy.parseEnvJson("""{"$blocked":"/evil"}""")
            }
        }
    }

    @Test
    fun `parsePackagesJson defaults when empty and validates package names`() {
        assertEquals(SandboxPolicy.DEFAULT_PACKAGES, SandboxPolicy.parsePackagesJson(null))
        assertEquals(SandboxPolicy.DEFAULT_PACKAGES, SandboxPolicy.parsePackagesJson("[]"))
        assertEquals(listOf("python3", "g++"), SandboxPolicy.parsePackagesJson("""["python3","g++"]"""))

        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.parsePackagesJson("""["python3;rm -rf /"]""")
        }
    }

    @Test
    fun `resolveContainerCwd normalizes safe subpaths and blocks traversal or host paths`() {
        assertEquals("/workspace", SandboxPolicy.resolveContainerCwd(null))
        assertEquals("/workspace", SandboxPolicy.resolveContainerCwd(""))
        assertEquals("/workspace", SandboxPolicy.resolveContainerCwd("/workspace"))
        assertEquals("/workspace/src/app", SandboxPolicy.resolveContainerCwd("src/app"))
        assertEquals("/workspace/src/app", SandboxPolicy.resolveContainerCwd("/workspace/src/app"))

        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.resolveContainerCwd("../etc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SandboxPolicy.resolveContainerCwd("/etc")
        }
    }

    private fun <T : Throwable> assertThrows(expected: Class<T>, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            if (expected.isInstance(t)) return
            throw AssertionError("Expected ${expected.name}, got ${t::class.java.name}: ${t.message}", t)
        }
        throw AssertionError("Expected ${expected.name} to be thrown")
    }
}
