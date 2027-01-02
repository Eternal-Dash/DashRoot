package com.dashroot.ui

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class MoreAccess(val headline: String, val hint: String) {
    CHECKING("正在检查运行状态", "正在核对 DashRoot 授权"),
    NO_ACTIVE_ROOT("未检测到活跃 Root / 未被授权", "未 Root 请先创生构建；已有 Root 请先在管理器授权"),
    UNAUTHORIZED("未授权 Root", "请在管理器中为 DashRoot 授权"),
    UNVERIFIED("暂时无法确认", "请重新检查 Root 状态"),
    UNSUPPORTED("当前管理器待确认", "请在下方确认当前方案"),
    GRANTED("已授权", "Root 授权可用"),
}

internal data class MoreAccessSnapshot(
    val rootState: ContinuityRootState = ContinuityRootState.UNCHECKED,
    val activeEvidence: Boolean = false,
    val inspectionsByKind: Map<ManagerKind, ManagerInspection> = emptyMap(),
    val automatic: ManagerDetection = ManagerDetection(),
    val manualKind: ManagerKind? = null,
    val suVersionCode: Long? = null,
) {
    private val detection = when {
        rootState != ContinuityRootState.GRANTED -> ManagerDetection()
        manualKind != null -> ManagerDetection(manualKind, DetectionSource.MANUAL_OVERRIDE)
        else -> automatic
    }
    val detectedKind get() = detection.kind
    val detectionSource get() = detection.source
    val activeKindConfirmed get() = detection.confirmed
    val installedInspection = detectedKind?.let(inspectionsByKind::get)
    val inspection get() = installedInspection
    val access = MoreAccessPolicy.evaluate(rootState, activeEvidence, installedInspection != null)
    val allowed get() = access == MoreAccess.GRANTED && installedInspection != null
    // 手动纠正只决定展示与对照对象，不能单独作为写入凭据。
    val identityVerified get() = allowed && automatic.confirmed && automatic.kind == detectedKind &&
        installedInspection?.signerTrusted == true
}

internal object MoreAccessPolicy {
    // Package presence alone cannot establish an active service or an authorization.
    fun evaluate(probe: ContinuityRootState, activeEvidence: Boolean, knownManager: Boolean): MoreAccess =
        when (probe) {
            ContinuityRootState.UNCHECKED -> MoreAccess.CHECKING
            ContinuityRootState.GRANTED -> if (knownManager) MoreAccess.GRANTED else MoreAccess.UNSUPPORTED
            ContinuityRootState.USER_DENIED -> MoreAccess.UNAUTHORIZED
            ContinuityRootState.NEEDS_AUTH -> if (activeEvidence) MoreAccess.UNAUTHORIZED else MoreAccess.NO_ACTIVE_ROOT
            ContinuityRootState.TIMED_OUT, ContinuityRootState.CHECK_FAILED -> MoreAccess.UNVERIFIED
        }

    // 兼容旧的单行版本解析接口。通用前缀不参与实时分支裁决。
    fun manager(version: String): ManagerKind? {
        val kinds = ManagerIdentityPolicy.signatures(version)
        if (kinds.isNotEmpty()) return kinds.singleOrNull()
        val name = version.trim().lowercase()
        return ManagerKind.KERNELSU.takeIf { name.startsWith("ksud ") || name.startsWith("kernelsu ") }
    }

    suspend fun inspect(context: Context): MoreAccessSnapshot = withContext(Dispatchers.IO) {
        val probe = readIdentity()
        if (probe.probe != ContinuityRootState.GRANTED) {
            val active = probe.probe == ContinuityRootState.NEEDS_AUTH && runCatching {
                File("/proc/modules").useLines { lines -> lines.any { it.startsWith("kernelsu ") } }
            }.getOrDefault(false)
            return@withContext MoreAccessSnapshot(probe.probe, active)
        }
        val manual = ManagerIdentityOverridePrefs.resolve(context, probe.suVersionCode)
        val inspections = ManagerCatalog.enabledSpecs.associate { it.kind to inspectManager(context, it) }
        // 部分版本的 get-manager 只返回 UID。仅查询该 UID，避免遍历目录和额外 su。
        val identity = probe.managerUid?.let { uid ->
            val packages = runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
            probe.copy(uidPackages = packages?.toSet().orEmpty())
        } ?: probe
        val detection = ManagerIdentityPolicy.detect(inspections.values, identity) {
            matchingHashes(context, inspections.values, identity.ksudSha256)
        }
        MoreAccessSnapshot(
            rootState = probe.probe,
            inspectionsByKind = inspections,
            automatic = detection,
            manualKind = manual?.kind,
            suVersionCode = identity.suVersionCode,
        )
    }

    internal data class RootIdentityProbe(
        val probe: ContinuityRootState,
        val suVersionCode: Long? = null,
        val suVersionText: String = "",
        val versionLine: String = "",
        val helpLine: String = "",
        val ksudSha256: String? = null,
        val runtimeHint: String = "",
        val managerUid: Int? = null,
        val uidPackages: Set<String> = emptySet(),
    )

    internal fun matchActiveCandidate(
        installedList: List<ManagerInspection>,
        identity: RootIdentityProbe,
        hashMatchedKind: ManagerKind? = null,
    ): ManagerInspection? {
        val detection = ManagerIdentityPolicy.detect(installedList, identity) { setOfNotNull(hashMatchedKind) }
        return installedList.singleOrNull { it.spec.kind == detection.kind }
    }

    private fun matchingHashes(
        context: Context,
        inspections: Collection<ManagerInspection>,
        hash: String?,
    ): Set<ManagerKind> {
        if (hash == null) return emptySet()
        return inspections.filter { it.signerTrusted == true }.mapNotNull { inspection ->
            val found = AndroidKsudLocator.locate(
                context, inspection.spec, KsudPolicy.INSTALLED_ONLY,
            ) as? KsudResolution.Found
            inspection.spec.kind.takeIf { found?.located?.sha256.equals(hash, ignoreCase = true) }
        }.toSet()
    }

    /**
     * 使用带显式字段前缀的单次只读 `su -c` 探测，彻底避免某条命令输出为空导致的行号错位。
     * 同时采集实时内核版本码（su -V）、分支描述（su -v）、ksud 版本与 SHA-256 及管理器 UID 线索。
     */
    internal fun parseTaggedProbeOutput(exitCode: Int, lines: List<String>): RootIdentityProbe {
        var uid: String? = null
        var suCode: Long? = null
        var suVer = ""
        var ksudVer = ""
        var ksudHelp = ""
        var ksudSha: String? = null
        val hints = mutableListOf<String>()

        for (raw in lines) {
            val line = raw.trim()
            when {
                line.startsWith("UID=") -> {
                    if (uid != null) return RootIdentityProbe(ContinuityRootState.CHECK_FAILED)
                    uid = line.removePrefix("UID=").trim()
                }
                line.startsWith("SU_V=") -> {
                    val v = line.removePrefix("SU_V=").trim()
                    suCode = v.toLongOrNull()?.takeIf { it > 0 }
                }
                line.startsWith("SU_VER=") -> suVer = line.removePrefix("SU_VER=").trim()
                line.startsWith("KSUD_VER=") -> ksudVer = line.removePrefix("KSUD_VER=").trim()
                line.startsWith("KSUD_HELP=") -> ksudHelp = line.removePrefix("KSUD_HELP=").trim()
                line.startsWith("KSUD_SHA=") -> {
                    ksudSha = line.removePrefix("KSUD_SHA=").trim().lowercase()
                        .takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                }
                line.startsWith("HINT=") -> {
                    line.removePrefix("HINT=").trim().takeIf { it.isNotEmpty() }?.let { hints += it }
                }
            }
        }

        return if (isRootIdentity(exitCode, uid.orEmpty())) {
            RootIdentityProbe(
                probe = ContinuityRootState.GRANTED,
                suVersionCode = suCode,
                suVersionText = suVer,
                versionLine = ksudVer,
                helpLine = ksudHelp,
                ksudSha256 = ksudSha,
                runtimeHint = hints.joinToString(" "),
                managerUid = hints.singleOrNull()?.let {
                    Regex("""(?i)(?:(?:manager[ _-]?)?uid\s*[:=]\s*)?(\d+)""")
                        .matchEntire(it)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { uid -> uid > 0 }
                },
            )
        } else if (exitCode == 1 || exitCode == 13 || exitCode == 126) {
            RootIdentityProbe(ContinuityRootState.USER_DENIED)
        } else {
            RootIdentityProbe(ContinuityRootState.CHECK_FAILED)
        }
    }

    private fun readIdentity(): RootIdentityProbe {
        val cmd = buildString {
            append("echo \"UID=\$(id -u)\"; ")
            append("SV=\$(su -V 2>/dev/null | head -n 1); echo \"SU_V=\$SV\"; ")
            append("SVER=\$(su -v 2>/dev/null | head -n 1); echo \"SU_VER=\$SVER\"; ")
            append("K=\"\"; ")
            append("if [ -x /data/adb/ksud ]; then K=/data/adb/ksud; ")
            append("elif [ -x /data/adb/ksu/bin/ksud ]; then K=/data/adb/ksu/bin/ksud; fi; ")
            append("if [ -n \"\$K\" ]; then ")
            append("echo \"KSUD_VER=\$(\"\$K\" --version 2>/dev/null | head -n 1)\"; ")
            append("echo \"KSUD_HELP=\$(\"\$K\" boot-patch --help 2>/dev/null | head -n 1)\"; ")
            append("echo \"KSUD_SHA=\$(sha256sum \"\$K\" 2>/dev/null | awk '{print \$1}')\"; ")
            append("echo \"HINT=\$(\"\$K\" debug get-manager 2>/dev/null | head -n 1)\"; ")
            append("fi")
        }
        val process = try {
            ProcessBuilder("su", "-c", cmd).start()
        } catch (e: IOException) {
            val missing = e.message?.contains("error=2,") == true || e.message?.contains("ENOENT") == true
            return RootIdentityProbe(if (missing) ContinuityRootState.NEEDS_AUTH else ContinuityRootState.CHECK_FAILED)
        }
        return try {
            if (!process.waitFor(1800, TimeUnit.MILLISECONDS)) return RootIdentityProbe(ContinuityRootState.TIMED_OUT)
            val lines = process.inputStream.bufferedReader().readLines()
            val exit = process.exitValue()
            parseTaggedProbeOutput(exit, lines)
        } catch (_: IOException) {
            RootIdentityProbe(ContinuityRootState.CHECK_FAILED)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.inputStream.close()
            process.errorStream.close()
            process.outputStream.close()
        }
    }
}

/** A larger version number cannot override the repository verdict or a failed package check. */
internal fun canOfferManagerUpdate(
    state: ManagerUpdateState,
    installed: ManagerInspection?,
    verification: ApkVerification,
): Boolean {
    val release = state.latestRelease ?: return false
    val spec = installed?.spec ?: return false
    val digest = release.apkAsset.sha256Hex ?: return false
    return state.kind == spec.kind && spec.updateSpec?.enabled == true &&
        !state.checking && !state.checkFailed && state.verdict == UpgradeVerdict.UPDATE_AVAILABLE &&
        installed.installedPackage == spec.officialPackage && installed.signerTrusted == true &&
        installed.status in setOf(ManagerInstallStatus.MATCHED, ManagerInstallStatus.VERSION_NEWER, ManagerInstallStatus.VERSION_OLDER) &&
        installed.installedVersionCode?.let { release.versionCode > it } == true &&
        release.apkAsset.sizeBytes > 0 && verification.expected.equals(digest, ignoreCase = true) &&
        when (verification.status) {
            Sha256VerifyStatus.VERIFIED -> verification.actual.equals(digest, ignoreCase = true)
            Sha256VerifyStatus.PENDING -> verification.source == null
            Sha256VerifyStatus.MISMATCH -> false
        }
}
