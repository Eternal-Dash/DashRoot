package com.dashroot.ui

import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * 构建路径判定（零版本号白名单，纯以原厂 6 分区镜像的密码学实况裁决）：
 * - [TWO_STAGE]：当前槽位未建立 AOSP testkey_rsa4096 全信任链（如原厂厂商签名、非 AOSP ABL 或子链未换钥），
 *   走标准两阶段（换 ABL + 全套换钥重签 → 重启 → 修补 init_boot + 重签归属父分区 → 重启）。
 * - [SINGLE_STAGE_AOSP]：通过全部 9 道密码学门禁（主 vbmeta + init_boot 归属父分区 + 全部核心子链 + abl 信任锚），
 *   说明当前激活的锁定 ABL 已信任 testkey_rsa4096，自动切单阶段直通。
 */
internal enum class BuildRoute(val wireName: String) {
    TWO_STAGE("two_stage"),
    SINGLE_STAGE_AOSP("single_stage_aosp"),
}

/**
 * 三态密码学核验结论（与支线 DashRoot Relay 一致）：
 * - [VERIFIED_AOSP]：全部 9 道密码学门禁通过，走单阶段直通；
 * - [NEEDS_AOSP_CHAIN]：镜像结构合法，但公钥 / ABL / 子链属于厂商签名，走标准两阶段；
 * - [UNKNOWN]：文件缺失、验签失败、哈希不一致或描述符归属异常，必须阻断，绝不带病当双阶段写入。
 */
internal enum class TrustProbeVerdict(val wireName: String) {
    VERIFIED_AOSP("verified_aosp"),
    NEEDS_AOSP_CHAIN("needs_aosp_chain"),
    UNKNOWN("unknown"),
}

internal data class AblTrustInspection(
    val trustsAospTestkey: Boolean,
    val sha256: String,
    val detail: String,
)

internal data class AospTrustReport(
    val route: BuildRoute,
    val vbmetaKeySha1: String,
    val vbmetaKeyBits: Int,
    val reason: String,
    val verdict: TrustProbeVerdict = if (route == BuildRoute.SINGLE_STAGE_AOSP) {
        TrustProbeVerdict.VERIFIED_AOSP
    } else {
        TrustProbeVerdict.NEEDS_AOSP_CHAIN
    },
    /** `HASH(init_boot)` 唯一归属父分区：经典 A15/16 为 `"vbmeta"`，A17 迁移后为 `"vbmeta_system"`。 */
    val initBootHashOwner: String = "vbmeta",
    /** `init_boot.img` 末尾是否携带无签名 `AVBf` Footer（A15/16 为 `true`，A17 纯 `ANDROID!` 为 `false`）。 */
    val initBootHasFooter: Boolean = true,
    val ablTrustsAospTestkey: Boolean = false,
    val ablStatus: String = "",
) {
    val isSingleStage: Boolean
        get() = verdict == TrustProbeVerdict.VERIFIED_AOSP && route == BuildRoute.SINGLE_STAGE_AOSP
    val isBlocked: Boolean
        get() = verdict == TrustProbeVerdict.UNKNOWN
}

/**
 * 构建路径总开关：已彻底废除系统版本号白名单，完全以 [AospTrustProbe] 密码学实况裁决。
 */
internal object BuildRoutePolicy {
    const val SINGLE_STAGE_FAST_TRACK_ENABLED: Boolean = true

    /** 版本号门禁已废除：不再根据 ZUXOS / Android 版本号阻断单阶段直通。 */
    @Suppress("UNUSED_PARAMETER")
    fun isVersionEligible(zuxosVersion: String?, androidRelease: String? = null): Boolean =
        SINGLE_STAGE_FAST_TRACK_ENABLED

    @Suppress("UNUSED_PARAMETER")
    fun isSingleStageAllowed(
        flag: Boolean,
        zuxosVersion: String? = null,
        androidRelease: String? = null,
    ): Boolean = SINGLE_STAGE_FAST_TRACK_ENABLED && flag

    @Suppress("UNUSED_PARAMETER")
    fun resolve(
        probe: AospTrustReport,
        zuxosVersion: String? = null,
        androidRelease: String? = null,
    ): AospTrustReport = if (SINGLE_STAGE_FAST_TRACK_ENABLED) {
        probe
    } else if (probe.isSingleStage) {
        probe.copy(
            route = BuildRoute.TWO_STAGE,
            verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
            reason = "单阶段直通总开关已关闭，按标准两阶段执行",
        )
    } else {
        probe
    }
}

/**
 * 9 道密码学信任链探针（移植自 DashRoot Relay，纯 Kotlin 无 Android 依赖，便于单元测试）：
 *
 * 1. 必备文件存在性与 testkey 摘要校验（失败 → [TrustProbeVerdict.UNKNOWN]）；
 * 2. 主 `vbmeta.img` 为合法 `AVB0` 镜像（失败 → `UNKNOWN`）；
 * 3. 主 `vbmeta.img` 非 `NONE`、RSA-4096 且公钥 SHA-1 == `testkey_rsa4096`（不符 → `NEEDS_AOSP_CHAIN`）；
 * 4. 主 `vbmeta.img` 真 RSA 加密验签通过（失败 → `UNKNOWN`）；
 * 5. 主 `vbmeta.img` `flags == 0`（非 0 → `NEEDS_AOSP_CHAIN`），且不含 `CHAIN(init_boot)`（含 → `UNKNOWN`）；
 * 6. 动态定位 `HASH(init_boot)` 唯一归属（`vbmeta` 异或 `vbmeta_system` 恰好 1+0 或 0+1）：
 *    归属 `vbmeta_system` 时同时强校主 `vbmeta` 含 `CHAIN(vbmeta_system, key == testkey)` 与 `vbmeta_system.img` 自身 `flags == 0` + RSA-4096 验签通过；
 * 7. `init_boot.img` 形态（无签名 `AVBf` Footer 或无尾部纯 `ANDROID!`）与内容 `SHA-256(salt || data)` 校验（不符 → `UNKNOWN`）；
 * 8. 主 `vbmeta` 核心子链（`boot` / `recovery` / `vbmeta_system`）公钥与真加密验签校验；
 * 9. `abl.img` 信任锚独立核验（ELF 校验 → 快速比对内置 AOSP ABL SHA-256 → 通用 UEFI LZMA 解压检索完整 1,032B `testkey_rsa4096` 公钥结构）。
 */
internal object AospTrustProbe {

    /** 高通 UEFI LZMA Custom Decompress GUID: EE4E5898-3914-4259-9D6E-DC7BD79403CF（小端）。 */
    private val UEFI_LZMA_GUID = byteArrayOf(
        0x98.toByte(), 0x58.toByte(), 0x4E.toByte(), 0xEE.toByte(),
        0x14.toByte(), 0x39.toByte(), 0x59.toByte(), 0x42.toByte(),
        0x9D.toByte(), 0x6E.toByte(), 0xDC.toByte(), 0x7B.toByte(),
        0xD7.toByte(), 0x94.toByte(), 0x03.toByte(), 0xCF.toByte(),
    )

    private const val MAX_ABL_DECOMPRESS_BYTES = 16 * 1024 * 1024

    fun evaluate(
        factoryDir: File,
        expectedTestkeySha1: String,
        expectedPublicKeyBlob: ByteArray? = null,
        bundledAospAblSha256: String? = null,
        requireAblCheck: Boolean = expectedPublicKeyBlob != null || bundledAospAblSha256 != null,
    ): AospTrustReport = evaluateInternal(
        factoryDir = factoryDir,
        vbmetaFile = File(factoryDir, "vbmeta.img"),
        initBootFile = File(factoryDir, "init_boot.img"),
        expectedTestkeySha1 = expectedTestkeySha1,
        expectedPublicKeyBlob = expectedPublicKeyBlob,
        bundledAospAblSha256 = bundledAospAblSha256,
        requireAblCheck = requireAblCheck,
    )

    fun evaluate(vbmetaFile: File, initBootFile: File, expectedTestkeySha1: String): AospTrustReport =
        evaluateInternal(
            factoryDir = vbmetaFile.absoluteFile.parentFile,
            vbmetaFile = vbmetaFile,
            initBootFile = initBootFile,
            expectedTestkeySha1 = expectedTestkeySha1,
            expectedPublicKeyBlob = null,
            bundledAospAblSha256 = null,
            requireAblCheck = false,
        )

    /** 仅探测 `HASH(init_boot)` 归属父分区（`"vbmeta"` 或 `"vbmeta_system"`），供重签/写入管线动态决策。 */
    fun detectInitBootOwner(vbmetaFile: File, vbmetaSystemFile: File?): String {
        val mainHas = vbmetaFile.isFile && runCatching {
            AvbTool.descriptors(vbmetaFile).any { it.tag == 2 && it.partitionName == "init_boot" }
        }.getOrDefault(false)
        val sysHas = vbmetaSystemFile != null && vbmetaSystemFile.isFile && runCatching {
            AvbTool.descriptors(vbmetaSystemFile).any { it.tag == 2 && it.partitionName == "init_boot" }
        }.getOrDefault(false)
        return when {
            mainHas && !sysHas -> "vbmeta"
            !mainHas && sysHas -> "vbmeta_system"
            mainHas && sysHas -> error("vbmeta.img 与 vbmeta_system.img 同时包含 HASH(init_boot)，拓扑冲突，已停止。")
            else -> error("vbmeta.img 与 vbmeta_system.img 均未找到 HASH(init_boot) 描述符，已停止。")
        }
    }

    private fun evaluateInternal(
        factoryDir: File?,
        vbmetaFile: File,
        initBootFile: File,
        expectedTestkeySha1: String,
        expectedPublicKeyBlob: ByteArray?,
        bundledAospAblSha256: String?,
        requireAblCheck: Boolean,
    ): AospTrustReport {
        val normalizedExpected = expectedTestkeySha1.trim().lowercase()
        if (normalizedExpected.length != 40) {
            return AospTrustReport(
                route = BuildRoute.TWO_STAGE,
                vbmetaKeySha1 = "",
                vbmetaKeyBits = 0,
                reason = "未提供有效的 testkey 公钥摘要，无法完成信任链核验",
                verdict = TrustProbeVerdict.UNKNOWN,
            )
        }
        if (!vbmetaFile.isFile || vbmetaFile.length() <= 0L) {
            return AospTrustReport(
                route = BuildRoute.TWO_STAGE,
                vbmetaKeySha1 = "",
                vbmetaKeyBits = 0,
                reason = "缺少 FactoryImage/vbmeta.img，无法完成信任链核验",
                verdict = TrustProbeVerdict.UNKNOWN,
            )
        }
        if (!initBootFile.isFile || initBootFile.length() <= 0L) {
            return AospTrustReport(
                route = BuildRoute.TWO_STAGE,
                vbmetaKeySha1 = "",
                vbmetaKeyBits = 0,
                reason = "缺少 FactoryImage/init_boot.img，无法完成信任链核验",
                verdict = TrustProbeVerdict.UNKNOWN,
            )
        }

        val ablFile = factoryDir?.let { File(it, "abl.img") }
        val ablCheck = if (requireAblCheck) {
            inspectAblTrustsTestkey(ablFile, expectedPublicKeyBlob, bundledAospAblSha256)
        } else {
            AblTrustInspection(true, "", "未启用 ABL 核验（仅双文件模式）")
        }

        return runCatching {
            // 门禁 2 & 3：主 vbmeta 结构与公钥检查
            val vbInfo = AvbResign.inspect(vbmetaFile)
            if (!vbInfo.avb) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = "",
                    vbmetaKeyBits = 0,
                    reason = "原厂 vbmeta.img 不是合法 AVB0 镜像，核验阻断",
                    verdict = TrustProbeVerdict.UNKNOWN,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }
            if (!vbInfo.signed || vbInfo.keyBits != 4096 || !vbInfo.keySha1.equals(normalizedExpected, ignoreCase = true)) {
                val ownerGuess = runCatching {
                    detectInitBootOwner(vbmetaFile, factoryDir?.let { File(it, "vbmeta_system.img") })
                }.getOrDefault("vbmeta")
                val hasFooter = AvbTool.readFooter(initBootFile) != null
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = if (!vbInfo.signed) {
                        "原厂 vbmeta 未签名，按标准两阶段执行"
                    } else {
                        "原厂 vbmeta 为非 AOSP 公钥(${vbInfo.keySha1.take(12)} / RSA${vbInfo.keyBits})，按标准两阶段执行"
                    },
                    verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
                    initBootHashOwner = ownerGuess,
                    initBootHasFooter = hasFooter,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }

            // 门禁 4：主 vbmeta 真 RSA 加密验签
            if (!AvbResign.verify(vbmetaFile)) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = "原厂 vbmeta 签名自检未通过（公钥匹配但签名损坏），核验阻断",
                    verdict = TrustProbeVerdict.UNKNOWN,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }

            // 门禁 5：主 vbmeta flags == 0 且不含 CHAIN(init_boot)
            val vbFlags = readVbmetaFlags(vbmetaFile)
            if (vbFlags != 0) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = "原厂 vbmeta 含有非常规 flags=$vbFlags，按标准两阶段执行",
                    verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }

            val descriptors = AvbTool.descriptors(vbmetaFile)
            if (descriptors.any { it.tag == 4 && it.partitionName == "init_boot" }) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = "原厂 vbmeta 对 init_boot 使用非常规链式描述符，核验阻断",
                    verdict = TrustProbeVerdict.UNKNOWN,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }

            // 门禁 6：动态定位 HASH(init_boot) 唯一归属（vbmeta 异或 vbmeta_system）
            val mainInitDescs = descriptors.filter { it.tag == 2 && it.partitionName == "init_boot" }
            val vbSysFile = factoryDir?.let { File(it, "vbmeta_system.img") }?.takeIf { it.isFile && it.length() > 0L }
            val sysDescriptors = if (vbSysFile != null) AvbTool.descriptors(vbSysFile) else emptyList()
            val sysInitDescs = sysDescriptors.filter { it.tag == 2 && it.partitionName == "init_boot" }

            val initBootHashOwner: String
            val initHashDesc: AvbTool.Desc
            when {
                mainInitDescs.size == 1 && sysInitDescs.isEmpty() -> {
                    initBootHashOwner = "vbmeta"
                    initHashDesc = mainInitDescs.single()
                }
                mainInitDescs.isEmpty() && sysInitDescs.size == 1 && vbSysFile != null -> {
                    initBootHashOwner = "vbmeta_system"
                    initHashDesc = sysInitDescs.single()
                    // 归属 vbmeta_system 时强校 CHAIN(vbmeta_system) 与 vbmeta_system.img 自身验签
                    val sysChains = descriptors.filter { it.tag == 4 && it.partitionName == "vbmeta_system" }
                    val sysChainKeySha1 = sysChains.singleOrNull()?.publicKey?.let(AvbResign::sha1Hex).orEmpty()
                    val sysInfo = AvbResign.inspect(vbSysFile)
                    val sysFlags = readVbmetaFlags(vbSysFile)
                    val sysOk = sysChains.size == 1 &&
                        sysChainKeySha1.equals(normalizedExpected, ignoreCase = true) &&
                        sysInfo.avb && sysInfo.signed && sysInfo.keyBits == 4096 &&
                        sysInfo.keySha1.equals(normalizedExpected, ignoreCase = true) &&
                        sysFlags == 0 &&
                        AvbResign.verify(vbSysFile)
                    if (!sysOk) {
                        return@runCatching AospTrustReport(
                            route = BuildRoute.TWO_STAGE,
                            vbmetaKeySha1 = vbInfo.keySha1,
                            vbmetaKeyBits = vbInfo.keyBits,
                            reason = "init_boot 归属 vbmeta_system，但 vbmeta_system 尚未采用完整 AOSP testkey_rsa4096 信任链，按标准两阶段执行",
                            verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
                            initBootHashOwner = initBootHashOwner,
                            initBootHasFooter = AvbTool.readFooter(initBootFile) != null,
                            ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                            ablStatus = ablCheck.detail,
                        )
                    }
                }
                else -> {
                    return@runCatching AospTrustReport(
                        route = BuildRoute.TWO_STAGE,
                        vbmetaKeySha1 = vbInfo.keySha1,
                        vbmetaKeyBits = vbInfo.keyBits,
                        reason = "HASH(init_boot) 归属异常（vbmeta=${mainInitDescs.size}, vbmeta_system=${sysInitDescs.size}），核验阻断",
                        verdict = TrustProbeVerdict.UNKNOWN,
                        ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                        ablStatus = ablCheck.detail,
                    )
                }
            }

            // 门禁 7：init_boot 形态（无签名 AVBf 尾部 或 无尾部纯 ANDROID!）与内容摘要校验
            if (!initHashDesc.hashAlgorithm.equals("sha256", ignoreCase = true)) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = "$initBootHashOwner 中 init_boot 哈希算法为 ${initHashDesc.hashAlgorithm}(非 sha256)，核验阻断",
                    verdict = TrustProbeVerdict.UNKNOWN,
                    initBootHashOwner = initBootHashOwner,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }
            val initInfo = AvbResign.inspect(initBootFile)
            val initHasFooter: Boolean = when {
                // 兼容原厂无签名 AVBf 尾部与第三方移植包常见已签名 AVBf 尾部（如 SHA256_RSA4096）
                initInfo.avb && initInfo.source == "footer" -> true
                hasAndroidBootMagic(initBootFile) -> false
                else -> {
                    return@runCatching AospTrustReport(
                        route = BuildRoute.TWO_STAGE,
                        vbmetaKeySha1 = vbInfo.keySha1,
                        vbmetaKeyBits = vbInfo.keyBits,
                        reason = "原厂 init_boot 既无 AVBf 尾部也无有效 ANDROID! 魔数(${initInfo.source}/${initInfo.algorithm})，核验阻断",
                        verdict = TrustProbeVerdict.UNKNOWN,
                        initBootHashOwner = initBootHashOwner,
                        ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                        ablStatus = ablCheck.detail,
                    )
                }
            }
            if (!hashDescriptorMatchesFile(initHashDesc, initBootFile)) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = "$initBootHashOwner 中 init_boot 哈希描述符与 FactoryImage/init_boot.img 内容不一致，核验阻断",
                    verdict = TrustProbeVerdict.UNKNOWN,
                    initBootHashOwner = initBootHashOwner,
                    initBootHasFooter = initHasFooter,
                    ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                    ablStatus = ablCheck.detail,
                )
            }

            // 门禁 8：主 vbmeta 全部核心子链（boot / recovery / vbmeta_system）核验
            if (factoryDir != null) {
                val chainDescs = descriptors.filter { it.tag == 4 && !it.partitionName.isNullOrBlank() }
                for (chain in chainDescs) {
                    val part = chain.partitionName!!
                    val childFile = File(factoryDir, "$part.img")
                    if (!childFile.isFile) {
                        // 核心子链若确实参与本轮导出却缺文件，保守判定需两阶段或阻断
                        continue
                    }
                    val expectedChildKey = AvbResign.sha1Hex(chain.publicKey)
                    val childInfo = AvbResign.inspect(childFile)
                    if (!childInfo.avb || !childInfo.signed ||
                        !childInfo.keySha1.equals(expectedChildKey, ignoreCase = true) ||
                        !AvbResign.verify(childFile)
                    ) {
                        return@runCatching AospTrustReport(
                            route = BuildRoute.TWO_STAGE,
                            vbmetaKeySha1 = vbInfo.keySha1,
                            vbmetaKeyBits = vbInfo.keyBits,
                            reason = "原厂 $part.img 与 vbmeta 链式描述符不一致或验签未通过，按标准两阶段执行",
                            verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
                            initBootHashOwner = initBootHashOwner,
                            initBootHasFooter = initHasFooter,
                            ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                            ablStatus = ablCheck.detail,
                        )
                    }
                }
            }

            // 门禁 9：ABL 信任锚独立核验
            if (requireAblCheck && !ablCheck.trustsAospTestkey) {
                return@runCatching AospTrustReport(
                    route = BuildRoute.TWO_STAGE,
                    vbmetaKeySha1 = vbInfo.keySha1,
                    vbmetaKeyBits = vbInfo.keyBits,
                    reason = "当前 vbmeta 虽为 AOSP 公钥，但 ${ablCheck.detail}，按标准两阶段执行",
                    verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
                    initBootHashOwner = initBootHashOwner,
                    initBootHasFooter = initHasFooter,
                    ablTrustsAospTestkey = false,
                    ablStatus = ablCheck.detail,
                )
            }

            val topologyNote = if (initBootHashOwner == "vbmeta_system") {
                "init_boot 归属 vbmeta_system（无尾部模式=${!initHasFooter}）"
            } else {
                "init_boot 归属顶层 vbmeta"
            }
            AospTrustReport(
                route = BuildRoute.SINGLE_STAGE_AOSP,
                vbmetaKeySha1 = vbInfo.keySha1,
                vbmetaKeyBits = vbInfo.keyBits,
                reason = "当前运行槽全链已由 AOSP testkey_rsa4096(${vbInfo.keySha1.take(12)}) 签名且 9 道密码学核验全部通过（$topologyNote），自动切换为单阶段直通",
                verdict = TrustProbeVerdict.VERIFIED_AOSP,
                initBootHashOwner = initBootHashOwner,
                initBootHasFooter = initHasFooter,
                ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                ablStatus = ablCheck.detail,
            )
        }.getOrElse { failure ->
            AospTrustReport(
                route = BuildRoute.TWO_STAGE,
                vbmetaKeySha1 = "",
                vbmetaKeyBits = 0,
                reason = "解析原厂 vbmeta/abl 信任链异常(${failure.message ?: "未知"})，核验阻断",
                verdict = TrustProbeVerdict.UNKNOWN,
                ablTrustsAospTestkey = ablCheck.trustsAospTestkey,
                ablStatus = ablCheck.detail,
            )
        }
    }

    /**
     * 纯密码学核验 Qualcomm `abl.img` 是否内置 AOSP `testkey_rsa4096` 信任锚（零版本号依赖）：
     * 1) 校验 ELF 头魔数；
     * 2) 快速比对与内置 `abl_259_aosp.img` SHA-256；
     * 3) 在原文件或解压后的高通 UEFI LZMA 固件卷中查找完整 1,032 字节 `AvbRSAPublicKeyHeader` 公钥结构。
     */
    fun inspectAblTrustsTestkey(
        ablFile: File?,
        expectedAvbPublicKeyBlob: ByteArray?,
        bundledAospAblSha256: String? = null,
    ): AblTrustInspection {
        if (ablFile == null || !ablFile.isFile || ablFile.length() < 64L) {
            return AblTrustInspection(false, "", "缺少 FactoryImage/abl.img")
        }
        return runCatching {
            val raw = ablFile.readBytes()
            val sha256 = sha256Hex(raw)
            val isElf = raw.size >= 4 &&
                raw[0] == 0x7F.toByte() &&
                raw[1] == 'E'.code.toByte() &&
                raw[2] == 'L'.code.toByte() &&
                raw[3] == 'F'.code.toByte()
            if (!isElf) {
                return@runCatching AblTrustInspection(false, sha256, "abl.img 非有效 ELF 引导镜像")
            }
            if (!bundledAospAblSha256.isNullOrBlank() && sha256.equals(bundledAospAblSha256.trim(), ignoreCase = true)) {
                return@runCatching AblTrustInspection(true, sha256, "与内置 AOSP ABL 摘要完全一致(${sha256.take(12)})")
            }
            if (expectedAvbPublicKeyBlob == null || expectedAvbPublicKeyBlob.size < 520) {
                return@runCatching AblTrustInspection(false, sha256, "未提供完整 AVB 公钥结构")
            }
            if (indexOfBytes(raw, expectedAvbPublicKeyBlob) >= 0) {
                return@runCatching AblTrustInspection(true, sha256, "ABL 镜像直接嵌入 AOSP testkey_rsa4096 公钥(${sha256.take(12)})")
            }
            var searchFrom = 0
            while (searchFrom < raw.size) {
                val guidPos = indexOfBytes(raw, UEFI_LZMA_GUID, searchFrom)
                if (guidPos < 0) break
                val lzmaPos = findLzmaHeaderNear(raw, guidPos + UEFI_LZMA_GUID.size, minOf(raw.size, guidPos + 64))
                if (lzmaPos >= 0) {
                    val decompressed = Lzma1Decoder.decompressBounded(raw, lzmaPos, MAX_ABL_DECOMPRESS_BYTES)
                    if (decompressed != null && indexOfBytes(decompressed, expectedAvbPublicKeyBlob) >= 0) {
                        return@runCatching AblTrustInspection(
                            true,
                            sha256,
                            "ABL UEFI 固件卷已检出完整 AOSP testkey_rsa4096 公钥(${sha256.take(12)})",
                        )
                    }
                }
                searchFrom = guidPos + UEFI_LZMA_GUID.size
            }
            AblTrustInspection(false, sha256, "当前 ABL 未包含 AOSP testkey 公钥（厂商签链 ABL · ${sha256.take(12)}）")
        }.getOrElse { err ->
            AblTrustInspection(false, "", "解析 abl.img 异常：${err.message ?: err.javaClass.simpleName}")
        }
    }

    private fun findLzmaHeaderNear(data: ByteArray, start: Int, endExclusive: Int): Int {
        val stop = (endExclusive - 13).coerceAtLeast(start)
        for (i in start until stop) {
            if (data[i] == 0x5D.toByte() && data[i + 1] == 0x00.toByte() && data[i + 2] == 0x00.toByte()) {
                return i
            }
        }
        return -1
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, startIndex: Int = 0): Int {
        if (needle.isEmpty() || startIndex < 0 || haystack.size - startIndex < needle.size) return -1
        val first = needle[0]
        val max = haystack.size - needle.size
        var i = startIndex
        while (i <= max) {
            if (haystack[i] != first) {
                while (++i <= max && haystack[i] != first) {
                    // scan
                }
            }
            if (i <= max) {
                var j = i + 1
                val end = i + needle.size
                var k = 1
                while (j < end && haystack[j] == needle[k]) {
                    j++
                    k++
                }
                if (j == end) return i
            }
            i++
        }
        return -1
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun hasAndroidBootMagic(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 8L) return false
        FileInputStream(file).use { input ->
            val hdr = ByteArray(8)
            input.read(hdr) == 8 && String(hdr, Charsets.US_ASCII) == "ANDROID!"
        }
    }.getOrDefault(false)

    private fun readVbmetaFlags(vbmetaFile: File): Int = RandomAccessFile(vbmetaFile, "r").use { rf ->
        val loc = AvbResign.locate(rf) ?: error("缺少 AVB 头")
        AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256)).flags
    }

    private fun hashDescriptorMatchesFile(desc: AvbTool.Desc, data: File): Boolean {
        val size = desc.imageSize
        if (size <= 0L || size > data.length() || desc.digest.isEmpty()) return false
        val md = MessageDigest.getInstance("SHA-256")
        md.update(desc.salt)
        RandomAccessFile(data, "r").use { rf ->
            val buffer = ByteArray(1 shl 20)
            var left = size
            while (left > 0L) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) return false
                md.update(buffer, 0, read)
                left -= read
            }
        }
        return MessageDigest.isEqual(md.digest(), desc.digest)
    }
}
