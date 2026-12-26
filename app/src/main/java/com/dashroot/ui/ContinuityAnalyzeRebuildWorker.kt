package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** 四态 boot.img 内核工作模式判定（绝不误杀已装本工具 KPM 的 LKM 用户）。 */
internal enum class ContinuityKernelMode {
    SUPPORTED_LKM_STOCK,
    KNOWN_KPM_PATCHED,
    UNSUPPORTED_GKI_THIRD_PARTY,
    UNKNOWN_KERNEL_SOURCE,
}

internal data class BootKernelEvidence(
    val bootUnpacked: Boolean,
    val kernelConfigText: String?,
    val kptoolsListText: String?,
    val bootSha256: String,
    val recordedKpmResignSha256: String?,
    val avbSignedByTestkey: Boolean,
    val avbValid: Boolean,
    val inspectionError: String? = null,
)

internal data class BootKernelAssessment(
    val mode: ContinuityKernelMode,
    val summary: String,
    val detail: String,
)

internal data class ContinuityAnalyzeResult(
    val passed: Boolean,
    val blockedByGki: Boolean = false,
    val parentPartition: String = "",
    val initBootHasFooter: Boolean = true,
    val kernelAssessment: BootKernelAssessment,
    val finalImages: List<ContinuityImageEntry> = emptyList(),
    val summary: String,
    val detail: String,
)

/**
 * 续态构建步骤 04：分析与重建校验
 * - 零版本号硬编码：完全按 InitialImage 的 AVB 结构与描述符实况动态判定 HASH(init_boot) 归属（vbmeta 或 vbmeta_system）；
 * - 四态 boot.img 内核模式排查：精准拦截第三方 GKI 工作模式内核，同时完整放行本工具 KPM 链式重签的 LKM 用户；
 * - 互斥重建并双镜像校验输出至 TempFiles/UpdateImage/FinalImage。
 */
internal object ContinuityAnalyzeRebuildWorker {

    /**
     * 纯逻辑：根据 boot.img 解包内核配置、kptools 状态、本工具 KPM 登记摘要与 AVB 状态，
     * 严格区分四态内核模式（便于单测完整覆盖）。
     */
    fun classifyBootKernelMode(evidence: BootKernelEvidence): BootKernelAssessment {
        if (!evidence.bootUnpacked || !evidence.inspectionError.isNullOrBlank()) {
            return BootKernelAssessment(
                mode = ContinuityKernelMode.UNKNOWN_KERNEL_SOURCE,
                summary = "无法解析 boot.img 内核来源",
                detail = evidence.inspectionError?.takeIf { it.isNotBlank() }
                    ?: "InitialImage/boot.img 解包或结构核查失败，已保守暂停续态构建。",
            )
        }

        val cfg = evidence.kernelConfigText.orEmpty()
        val listText = evidence.kptoolsListText.orEmpty()

        // 1) 检查内核是否直接编译内嵌了第三方 KernelSU / GKI 内核模式（区别于 LKM 模式）
        val hasBuiltInKsu = Regex("""(?m)^\s*CONFIG_KSU\s*=\s*y\s*$""").containsMatchIn(cfg)
        val hasKsuLkm = Regex("""(?m)^\s*CONFIG_KSU_LKM\s*=\s*y\s*$""").containsMatchIn(cfg)
        val hasBuiltInSusfs = Regex("""(?m)^\s*CONFIG_KSU_SUSFS\s*=\s*y\s*$""").containsMatchIn(cfg)
        val hasKsuDebugBuiltIn = Regex("""(?m)^\s*CONFIG_KSU_DEBUG\s*=\s*y\s*$""").containsMatchIn(cfg)
        val hasThirdPartyKsuInKernel = (hasBuiltInKsu && !hasKsuLkm) || hasBuiltInSusfs || hasKsuDebugBuiltIn

        if (hasThirdPartyKsuInKernel) {
            return BootKernelAssessment(
                mode = ContinuityKernelMode.UNSUPPORTED_GKI_THIRD_PARTY,
                summary = "检测到第三方 GKI 内核工作模式",
                detail = "在 InitialImage/boot.img 内核配置中检测到内嵌式 KernelSU/GKI 特征（非 LKM 工作模式），续态构建不支持 GKI 工作模式的升级，已主动中止。",
            )
        }

        // 2) 检查是否命中本工具 KPM（KPatch-Next）修补记录或受信任 KPM 特征（绝不误杀已装 KPM 的 LKM 用户）
        val kpmReportMatches = !evidence.recordedKpmResignSha256.isNullOrBlank() &&
            evidence.recordedKpmResignSha256.equals(evidence.bootSha256, ignoreCase = true)
        val kptoolsPatched = listText.isNotBlank() && KpmPatchPolicy.isKernelPatched(listText)

        if (kpmReportMatches) {
            if (!evidence.avbValid || !evidence.avbSignedByTestkey) {
                return BootKernelAssessment(
                    mode = ContinuityKernelMode.UNKNOWN_KERNEL_SOURCE,
                    summary = "KPM 记录匹配但 AVB 链式签名状态异常",
                    detail = "boot.img 命中历史 KPM 摘要，但当前 AVB 签名验真未通过，为防误刷已保守暂停。",
                )
            }
            return BootKernelAssessment(
                mode = ContinuityKernelMode.KNOWN_KPM_PATCHED,
                summary = "已识别本工具 KPM（KPatch-Next）链式内核",
                detail = "boot.img 与本工具 KPM 链式重签记录（kpm-resign.json）及 testkey 公钥完全一致，属于受支持的 LKM + KPM 环境，已兼容放行。",
            )
        }

        if (kptoolsPatched) {
            if (evidence.avbValid && evidence.avbSignedByTestkey && cfg.isNotBlank()) {
                return BootKernelAssessment(
                    mode = ContinuityKernelMode.KNOWN_KPM_PATCHED,
                    summary = "已识别 testkey 链式签名的 KPM 修补内核",
                    detail = "boot.img 携带 KPatch-Next 注入标记且由本工具 testkey 链式签名、内核配置无第三方 GKI 内嵌，兼容放行。",
                )
            }
            return BootKernelAssessment(
                mode = ContinuityKernelMode.UNSUPPORTED_GKI_THIRD_PARTY,
                summary = "检测到未知来源的第三方已修补内核",
                detail = "boot.img 已被未知第三方工具修改且不匹配本工具 KPM 链式签名记录，为保障设备启动安全，拒绝继续升级。",
            )
        }

        // 3) 若既未拿到任何内核配置又无 AVB 校验依据，保守判定未知来源
        if (cfg.isBlank() || !evidence.avbValid) {
            return BootKernelAssessment(
                mode = ContinuityKernelMode.UNKNOWN_KERNEL_SOURCE,
                summary = "内核配置或 AVB 签名证据不足",
                detail = "未能完整确认 InitialImage/boot.img 的内核配置与签名状态，出于保守安全策略已暂停继续。",
            )
        }

        // 4) 标准原厂 LKM 内核
        return BootKernelAssessment(
            mode = ContinuityKernelMode.SUPPORTED_LKM_STOCK,
            summary = "已确认受支持的 LKM 原厂内核环境",
            detail = "InitialImage/boot.img 结构完整且未检测到第三方 GKI 内核特征，符合 LKM 续态升级条件。",
        )
    }

    suspend fun analyzeAndRebuild(
        context: Context,
        sessionId: String,
        request: ContinuityLaunchRequest,
        onProgress: suspend (Float, Int, String) -> Unit,
    ): ContinuityAnalyzeResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = ContinuityWorkspace.readManifest(workspace)
            ?: error("缺少续态清单（update-manifest.json），请先完成前置步骤。")
        check(manifest.sessionId == sessionId) { "续态工作区清单会话不一致，请重新执行前置步骤。" }

        val initialVbmeta = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/vbmeta.img")
        val initialVbmetaSys = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/vbmeta_system.img")
        val initialInitBoot = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/init_boot.img")
        val initialBoot = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/boot.img")
        val patchedInitBoot = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.UPDATED_DIR}/init_boot.img")

        check(initialVbmeta.isFile && initialVbmeta.length() > 0L) { "缺少 UpdateImage/InitialImage/vbmeta.img" }
        check(initialInitBoot.isFile && initialInitBoot.length() > 0L) { "缺少 UpdateImage/InitialImage/init_boot.img" }
        check(initialBoot.isFile && initialBoot.length() > 0L) { "缺少 UpdateImage/InitialImage/boot.img" }
        check(patchedInitBoot.isFile && patchedInitBoot.length() > 0L) { "缺少 UpdateImage/UpdatedImage/init_boot.img，请先完成步骤 03。" }
        if (manifest.patchedInitBootSha256.length == 64) {
            check(sha256Of(patchedInitBoot) == manifest.patchedInitBootSha256) {
                "UpdatedImage/init_boot.img 与清单摘要不一致，请重新执行修补步骤。"
            }
        }

        // 1) 零版本号硬编码：动态定位 HASH(init_boot) 归属父分区（vbmeta 或 vbmeta_system）
        onProgress(0.14f, 0, "正在分析 InitialImage，动态判定 init_boot 描述符归属父分区…")
        val parentPartition = AospTrustProbe.detectInitBootOwner(initialVbmeta, initialVbmetaSys.takeIf { it.isFile })
        val parentSource = if (parentPartition == "vbmeta_system") initialVbmetaSys else initialVbmeta
        val parentOutName = FinalProductCheck.parentVbmetaFileName(parentPartition)
        val obsoleteParentName = if (parentPartition == "vbmeta_system") "vbmeta.img" else "vbmeta_system.img"
        check(parentSource.isFile && parentSource.length() > 0L) {
            "缺少归属父分区镜像：InitialImage/$parentOutName"
        }

        val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keyBlob = AvbResign.pubBlob(key)
        val keySha1 = AvbResign.sha1Hex(keyBlob)

        if (parentPartition == "vbmeta_system") {
            val sysChains = AvbTool.descriptors(initialVbmeta).filter { it.tag == 4 && it.partitionName == "vbmeta_system" }
            check(sysChains.size == 1 && MessageDigest.isEqual(sysChains.single().publicKey, keyBlob)) {
                "顶层 vbmeta 中 CHAIN(vbmeta_system) 公钥与内置 testkey 不一致，无法安全重签 vbmeta_system。"
            }
        }

        // 2) 分析 InitialImage/boot.img 核查内核模式（防误杀 KPM 用户，精准拦截 GKI 第三方内核）
        currentCoroutineContext().ensureActive()
        onProgress(0.36f, 1, "正在分析 InitialImage/boot.img 内核配置与 KPM 兼容记录…")
        val kernelEvidence = inspectInitialBootKernel(app, workspace, initialBoot, keySha1)
        val kernelAssessment = classifyBootKernelMode(kernelEvidence)

        when (kernelAssessment.mode) {
            ContinuityKernelMode.UNSUPPORTED_GKI_THIRD_PARTY -> {
                JournalQueue.enqueue(app) { it.append("续态分析拦截：${kernelAssessment.summary}", "CONT_GKI_REJECT") }
                return@withContext ContinuityAnalyzeResult(
                    passed = false,
                    blockedByGki = true,
                    parentPartition = parentPartition,
                    kernelAssessment = kernelAssessment,
                    summary = kernelAssessment.summary,
                    detail = kernelAssessment.detail,
                )
            }
            ContinuityKernelMode.UNKNOWN_KERNEL_SOURCE -> {
                JournalQueue.enqueue(app) { it.append("续态分析暂停：${kernelAssessment.summary}", "CONT_KERNEL_UNKNOWN") }
                return@withContext ContinuityAnalyzeResult(
                    passed = false,
                    blockedByGki = false,
                    parentPartition = parentPartition,
                    kernelAssessment = kernelAssessment,
                    summary = kernelAssessment.summary,
                    detail = kernelAssessment.detail,
                )
            }
            ContinuityKernelMode.SUPPORTED_LKM_STOCK, ContinuityKernelMode.KNOWN_KPM_PATCHED -> Unit
        }

        // 3) 重建 init_boot 与实际归属父分区（A15/A16 带 Footer 与 A17 无尾部自动分流）
        currentCoroutineContext().ensureActive()
        onProgress(0.62f, 2, "内核核验通过，正在重建 init_boot 与 $parentOutName…")

        val stagingDir = ContinuityWorkspace.sessionStagingDir(workspace, "$sessionId-rebuild")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        check(stagingDir.mkdirs()) { "无法创建重建暂存目录" }

        try {
            val initialHasFooter = AvbTool.readFooter(initialInitBoot) != null
            val patchedHasFooter = AvbTool.readFooter(patchedInitBoot) != null
            val preserveFooterless = !initialHasFooter && !patchedHasFooter

            val parentDescsBefore = AvbTool.descriptors(parentSource)
            val origInitDesc = parentDescsBefore.firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
                ?: error("InitialImage/$parentOutName 缺少原始 HASH(init_boot) 描述符")

            val stagedInitBoot = File(stagingDir, "init_boot.img")
            val overrideInitDescs: List<AvbTool.Desc>

            if (preserveFooterless) {
                val alignedLen = AvbTool.prepareFooterlessImage(patchedInitBoot, stagedInitBoot, initialInitBoot.length())
                val hashAlg = origInitDesc.hashAlgorithm.ifBlank { "sha256" }
                val salt = if (origInitDesc.salt.isNotEmpty()) origInitDesc.salt else ByteArray(32).also { SecureRandom().nextBytes(it) }
                val newDigest = AvbTool.streamDigest(stagedInitBoot, alignedLen, hashAlg, salt)
                val newRaw = AvbTool.encodeHashDescriptor("init_boot", alignedLen, hashAlg, salt, newDigest)
                overrideInitDescs = listOf(
                    AvbTool.Desc().apply {
                        tag = 2
                        raw = newRaw
                        partitionName = "init_boot"
                        imageSize = alignedLen
                        this.salt = salt
                        digest = newDigest
                        hashAlgorithm = hashAlg
                    },
                )
            } else {
                copyStream(patchedInitBoot, stagedInitBoot)
                val initHdr = readAvbHeader(patchedInitBoot) ?: readAvbHeader(initialInitBoot)
                    ?: error("init_boot.img 缺少 AVB 头部结构，无法重建尾部")
                val initSalt = AvbTool.descriptors(patchedInitBoot)
                    .firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
                    ?.salt?.takeIf { it.isNotEmpty() }
                    ?: origInitDesc.salt.takeIf { it.isNotEmpty() }
                    ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
                val initProps = AvbTool.descriptors(patchedInitBoot).filter { it.tag == 0 }.map { it.raw }
                AvbTool.addHashFooter(
                    stagedInitBoot,
                    initialInitBoot.length(),
                    "init_boot",
                    initHdr.algo,
                    key,
                    initHdr.rollback,
                    initSalt,
                    initProps,
                )
                overrideInitDescs = AvbTool.descriptors(stagedInitBoot).filter { it.tag == 2 && it.partitionName == "init_boot" }
            }

            val parentHdr = readAvbHeader(parentSource) ?: error("InitialImage/$parentOutName 不是有效的 AVB 镜像")
            val minPadSize = parentSource.length().coerceIn(AvbTool.BLOCK.toLong(), 1024L * 1024L).toInt()
            val rebuiltParentBlob = AvbTool.buildVbmetaMergingDescriptors(
                baseVbmeta = parentSource,
                overrideDescriptors = overrideInitDescs,
                key = key,
                algId = parentHdr.algo,
                rollbackIndex = parentHdr.rollback,
                flags = parentHdr.flags,
                rollbackIndexLocation = parentHdr.rollbackIndexLocation,
                requiredMinor = parentHdr.requiredMinor,
                minPaddedSize = minPadSize,
            )
            val stagedParent = File(stagingDir, parentOutName)
            AvbTool.writeFile(stagedParent, rebuiltParentBlob)

            // 交叉成对验真
            currentCoroutineContext().ensureActive()
            onProgress(0.86f, 2, "正在执行最终双镜像交叉验签与互斥发布…")
            check(AvbResign.verify(stagedParent)) { "重建后的 $parentOutName 验签未通过" }
            val describedLen = FinalProductCheck.verifyPair(stagedParent, stagedInitBoot, keySha1)
            check(describedLen > 0L) { "init_boot 描述长度异常" }

            val initFinalSha = sha256Of(stagedInitBoot)
            val parentFinalSha = sha256Of(stagedParent)

            // 互斥清理 FinalImage 中不归属的父分区文件，杜绝混刷变砖
            val obsoleteFile = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.FINAL_DIR}/$obsoleteParentName")
            if (obsoleteFile.exists()) {
                check(obsoleteFile.delete()) { "无法清理互斥旧父分区文件：$obsoleteParentName" }
            }
            val finalInitOut = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.FINAL_DIR}/init_boot.img")
            val finalParentOut = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.FINAL_DIR}/$parentOutName")
            ContinuityWorkspace.publishAtomically(stagedInitBoot, finalInitOut)
            ContinuityWorkspace.publishAtomically(stagedParent, finalParentOut)

            val finalEntries = listOf(
                ContinuityImageEntry("init_boot", "init_boot.img", finalInitOut.length(), initFinalSha),
                ContinuityImageEntry(parentPartition, parentOutName, finalParentOut.length(), parentFinalSha),
            )
            val updatedManifest = manifest.copy(
                parentVbmetaPartition = parentPartition,
                kernelModeVerdict = kernelAssessment.mode.name,
                initBootHasFooter = !preserveFooterless,
                finalImages = finalEntries,
            )
            ContinuityWorkspace.writeManifest(workspace, updatedManifest)

            val topoLabel = if (preserveFooterless) "无尾部拓扑（A17）" else "AVB 尾部拓扑"
            val detail = "描述符归属：$parentPartition（$topoLabel）；内核核验：${kernelAssessment.summary}；已互斥输出 init_boot.img（${finalInitOut.length()} B）与 $parentOutName（${finalParentOut.length()} B）至 TempFiles/UpdateImage/FinalImage 并通过交叉验签。请确认后进入刷入步骤。"
            JournalQueue.enqueue(app) { it.append("续态分析与重建完成：父分区=$parentPartition，内核=${kernelAssessment.mode}，双镜像写入 UpdateImage/FinalImage", "CONT_REBUILD_OK") }
            onProgress(1f, 3, "分析、内核核验与双镜像重建全部完成")

            ContinuityAnalyzeResult(
                passed = true,
                parentPartition = parentPartition,
                initBootHasFooter = !preserveFooterless,
                kernelAssessment = kernelAssessment,
                finalImages = finalEntries,
                summary = "归属 $parentPartition · FinalImage 双镜像已验真",
                detail = detail,
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun inspectInitialBootKernel(
        app: Context,
        workspace: File,
        initialBoot: File,
        expectedKeySha1: String,
    ): BootKernelEvidence {
        val bootSha = sha256Of(initialBoot)
        val recordedKpmSha = runCatching {
            val reportFile = File(File(workspace, "报告"), KpmResignWorker.REPORT_NAME)
            if (reportFile.isFile) {
                JSONObject(reportFile.readText(Charsets.UTF_8)).optString("output_sha256").trim().takeIf { it.length == 64 }
            } else null
        }.getOrNull()

        val avbInfo = runCatching { AvbResign.inspect(initialBoot) }.getOrNull()
        val avbValid = avbInfo != null && avbInfo.avb && runCatching { AvbResign.verify(initialBoot) }.getOrDefault(false)
        val signedByTestkey = avbInfo != null && avbInfo.signed && avbInfo.keySha1.equals(expectedKeySha1, ignoreCase = true)

        val nativeDir = File(app.applicationInfo.nativeLibraryDir)
        val magiskboot = File(nativeDir, KpmAssets.LIB_MAGISKBOOT)
        val kptools = File(nativeDir, KpmAssets.LIB_KPTOOLS)
        if (!magiskboot.isFile || !magiskboot.canExecute() || !kptools.isFile || !kptools.canExecute()) {
            return BootKernelEvidence(
                bootUnpacked = false,
                kernelConfigText = null,
                kptoolsListText = null,
                bootSha256 = bootSha,
                recordedKpmResignSha256 = recordedKpmSha,
                avbSignedByTestkey = signedByTestkey,
                avbValid = avbValid,
                inspectionError = "内置镜像分析组件缺失或不可执行，无法核查 boot.img 内核来源。",
            )
        }

        val workDir = File(app.cacheDir, "continuity-boot-inspect-${System.currentTimeMillis()}")
        if (workDir.exists()) workDir.deleteRecursively()
        workDir.mkdirs()
        return try {
            val copy = File(workDir, "boot.img")
            copyStream(initialBoot, copy)
            val unpack = execTool(listOf(magiskboot.absolutePath, "unpack", copy.absolutePath), workDir, 45_000L)
            val kernel = File(workDir, "kernel")
            if (unpack.exitCode != 0 || !kernel.isFile || kernel.length() <= 0L) {
                return BootKernelEvidence(
                    bootUnpacked = false,
                    kernelConfigText = null,
                    kptoolsListText = null,
                    bootSha256 = bootSha,
                    recordedKpmResignSha256 = recordedKpmSha,
                    avbSignedByTestkey = signedByTestkey,
                    avbValid = avbValid,
                    inspectionError = "无法解包 InitialImage/boot.img 提取 kernel（exit=${unpack.exitCode}）。",
                )
            }
            val cfg = execTool(listOf(kptools.absolutePath, "-i", kernel.absolutePath, "-f"), workDir, 30_000L)
            val list = execTool(listOf(kptools.absolutePath, "-i", kernel.absolutePath, "-l"), workDir, 20_000L)
            BootKernelEvidence(
                bootUnpacked = true,
                kernelConfigText = if (cfg.exitCode == 0) cfg.output else null,
                kptoolsListText = if (list.exitCode == 0) list.output else null,
                bootSha256 = bootSha,
                recordedKpmResignSha256 = recordedKpmSha,
                avbSignedByTestkey = signedByTestkey,
                avbValid = avbValid,
                inspectionError = if (cfg.exitCode != 0 && list.exitCode != 0) "kptools 无法读取内核配置与状态" else null,
            )
        } catch (e: Exception) {
            BootKernelEvidence(
                bootUnpacked = false,
                kernelConfigText = null,
                kptoolsListText = null,
                bootSha256 = bootSha,
                recordedKpmResignSha256 = recordedKpmSha,
                avbSignedByTestkey = signedByTestkey,
                avbValid = avbValid,
                inspectionError = "boot.img 内核分析异常：${e.message ?: "未知错误"}",
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    private data class ToolOut(val exitCode: Int, val output: String)

    private fun execTool(argv: List<String>, workDir: File, timeoutMs: Long): ToolOut {
        val proc = ProcessBuilder(argv).directory(workDir).redirectErrorStream(true).start()
        val buf = StringBuilder()
        val reader = Thread {
            runCatching {
                proc.inputStream.bufferedReader().use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        synchronized(buf) { buf.append(line).append('\n') }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            proc.destroyForcibly()
            reader.join(500)
            return ToolOut(-1, "timeout")
        }
        reader.join(1000)
        return ToolOut(proc.exitValue(), synchronized(buf) { buf.toString() })
    }

    private data class ParsedAvbHdr(
        val algo: Int,
        val rollback: Long,
        val flags: Int,
        val rollbackIndexLocation: Int,
        val requiredMinor: Int,
    )

    private fun readAvbHeader(file: File): ParsedAvbHdr? = runCatching {
        RandomAccessFile(file, "r").use { rf ->
            val loc = AvbResign.locate(rf) ?: return null
            val h = AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256))
            ParsedAvbHdr(
                algo = h.algo,
                rollback = h.rollback,
                flags = h.flags,
                rollbackIndexLocation = h.rollbackIndexLocation,
                requiredMinor = h.requiredMinor,
            )
        }
    }.getOrNull()

    private fun copyStream(src: File, dst: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
                output.fd.sync()
            }
        }
    }
}
