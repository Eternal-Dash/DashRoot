package com.dashroot.ui

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

internal enum class ContinuityApkInstallState {
    VERIFIED_INSTALLED,
    USER_CANCELLED,
    FAILED,
    TIMED_OUT,
}

internal data class ContinuityApkInstallOutcome(
    val state: ContinuityApkInstallState,
    val message: String,
    val installedDisplay: String = "",
)

internal data class ContinuityFlashResult(
    val slot: BootSlot,
    val parentPartition: String,
    val imagesFlashed: Boolean,
    val reportRecorded: Boolean,
    val reportError: String? = null,
    val writeReportPath: String = "",
    val summary: String,
    val detail: String,
)

internal data class ContinuityPostRebootCheck(
    val passed: Boolean,
    val slotMatched: Boolean,
    val currentSlotLabel: String,
    val managerMatched: Boolean,
    val installedDisplay: String,
    val rootGranted: Boolean,
    val summary: String,
    val detail: String,
)

/**
 * 续态构建步骤 05 & 06：
 * - 步骤 05a：在 ExportLock 保护下复核槽位与 FinalImage 双镜像，顺序写入当前槽并整分区回读校验，不可吞异常地落盘报告并登记待重启验收；
 * - 步骤 05b：通过明确 PackageInstaller 回调安装目标验真管理器 APK，并重新查询已安装包签名与 versionCode；
 * - 步骤 06：重启返回后核对运行槽未回退、管理器版本/签名一致且 Root 真实可用，闭环后登记下一次冷启动温柔赞助提醒。
 */
internal object ContinuityFlashWorker {

    suspend fun flashImages(
        context: Context,
        sessionId: String,
        expectedSlot: BootSlot,
        request: ContinuityLaunchRequest,
        onProgress: suspend (Float, Int, String) -> Unit,
    ): ContinuityFlashResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = ContinuityWorkspace.readManifest(workspace)
            ?: error("缺少续态清单（update-manifest.json），无法执行写入。")
        check(manifest.sessionId == sessionId) { "续态清单会话不匹配，请重新执行前置步骤。" }
        check(manifest.slot.equals(expectedSlot.label, ignoreCase = true)) {
            "清单固定槽位（${manifest.slot}）与当前预期槽位（${expectedSlot.label}）不一致，已拒绝写入。"
        }

        val finalDir = ContinuityWorkspace.finalDir(workspace)
        check(finalDir.isDirectory) { "UpdateImage/FinalImage 目录不存在，请先完成步骤 04。" }

        onProgress(0.08f, 0, "正在申请工作区互斥锁并执行写前槽位与双镜像核验…")
        acquireExportLock().use {
            val currentSlot = readRunningSlot().slot ?: error("无法确认当前活动运行槽，已停止写入。")
            slotPauseReason(expectedSlot, currentSlot)?.let { error(it) }

            val parentPartition = manifest.parentVbmetaPartition.takeIf { it == "vbmeta" || it == "vbmeta_system" }
                ?: error("续态清单缺少有效归属父分区标识，请重新执行分析与重建步骤。")
            val parentFileName = FinalProductCheck.parentVbmetaFileName(parentPartition)
            val hasMain = File(finalDir, "vbmeta.img").isFile
            val hasSys = File(finalDir, "vbmeta_system.img").isFile
            check(!(hasMain && hasSys)) {
                "FinalImage 同时存在 vbmeta.img 与 vbmeta_system.img，存在混刷风险，已停止写入。"
            }

            val initBootFile = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.FINAL_DIR}/init_boot.img")
            val parentFile = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.FINAL_DIR}/$parentFileName")
            check(initBootFile.isFile && initBootFile.length() > 0L) { "FinalImage 缺少 init_boot.img" }
            check(parentFile.isFile && parentFile.length() > 0L) { "FinalImage 缺少 $parentFileName" }

            // 校验与 manifest 登记摘要一致
            val expectedMap = manifest.finalImages.associate { it.fileName to it.sha256 }
            val initSha = sha256Of(initBootFile)
            val parentSha = sha256Of(parentFile)
            check(expectedMap["init_boot.img"] == initSha && expectedMap[parentFileName] == parentSha) {
                "FinalImage 文件摘要与 update-manifest.json 不一致，已停止写入。"
            }

            // 再次交叉验签
            val key = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
            val expectedKeySha1 = AvbResign.sha1Hex(AvbResign.pubBlob(key))
            FinalProductCheck.verifyPair(parentFile, initBootFile, expectedKeySha1)

            val initHasFooter = AvbTool.readFooter(initBootFile) != null
            val targets = listOf(
                FlashTarget("init_boot", initBootFile, FinalProductCheck.node("init_boot.img", currentSlot.suffix), initSha, requireExactSize = initHasFooter),
                FlashTarget(parentPartition, parentFile, FinalProductCheck.node(parentFileName, currentSlot.suffix), parentSha, requireExactSize = false),
            )

            // 核验分区节点容量与电量
            val verifiedTargets = targets.map { t ->
                PartitionGuard.requirePower(app, t.partition)
                val cap = SuShell.run("blockdev --getsize64 ${t.node}").trim().toLongOrNull()
                    ?: error("${t.partition} 分区节点不可读（${t.node}）")
                if (t.requireExactSize) {
                    check(t.file.length() == cap) {
                        "${t.file.name} 长度（${t.file.length()} B）与分区容量（$cap B）不一致，AVB 尾部将错位，已停止。"
                    }
                } else {
                    check(t.file.length() <= cap) {
                        "${t.file.name} 长度（${t.file.length()} B）超出分区容量（$cap B），已停止。"
                    }
                }
                t.copy(capacity = cap)
            }

            // 顺序写入并逐个回读 SHA-256 校验
            val records = JSONArray()
            verifiedTargets.forEachIndexed { idx, target ->
                currentCoroutineContext().ensureActive()
                PartitionGuard.requirePower(app, target.partition)
                val progressBase = 0.25f + idx * 0.30f
                onProgress(progressBase, 1, "正在写入 ${target.partition}（${currentSlot.label} 槽）…")
                val tailZeroed = PartitionGuard.zeroTail(target.node, target.file.length(), target.capacity)
                SuShell.orThrow("dd if=${target.file.absolutePath} of=${target.node} bs=1048576 conv=fsync")
                onProgress(progressBase + 0.16f, 1, "正在回读校验 ${target.partition} 分区 SHA-256…")
                val readBack = SuShell.run("head -c ${target.file.length()} ${target.node} | sha256sum")
                    .substringBefore(' ').trim()
                check(readBack.equals(target.sha256, ignoreCase = true)) {
                    "${target.partition} 写后回读不一致（期望 ${target.sha256.take(16)}，实际 ${readBack.take(16)}），已停止！"
                }
                records.put(
                    JSONObject()
                        .put("partition", target.partition)
                        .put("node", target.node)
                        .put("file", "${ContinuityWorkspace.UPDATE_DIR}/${ContinuityWorkspace.FINAL_DIR}/${target.file.name}")
                        .put("bytes", target.file.length())
                        .put("partition_bytes", target.capacity)
                        .put("sha256", target.sha256)
                        .put("tail_zeroed_bytes", tailZeroed)
                        .put("readback_verified", true),
                )
            }

            onProgress(0.86f, 2, "双镜像写入与回读一致，正在登记续态构建报告…")

            // 不可吞异常的报告登记：若报告落盘失败，必须显式暴露为「结果待核对」
            val reportDir = File(workspace, "报告")
            val reportFile = File(reportDir, ContinuityWorkspace.WRITE_REPORT_NAME)
            var reportRecorded = false
            var reportError: String? = null
            try {
                check(reportDir.isDirectory || reportDir.mkdirs()) { "无法创建报告目录" }
                val reportJson = JSONObject()
                    .put("format", "dashroot-continuity-write-v1")
                    .put("session_id", sessionId)
                    .put("created_at_ms", System.currentTimeMillis())
                    .put("slot", currentSlot.label)
                    .put("slot_suffix", currentSlot.suffix)
                    .put("manager_id", request.spec.id)
                    .put("from_version", request.fromVersion)
                    .put("to_version", request.toVersion)
                    .put("target_version_code", request.targetVersionCode ?: -1L)
                    .put("parent_vbmeta_partition", parentPartition)
                    .put("images", records)
                val tmp = File(reportDir, ".${ContinuityWorkspace.WRITE_REPORT_NAME}.tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(reportJson.toString(2).toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                ContinuityWorkspace.publishAtomically(tmp, reportFile)
                reportRecorded = true
            } catch (err: Exception) {
                reportRecorded = false
                reportError = err.message ?: "报告落盘异常"
            }

            val updatedManifest = manifest.copy(
                writeReportPath = if (reportRecorded) reportFile.absolutePath else "",
                imagesFlashed = true,
            )
            runCatching { ContinuityWorkspace.writeManifest(workspace, updatedManifest) }

            val targetCode = request.targetVersionCode ?: -1L
            ContinuityRebootGate.markPending(
                context = app,
                sessionId = sessionId,
                slot = currentSlot,
                spec = request.spec,
                fromVersion = request.fromVersion,
                toVersion = request.toVersion,
                targetVersionCode = targetCode,
                parentPartition = parentPartition,
                writeReportPath = if (reportRecorded) reportFile.absolutePath else "",
            )

            val detail = if (reportRecorded) {
                "已将 FinalImage 中的 init_boot 与 $parentPartition 顺序写入 ${currentSlot.label} 槽并通过回读校验，写入报告已登记（报告/${ContinuityWorkspace.WRITE_REPORT_NAME}）。"
            } else {
                "双镜像已写入 ${currentSlot.label} 槽并通过回读校验，但写入报告落盘失败（$reportError），当前标记为「结果待核对」，请留意日志并完成管理器同步与重启验收。"
            }
            JournalQueue.enqueue(app) {
                it.append(
                    "续态刷入完成：${currentSlot.label} 槽(init_boot + $parentPartition)，报告登记=${if (reportRecorded) "OK" else "FAIL:$reportError"}",
                    if (reportRecorded) "CONT_FLASH_OK" else "CONT_FLASH_REPORT_WARN",
                )
            }
            onProgress(1f, 3, if (reportRecorded) "双镜像写入与回读校验完成" else "写入完成，报告登记待核对")

            ContinuityFlashResult(
                slot = currentSlot,
                parentPartition = parentPartition,
                imagesFlashed = true,
                reportRecorded = reportRecorded,
                reportError = reportError,
                writeReportPath = if (reportRecorded) reportFile.absolutePath else "",
                summary = if (reportRecorded) {
                    "${currentSlot.label} 槽双镜像已写入并回读一致"
                } else {
                    "${currentSlot.label} 槽已写入 · 报告待核对"
                },
                detail = detail,
            )
        }
    }

    /**
     * 校验已缓存的新版管理器 APK（路径、官方签名与目标 versionCode），
     * 返回通过 FileProvider 共享给系统安装器的标准前台 Intent（由 ActivityResultLauncher 启动，避免后台切回与超时）。
     */
    suspend fun prepareVerifiedApkIntent(
        context: Context,
        spec: ManagerSpec,
        targetVersionCode: Long,
        apkFile: File,
    ): Result<Intent> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        runCatching {
            check(apkFile.isFile) { "未找到已验真的新版管理器安装包文件，请重新执行修补步骤同步资源。" }
            check(ApkIdentityVerifier.verify(app, apkFile, spec, targetVersionCode)) {
                "新版管理器 APK 签名或版本校验未通过，已拒绝安装。"
            }
            verifiedApkInstallerIntent(app, apkFile)
        }
    }

    /**
     * 用户在系统安装界面完成安装并返回后，重新查询已安装包名、官方签名与 versionCode。
     */
    suspend fun verifyInstalledManager(
        context: Context,
        spec: ManagerSpec,
        targetVersionCode: Long,
    ): ContinuityApkInstallOutcome = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val after = inspectManager(app, spec)
        if (after.installedPackage == spec.officialPackage &&
            after.installedVersionCode == targetVersionCode &&
            after.signerTrusted == true
        ) {
            markManifestApkVerified(app)
            ContinuityApkInstallOutcome(
                state = ContinuityApkInstallState.VERIFIED_INSTALLED,
                message = "新版管理器已安装并通过签名复核：${after.installedDisplay}。",
                installedDisplay = after.installedDisplay,
            )
        } else {
            ContinuityApkInstallOutcome(
                state = ContinuityApkInstallState.USER_CANCELLED,
                message = "当前检测到已装版本为 ${after.installedDisplay}，尚未升级至目标版本（versionCode=$targetVersionCode）。请点击「确认」完成覆盖安装后再点「检查」。",
                installedDisplay = after.installedDisplay,
            )
        }
    }

    /**
     * 步骤 06（设备重启返回后的真实闭环验收）：
     * 核对运行槽未回退、管理器版本与官方签名一致、DashRoot 真实 uid=0 Root 可用。
     */
    suspend fun verifyPostReboot(
        context: Context,
        pending: ContinuityPendingReboot,
    ): ContinuityPostRebootCheck = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val spec = ManagerCatalog.findById(pending.managerId) ?: ManagerCatalog.default
        val runningSlot = readRunningSlot().slot
        val slotMatched = runningSlot != null && runningSlot.label.equals(pending.expectedSlot, ignoreCase = true)
        val inspection = inspectManager(app, spec)
        val managerMatched = inspection.installedPackage == pending.targetPackage &&
            inspection.signerTrusted == true &&
            (pending.targetVersionCode <= 0L || inspection.installedVersionCode == pending.targetVersionCode)
        val rootState = ContinuityEnvChecker.probeSilentRoot(timeoutMs = 5_000L)
        val rootGranted = rootState == ContinuityRootState.GRANTED
        val passed = slotMatched && managerMatched && rootGranted

        val issues = buildList {
            if (!slotMatched) add("运行槽位不匹配（预期 ${pending.expectedSlot} 槽，当前 ${runningSlot?.label ?: "未知"} 槽）")
            if (!managerMatched) add("管理器版本或签名未匹配目标（当前：${inspection.installedDisplay}）")
            if (!rootGranted) add("DashRoot 暂未通过真实 uid=0 Root 复核（状态：$rootState）")
        }
        val summary = if (passed) {
            "续态构建验收通过 · ${runningSlot!!.label} 槽 · ${inspection.installedDisplay}"
        } else {
            "续态构建重启验收未全部通过"
        }
        val detail = if (passed) {
            "已核对设备稳定运行于 ${runningSlot!!.label} 槽（未发生槽位回退），${inspection.installedDisplay} 官方签名与目标版本一致，且 DashRoot 真实 Root 能力可用。"
        } else {
            "发现以下待核查项：${issues.joinToString("；")}。InitialImage 与 FinalImage 已完整保留，未做自动清理。"
        }
        ContinuityPostRebootCheck(
            passed = passed,
            slotMatched = slotMatched,
            currentSlotLabel = runningSlot?.label ?: "未知",
            managerMatched = managerMatched,
            installedDisplay = inspection.installedDisplay,
            rootGranted = rootGranted,
            summary = summary,
            detail = detail,
        )
    }

    /** 重启验收通过且经用户确认后执行闭环收尾与赞助提示登记。 */
    fun completePostRebootClosure(context: Context) {
        val app = context.applicationContext
        ContinuityRebootGate.clear(app)
        runCatching {
            val workspace = WorkspacePaths.root()
            if (workspace.isDirectory) {
                ContinuityWorkspace.cleanupByState(workspace, ContinuityCleanupState.VERIFIED_COMPLETE)
            }
        }
        SupportPromptStore.armPendingAfterContinuity(app)
        JournalQueue.enqueue(app) { it.append("续态构建重启后验收通过并完成闭环", "CONT_VERIFY_OK") }
    }

    private fun markManifestApkVerified(app: Context) {
        runCatching {
            val workspace = WorkspacePaths.prepare(app)
            val current = ContinuityWorkspace.readManifest(workspace) ?: return@runCatching
            ContinuityWorkspace.writeManifest(workspace, current.copy(apkInstalledVerified = true))
        }
    }

    private data class FlashTarget(
        val partition: String,
        val file: File,
        val node: String,
        val sha256: String,
        val requireExactSize: Boolean,
        val capacity: Long = 0L,
    )
}
