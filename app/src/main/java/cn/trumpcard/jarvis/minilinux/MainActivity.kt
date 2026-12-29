package cn.trumpcard.jarvis.minilinux

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var runner: ProotRunner
    private lateinit var tvStatusAbi: TextView
    private lateinit var tvStatusBinaries: TextView
    private lateinit var tvStatusRootfs: TextView
    private lateinit var tvStatusWorkspace: TextView
    private lateinit var tvStatusHealth: TextView
    private lateinit var tvStatusTools: TextView
    private lateinit var btnBootstrap: Button
    private lateinit var btnSelfTest: Button
    private lateinit var scrollLogs: ScrollView
    private lateinit var tvLogs: TextView

    private val uiJob = SupervisorJob()
    private val uiScope = CoroutineScope(Dispatchers.Main + uiJob)
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        runner = ProotRunner(applicationContext)
        tvStatusAbi = findViewById(R.id.tvStatusAbi)
        tvStatusBinaries = findViewById(R.id.tvStatusBinaries)
        tvStatusRootfs = findViewById(R.id.tvStatusRootfs)
        tvStatusWorkspace = findViewById(R.id.tvStatusWorkspace)
        tvStatusHealth = findViewById(R.id.tvStatusHealth)
        tvStatusTools = findViewById(R.id.tvStatusTools)
        btnBootstrap = findViewById(R.id.btnBootstrap)
        btnSelfTest = findViewById(R.id.btnSelfTest)
        scrollLogs = findViewById(R.id.scrollLogs)
        tvLogs = findViewById(R.id.tvLogs)

        btnBootstrap.setOnClickListener { runBootstrap() }
        btnSelfTest.setOnClickListener { runSelfTest() }

        appendLog("[info] Jarvis Mini-Linux Plugin v${BuildConfig.VERSION_NAME} (AIDL v${SandboxPolicy.AIDL_VERSION}) ready.\n")
        refreshStatus()
    }

    override fun onDestroy() {
        uiJob.cancel()
        super.onDestroy()
    }

    private fun refreshStatus() {
        uiScope.launch {
            val (infoJson, wsJson) = withContext(Dispatchers.IO) {
                runner.getPluginInfoJson() to runner.manageWorkspaces("""{"action":"list"}""")
            }
            val obj = JSONObject(infoJson)
            val abi = obj.optString("abi", "unknown")
            val version = obj.optString("version", BuildConfig.VERSION_NAME)
            val aidlVer = obj.optInt("aidlVersion", SandboxPolicy.AIDL_VERSION)
            val nativeReady = obj.optBoolean("nativeBinariesReady", false)
            val rootfsReady = obj.optBoolean("rootfsReady", false)
            val activeWs = obj.optString("activeWorkspaceId", WorkspaceManager.DEFAULT_WORKSPACE_ID)
            val py = obj.optString("python3", "").ifBlank { "-" }
            val node = obj.optString("node", "").ifBlank { "-" }
            val git = obj.optString("git", "").ifBlank { "-" }

            val wsCount = try {
                JSONObject(wsJson).optJSONArray("workspaces")?.length() ?: 1
            } catch (_: Exception) {
                1
            }

            val healthObj = obj.optJSONObject("health")
            val healthState = healthObj?.optString("state", "NORMAL") ?: "NORMAL"
            val crashes = healthObj?.optInt("consecutiveCrashes", 0) ?: 0
            val stable = healthObj?.optBoolean("isCurrentBootStable", false) ?: false
            val healthSuffix = if (healthState == "SAFE_MODE") {
                " [LOCKED - RECOVER REQUIRED]"
            } else if (stable) {
                " [LKG STABLE]"
            } else {
                ""
            }

            tvStatusAbi.text = "VERSION: v$version (AIDL v$aidlVer) | ABI: $abi"
            tvStatusBinaries.text = "NATIVE BINS (libproot/libtalloc/loader): ${if (nativeReady) "READY" else "MISSING"}"
            tvStatusRootfs.text = "ROOTFS: ${if (rootfsReady) "READY" else "NOT INITIALIZED"}"
            tvStatusWorkspace.text = "WORKSPACES: $wsCount (active: $activeWs)"
            tvStatusHealth.text = "HEALTH: $healthState (crashes=$crashes)$healthSuffix"
            tvStatusTools.text = "python3: $py\nnode: $node\ngit: $git"
        }
    }

    private fun runBootstrap() {
        if (busy) return
        setBusy(true)
        appendLog("\n=== 初始化 Mini-Linux（HTTP 多源镜像 + Python/Node/Git）===\n")
        uiScope.launch {
            withContext(Dispatchers.IO) {
                runner.bootstrapRuntime(
                    packagesJson = null,
                    onLog = { stream, chunk ->
                        runOnUiThread { appendLog("[$stream] $chunk") }
                    },
                    onComplete = { exitCode, errorMessage ->
                        runOnUiThread {
                            if (exitCode == 0) {
                                appendLog("[exit] 0 (Bootstrap succeeded)\n")
                            } else {
                                appendLog("[exit] $exitCode (${errorMessage ?: "failed"})\n")
                            }
                            setBusy(false)
                            refreshStatus()
                        }
                    }
                )
            }
        }
    }

    private fun runSelfTest() {
        if (busy) return
        setBusy(true)
        val cmd = "python3 -V && node -v && git --version"
        appendLog("\n=== 自测命令 (v2): $cmd ===\n")
        val optionsJson = JSONObject().apply {
            put("command", cmd)
            put("timeoutMs", SandboxPolicy.DEFAULT_TIMEOUT_MS)
        }.toString()
        uiScope.launch {
            withContext(Dispatchers.IO) {
                runner.execCommandV2(
                    requestId = "selftest-${System.currentTimeMillis()}",
                    optionsJson = optionsJson,
                    onLog = { stream, chunk ->
                        runOnUiThread { appendLog("[$stream] $chunk") }
                    },
                    onComplete = { exitCode, errorMessage ->
                        runOnUiThread {
                            if (exitCode == 0) {
                                appendLog("[exit] 0 (Self-test passed)\n")
                            } else {
                                appendLog("[exit] $exitCode (${errorMessage ?: "failed"})\n")
                            }
                            setBusy(false)
                            refreshStatus()
                        }
                    }
                )
            }
        }
    }

    private fun setBusy(isBusy: Boolean) {
        busy = isBusy
        btnBootstrap.isEnabled = !isBusy
        btnSelfTest.isEnabled = !isBusy
    }

    private fun appendLog(text: String) {
        tvLogs.append(text)
        scrollLogs.post { scrollLogs.fullScroll(View.FOCUS_DOWN) }
    }
}
