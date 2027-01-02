# Jarvis Mini-Linux Plugin (`cn.trumpcard.jarvis.minilinux`)

独立开源的 Android Mini-Linux 插件工程（协议 **GPL-2.0**），内置 **PRoot + Alpine 3.21 (aarch64)** 运行时、AIDL v2 跨进程沙盒执行服务、多工作区与文件沙盒、进程组两阶段终止、LKG 运行时健康自愈与纯黑白自测界面，专为真机与 FoxPhone 云手机（`arm64-v8a`）设计。

---

## 核心特性（v0.2.0）

1. **Android 10+ W^X / noexec 合规**
   - `AndroidManifest.xml` 显式配置 `android:extractNativeLibs="true"`，Gradle 配置 `packaging { jniLibs { useLegacyPackaging = true } }`。
   - 所有原生可执行程序与动态库均以 `lib*.so` 命名放入 `app/src/main/jniLibs/arm64-v8a/`：
     - `libproot.so`
     - `libtalloc.so`
     - `libproot-loader.so`
   - 运行时仅通过 `context.applicationInfo.nativeLibraryDir` 调用，不在 `filesDir` 直接 `execve` 未签名二进制。

2. **跨进程 AIDL v2 契约与调用方安全校验**
   - `IJarvisMiniLinuxService.aidl` / `IMiniLinuxCallback.aidl`（包名 `cn.trumpcard.jarvis.minilinux.aidl`）：
     - **v0.1.0 冻结方法**：
       - `getPluginInfo()`：返回 JSON（包含 v0.1.0 全部字段及 v0.2.0 扩展 `aidlVersion`、`capabilities`、`activeWorkspaceId`、`health`）。
       - `bootstrapRuntime(packagesJson, callback)`：解压 Alpine 3.21 rootfs，配置 DNS 与 HTTP 多源镜像并安装 `python3`、`nodejs`、`npm`、`git`、`curl`、`bash`。
       - `execCommand(requestId, command, workspaceDir, timeoutMs, envJson, callback)`：在 PRoot 沙盒中执行命令并流式回调日志。
       - `cancelCommand(requestId)`：按进程组与进程树两阶段终止运行中的命令。
     - **v0.2.0 向后兼容扩展**：
       - `manageWorkspaces(actionJson)`：支持 `list` / `create` / `switch` / `rename` / `delete` 多工作区管理（自动维护 `default` 工作区，元数据存于 `filesDir/workspaces_meta.json`）。
       - `workspaceFileOp(opJson)`：支持 `list` / `read` / `write` / `mkdir` / `delete` / `rename` / `search` 工作区沙盒文件操作（严格阻止 `..`、绝对路径、空字节与规范路径越狱）。
       - `execCommandV2(requestId, optionsJson, callback)`：支持按 `workspaceId`、`cwd`、`timeoutMs`、`envJson` 执行，实时流式输出，完成前通过 `onLog(requestId, "meta", ...)` 上报耗时/超时/取消元数据，且永不记录 `envJson` 凭据。
       - `manageRuntimeHealth(actionJson)`：支持 `status` / `recover_retry` / `recover_rebuild` / `evaluate_stability` 运行时健康检查与 Safe Mode 恢复（`lkg.json` 独立存于 `filesDir/lkg.json`，重建 `rootfs` 不影响 `workspaces/`）。
   - `MiniLinuxService` 在 `onBind` 与每个 AIDL 方法入口强制校验 `CallerVerifier.enforceCaller(...)`。

3. **两阶段进程组终止与资源上限**
   - `ProcessGroupTerminator` 采用 `SIGTERM (15)` -> 宽限等待（默认 `1500ms`）-> 再次扫描存活子孙进程并升级 `SIGKILL (9)` 的两阶段终止机制。
   - `PROOT_TMP_DIR` 指向 `cacheDir/proot-tmp`；严格禁止绑定 `/sdcard`、`/storage`、`/mnt` 等宿主机目录。
   - 默认超时 `60s`，上限 `300s`；单次命令组合输出截断上限 `256 KB`（UTF-8 安全截断）。

4. **极简纯黑白自测 UI（`#000000` / `#FFFFFF`）**
   - 安装 APK 后可直接在真机或云手机打开，查看版本、AIDL v2、ABI、原生库、rootfs、工作区摘要与健康状态（含 Safe Mode 提示），并一键初始化与自测。

---

## 目录结构

```text
jarvis-minilinux-plugin/
├── .github/workflows/build-plugin-apk.yml
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── aidl/cn/trumpcard/jarvis/minilinux/aidl/
│       │   │   ├── IJarvisMiniLinuxService.aidl
│       │   │   └── IMiniLinuxCallback.aidl
│       │   ├── assets/                 # CI 自动下载 alpine-minirootfs-aarch64.tgz.bin
│       │   ├── jniLibs/arm64-v8a/      # CI 自动提取并修补 libproot.so / libtalloc.so / libproot-loader.so
│       │   ├── java/cn/trumpcard/jarvis/minilinux/
│       │   │   ├── CallerVerifier.kt
│       │   │   ├── MainActivity.kt
│       │   │   ├── MiniLinuxService.kt
│       │   │   ├── OutputLimiter.kt
│       │   │   ├── ProcessGroupTerminator.kt
│       │   │   ├── ProotRunner.kt
│       │   │   ├── RuntimeHealthManager.kt
│       │   │   ├── SandboxPolicy.kt
│       │   │   ├── WorkspaceFileService.kt
│       │   │   └── WorkspaceManager.kt
│       │   └── res/
│       └── test/java/cn/trumpcard/jarvis/minilinux/
│           ├── CallerVerifierTest.kt
│           ├── OutputLimiterTest.kt
│           ├── ProcessGroupTerminatorTest.kt
│           ├── RuntimeHealthManagerTest.kt
│           ├── SandboxPolicyTest.kt
│           ├── WorkspaceFileServiceTest.kt
│           └── WorkspaceManagerTest.kt
├── build.gradle.kts
├── gradle/wrapper/
├── LICENSE                             # GNU GPL v2.0
├── README.md
└── settings.gradle.kts
```

---

## 构建与发布（GitHub Actions）

推送至 `main` 分支或在 GitHub Actions 页面手动触发 `Build arm64-v8a Plugin APK` 后，流水线会自动：
1. 下载并校验官方 Alpine 3.21 `aarch64` minirootfs；
2. 从 Termux 官方源下载 `proot` 与 `libtalloc` 的 `aarch64` `.deb` 包，校验 SHA-256 后提取并使用 `patchelf` 修补为独立的 `libproot.so`、`libtalloc.so`、`libproot-loader.so`；
3. 使用 JDK 17 运行 `./gradlew testDebugUnitTest assembleRelease`；
4. 产出 `jarvis-minilinux-plugin-arm64-v8a.apk` 与 `SHA256SUMS.txt`。

---

## 社区移植

- **HarmonyOS 版 Linux 沙盒**：[kaikii98/jarvis-harmony-sandbox](https://github.com/kaikii98/jarvis-harmony-sandbox) — 鸿蒙（HarmonyOS NEXT）上用 busybox 共享库 dlopen 进程内执行实现 `linux_exec` / `linux_file_ops`，已在 HUAWEI Pura 70 Pro（HarmonyOS 6.0.1）真机验证（echo/ls/cat/sh 四命令、本地工作台、红绿 Diff 等）。busybox 部分遵循 GPL-2.0，上游出处见该仓库 README。登记见 #1。

---

## 开源协议

本项目基于 **GNU General Public License v2.0 (GPL-2.0)** 开源，详见 [LICENSE](LICENSE)。
