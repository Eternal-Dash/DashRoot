package com.dashroot.ui

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class MoreAccess(val headline: String, val hint: String) {
    CHECKING("正在检查运行状态", "正在核对 DashRoot 授权"),
    NO_ACTIVE_ROOT("未检测到活跃 Root", "完成 Root 构建后即可使用"),
    UNAUTHORIZED("未授权 Root", "请在管理器中为 DashRoot 授权"),
    UNVERIFIED("暂时无法确认", "请重新检查 Root 状态"),
    UNSUPPORTED("当前方案暂不支持", "未能确认受支持的活跃管理器"),
    GRANTED("已授权", "Root 授权可用"),
}

internal data class MoreAccessSnapshot(
    val access: MoreAccess,
    val inspection: ManagerInspection? = null,
) {
    val allowed get() = access == MoreAccess.GRANTED && inspection != null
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

    fun manager(version: String): ManagerKind? {
        val name = version.trim().lowercase()
        return when {
            name.startsWith("sukisu") || name.startsWith("nova") -> ManagerKind.SUKISU_NOVA
            name.contains("next") || name.contains("ksunext") -> ManagerKind.KERNELSU_NEXT
            name.contains("bakasu") || name.contains("resukisu") -> ManagerKind.BAKASU
            name.contains("finasu") -> ManagerKind.FINASU
            name.startsWith("ksud ") || name.startsWith("kernelsu ") -> ManagerKind.KERNELSU
            else -> null
        }
    }

    /**
     * 低占用实时检测：结合单次 `su -c` 采集的内核版本码（`su -V`）、分支标识（`su -v` / `ksud --version` /
     * `boot-patch --help` / 运行时线索）与 `/data/adb/ksud` SHA-256，精确识别多管理器共存下真正正在运行的方案。
     */
    suspend fun inspect(context: Context): MoreAccessSnapshot = withContext(Dispatchers.IO) {
        val identity = readIdentity()
        val activeEvidence = identity.probe == ContinuityRootState.NEEDS_AUTH && runCatching {
            File("/proc/modules").useLines { lines -> lines.any { it.startsWith("kernelsu ") } }
        }.getOrDefault(false)

        val inspection = if (identity.probe == ContinuityRootState.GRANTED) {
            resolveActiveInspection(context, identity)
        } else null

        MoreAccessSnapshot(evaluate(identity.probe, activeEvidence, inspection != null), inspection)
    }

    internal data class RootIdentityProbe(
        val probe: ContinuityRootState,
        val suVersionCode: Long? = null,
        val suVersionText: String = "",
        val versionLine: String = "",
        val helpLine: String = "",
        val ksudSha256: String? = null,
        val runtimeHint: String = "",
    )

    /**
     * 纯匹配裁决逻辑（便于单元测试验证多管理器切换场景）：
     * 1. 内核实时版本码（`su -V`）与已装管理器 `versionCode` 精确匹配（不受旧 `/data/adb/ksud` 残留影响）；
     * 2. 运行时特征/分支关键字（优先精准识别 SukiSU Nova / KernelSU-Next / BakaSU / FinaSU，避免通用 `ksud` 抢匹配）；
     * 3. `/data/adb/ksud` SHA-256 与各已装管理器原生 CLI `.so` 精确匹配；
     * 4. `su -v` / `ksud --version` 主版本号与已装管理器 `versionName` 匹配；
     * 5. 兜底匹配通用 KernelSU 或已签名主管理器。
     */
    internal fun matchActiveCandidate(
        installedList: List<ManagerInspection>,
        identity: RootIdentityProbe,
        hashMatchedKind: ManagerKind? = null,
    ): ManagerInspection? {
        if (installedList.isEmpty()) return null
        if (installedList.size == 1) return installedList.single()

        // 1. 优先内核实时版本码（su -V），直接反映当前启动镜像中实际生效的内核方案
        val liveCode = identity.suVersionCode
        if (liveCode != null && liveCode > 0L) {
            val codeMatches = installedList.filter { it.installedVersionCode == liveCode }
            if (codeMatches.size == 1) return codeMatches.single()
        }

        // 2. 运行时特征与分支专属关键字（先匹配衍生分支，避免通用 ksud 误抢）
        val combined = listOf(
            identity.runtimeHint,
            identity.suVersionText,
            identity.versionLine,
            identity.helpLine,
        ).joinToString("\n").lowercase()
        val specificBranch = when {
            combined.contains("com.sukisu.nova") || combined.contains("sukisu") || combined.contains("nova") ->
                ManagerKind.SUKISU_NOVA
            combined.contains("com.rifsxd.ksunext") || combined.contains("kernelsu next") || combined.contains("ksunext") ->
                ManagerKind.KERNELSU_NEXT
            combined.contains("com.resukisu.resukisu") || combined.contains("org.bakasu.bakasu") || combined.contains("bakasu") || combined.contains("resukisu") ->
                ManagerKind.BAKASU
            combined.contains("me.yuki.fina") || combined.contains("finasu") || combined.contains("folkzygisk") ->
                ManagerKind.FINASU
            combined.contains("me.weishu.kernelsu") ->
                ManagerKind.KERNELSU
            else -> null
        }
        if (specificBranch != null) {
            installedList.firstOrNull { it.spec.kind == specificBranch }?.let { return it }
        }

        // 3. /data/adb/ksud SHA-256 与设备上已安装管理器原生 CLI 精确比对
        if (hashMatchedKind != null) {
            installedList.firstOrNull { it.spec.kind == hashMatchedKind }?.let { return it }
        }

        // 4. 结合 su -v / ksud --version 输出主版本号精确匹配（如 3.0.0 / 3.3.2 / 3.4.2 / 1.0.0 / 2.2.0）
        val versionSources = listOf(identity.suVersionText, identity.versionLine)
        val verRegex = Regex("""\b(\d+\.\d+(?:\.\d+)*)\b""")
        for (src in versionSources) {
            val verMatch = verRegex.find(src)?.groupValues?.get(1) ?: continue
            val verMatches = installedList.filter { ins ->
                ins.installedVersionName?.trim()?.trimStart('v', 'V') == verMatch
            }
            if (verMatches.size == 1) return verMatches.single()
        }

        // 5. 若仅输出通用 ksud/kernelsu 前缀且未命中衍生分支，再归属 KernelSU
        val genericKind = manager(identity.suVersionText) ?: manager(identity.versionLine)
        if (genericKind != null) {
            installedList.firstOrNull { it.spec.kind == genericKind }?.let { return it }
        }

        return installedList.firstOrNull { it.signerTrusted == true } ?: installedList.first()
    }

    internal fun resolveActiveInspection(context: Context, identity: RootIdentityProbe): ManagerInspection? {
        val installedList = ManagerCatalog.enabledSpecs
            .map { spec -> inspectManager(context, spec) }
            .filter {
                it.status != ManagerInstallStatus.MISSING && it.status != ManagerInstallStatus.QUERY_RESTRICTED
            }
        if (installedList.isEmpty()) return null
        if (installedList.size == 1) return installedList.single()

        val liveHash = identity.ksudSha256?.takeIf { it.length == 64 }
        val hashMatchedKind = if (liveHash != null) {
            installedList.firstOrNull { ins ->
                val found = AndroidKsudLocator.locate(
                    context = context,
                    spec = ins.spec,
                    policy = KsudPolicy.INSTALLED_ONLY,
                    allowPrAndCustomSigner = true,
                ) as? KsudResolution.Found
                found != null && found.located.sha256.equals(liveHash, ignoreCase = true)
            }?.spec?.kind
        } else null

        return matchActiveCandidate(installedList, identity, hashMatchedKind)
    }

    /**
     * 使用带显式字段前缀的单次只读 `su -c` 探测，彻底避免某条命令输出为空导致的行号错位。
     * 同时采集实时内核版本码（su -V）、分支描述（su -v）、ksud 版本与 SHA-256 及轻量目录线索。
     */
    internal fun parseTaggedProbeOutput(exitCode: Int, lines: List<String>): RootIdentityProbe {
        var uid = ""
        var suCode: Long? = null
        var suVer = ""
        var ksudVer = ""
        var ksudHelp = ""
        var ksudSha: String? = null
        val hints = mutableListOf<String>()

        for (raw in lines) {
            val line = raw.trim()
            when {
                line.startsWith("UID=") -> uid = line.removePrefix("UID=").trim()
                line.startsWith("SU_V=") -> {
                    val v = line.removePrefix("SU_V=").trim()
                    suCode = Regex("""\b(\d{4,6})\b""").find(v)?.groupValues?.get(1)?.toLongOrNull()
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

        return if (isRootIdentity(exitCode, uid)) {
            RootIdentityProbe(
                probe = ContinuityRootState.GRANTED,
                suVersionCode = suCode,
                suVersionText = suVer,
                versionLine = ksudVer,
                helpLine = ksudHelp,
                ksudSha256 = ksudSha,
                runtimeHint = hints.joinToString(" "),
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
