package cn.trumpcard.jarvis.minilinux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class ProcessGroupTerminatorTest {

    @Test
    fun `parseProcStatPpid handles normal and parenthesized comm names`() {
        assertEquals(100, ProcessGroupTerminator.parseProcStatPpid("123 (sh) S 100 100 100 0 -1"))
        assertEquals(
            42,
            ProcessGroupTerminator.parseProcStatPpid("555 (my (weird) proc) R 42 42 42 0 -1")
        )
        assertNull(ProcessGroupTerminator.parseProcStatPpid("malformed"))
        assertNull(ProcessGroupTerminator.parseProcStatPpid("123 (no_fields)"))
    }

    @Test
    fun `collectDescendantPids performs BFS and guards against cycles`() {
        val tree = mapOf(
            10 to listOf(20, 30),
            20 to listOf(40),
            30 to listOf(50, 10), // cycle back to root
            50 to listOf(20)      // cycle to sibling
        )
        val descendants = ProcessGroupTerminator.collectDescendantPids(10, tree)
        assertEquals(listOf(20, 30, 40, 50), descendants)
    }

    @Test
    fun `terminateGracefully stops at SIGTERM when process exits within grace period`() {
        val signals = mutableListOf<Pair<Int, Int>>()
        val fakeProc = FakeProcess(exitsOnWait = true)

        val graceful = ProcessGroupTerminator.terminateGracefully(
            process = fakeProc,
            graceTimeoutMs = 500L,
            signalSender = { targetPid, sig -> signals.add(targetPid to sig) },
            pidExtractor = { 100 },
            descendantCollector = { listOf(101, 102) }
        )

        assertTrue(graceful)
        assertFalse(fakeProc.destroyedForcibly)
        assertEquals(
            listOf(
                -100 to ProcessGroupTerminator.SIGTERM,
                102 to ProcessGroupTerminator.SIGTERM,
                101 to ProcessGroupTerminator.SIGTERM,
                100 to ProcessGroupTerminator.SIGTERM
            ),
            signals
        )
    }

    @Test
    fun `terminateGracefully escalates to SIGKILL and re-collects surviving descendants when grace expires`() {
        val signals = mutableListOf<Pair<Int, Int>>()
        val fakeProc = FakeProcess(exitsOnWait = false)
        var collectCalls = 0

        val graceful = ProcessGroupTerminator.terminateGracefully(
            process = fakeProc,
            graceTimeoutMs = 50L,
            signalSender = { targetPid, sig -> signals.add(targetPid to sig) },
            pidExtractor = { 200 },
            descendantCollector = {
                collectCalls++
                if (collectCalls == 1) listOf(201, 202) else listOf(202)
            }
        )

        assertFalse(graceful)
        assertTrue(fakeProc.destroyedForcibly)
        assertEquals(2, collectCalls)
        assertEquals(
            listOf(
                // Phase 1: SIGTERM
                -200 to ProcessGroupTerminator.SIGTERM,
                202 to ProcessGroupTerminator.SIGTERM,
                201 to ProcessGroupTerminator.SIGTERM,
                200 to ProcessGroupTerminator.SIGTERM,
                // Phase 2: SIGKILL on surviving
                -200 to ProcessGroupTerminator.SIGKILL,
                202 to ProcessGroupTerminator.SIGKILL,
                200 to ProcessGroupTerminator.SIGKILL
            ),
            signals
        )
    }

    private class FakeProcess(private val exitsOnWait: Boolean) : Process() {
        var destroyedForcibly = false

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = exitsOnWait
        override fun exitValue(): Int = 0
        override fun destroy() {}
        override fun destroyForcibly(): Process {
            destroyedForcibly = true
            return this
        }
    }
}
