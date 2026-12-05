package com.dashroot.ui

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * 构建路径判定（无论高版本还是低版本均按未 Root 原厂设备对待，不面向已 Root / 已改链设备开放直通）：
 * - [TWO_STAGE]：ZUXOS 1.5.10.183 及以上系统（联想正式签名，或任何非原厂 AOSP 信任链固件），
 *   一律走标准两阶段（换旧 ABL + 全套换钥重签 → 重启 → 修补 init_boot + 非链式固化 → 重启）。
 * - [SINGLE_STAGE_AOSP]：仅限受支持的原生 AOSP 信任链原厂固件（Android 15 的 ZUXOS 1.1.10.043 ~ 1.1.11.263，
 *   以及 Android 16 的 ZUXOS 1.5.10.004 ~ 1.5.10.182），且提取出的原厂 vbmeta 本身由 AOSP testkey_rsa4096 签名
 *   并通过全部密码学与子链自检，说明当前激活的锁定 ABL 原生信任 testkey_rsa4096，可跳过换 ABL、第一阶段重签与中间重启，
 *   直接修补 init_boot → 非链式重建 vbmeta → 仅写入 init_boot 与 vbmeta → 1 次重启常驻。
 */
internal enum class BuildRoute(val wireName: String) {
    TWO_STAGE("two_stage"),
    SINGLE_STAGE_AOSP("single_stage_aosp"),
}

internal data class AospTrustReport(
    val route: BuildRoute,
    val vbmetaKeySha1: String,
    val vbmetaKeyBits: Int,
    val reason: String,
) {
    val isSingleStage: Boolean get() = route == BuildRoute.SINGLE_STAGE_AOSP
}

/**
 * 单阶段直通策略门禁：
 * - 单阶段直通仅对 Android 15 (ZUXOS 1.1.10.043 ~ 1.1.11.263) 与 Android 16 (ZUXOS 1.5.10.004 ~ 1.5.10.182) 开放；
 * - ZUXOS 1.5.10.183 及以上系统（即使 vbmeta 为 testkey）或未在清单内的版本，
 *   一律强制收敛到标准两阶段 [BuildRoute.TWO_STAGE]，防止正常双流程设备被误拐进单流程。
 */
internal object BuildRoutePolicy {
    const val SINGLE_STAGE_FAST_TRACK_ENABLED: Boolean = true

    fun isVersionEligible(zuxosVersion: String?, androidRelease: String? = "16"): Boolean =
        SINGLE_STAGE_FAST_TRACK_ENABLED && isSingleStageEligibleZuxosVersion(zuxosVersion, androidRelease)

    fun isSingleStageAllowed(
        flag: Boolean,
        zuxosVersion: String?,
        androidRelease: String? = "16",
    ): Boolean = flag && isVersionEligible(zuxosVersion, androidRelease)

    fun resolve(
        probe: AospTrustReport,
        zuxosVersion: String?,
        androidRelease: String? = "16",
    ): AospTrustReport {
        if (!probe.isSingleStage) return probe
        if (isVersionEligible(zuxosVersion, androidRelease)) return probe
        val versionLabel = zuxosVersion?.trim()?.takeIf { it.isNotEmpty() } ?: "未知版本"
        return probe.copy(
            route = BuildRoute.TWO_STAGE,
            reason = "当前系统($versionLabel)不在单阶段直通开放范围内，强制按标准两阶段执行(探针原始结果：${probe.reason})",
        )
    }
}

/**
 * 纯逻辑信任链探针（无 Android 依赖，便于单元测试）。
 *
 * 严格遵循 fail-safe 原则：只有**全部**密码学与结构条件同时满足才判定为 [BuildRoute.SINGLE_STAGE_AOSP]：
 *   1) FactoryImage/vbmeta.img 为已签名 RSA4096 AVB0 镜像，公钥为本轮 AOSP testkey 且签名自检通过；
 *   2) vbmeta flags == 0（标准启用校验状态，不含禁用校验等非常规标志）；
 *   3) vbmeta 中存在且仅存在 1 个 init_boot 的 sha256 Hash 描述符（无 Chain(init_boot)），
 *      且该 Hash 描述符与 FactoryImage/init_boot.img 的实际内容摘要完全一致；
 *   4) FactoryImage/init_boot.img 为无签名 AVB 哈希尾部（algo == NONE）；
 *   5) vbmeta 中所有 Chain 描述符（如 boot / recovery / vbmeta_system，含早期 A16 的 RSA2048 vbmeta_system），
 *      凡在 FactoryImage 目录中存在对应镜像的，其子镜像公钥 SHA-1 与自身签名必须全部自洽通过。
 *
 * 任何一项缺失、不匹配或异常一律安全回退为 [BuildRoute.TWO_STAGE]。
 */
internal object AospTrustProbe {

    fun evaluate(factoryDir: File, expectedTestkeySha1: String): AospTrustReport =
        evaluate(factoryDir, File(factoryDir, "vbmeta.img"), File(factoryDir, "init_boot.img"), expectedTestkeySha1)

    fun evaluate(vbmetaFile: File, initBootFile: File, expectedTestkeySha1: String): AospTrustReport =
        evaluate(vbmetaFile.absoluteFile.parentFile, vbmetaFile, initBootFile, expectedTestkeySha1)

    private fun evaluate(
        factoryDir: File?,
        vbmetaFile: File,
        initBootFile: File,
        expectedTestkeySha1: String,
    ): AospTrustReport {
        val normalizedExpected = expectedTestkeySha1.trim().lowercase()
        if (normalizedExpected.length != 40) {
            return AospTrustReport(BuildRoute.TWO_STAGE, "", 0, "未提供有效的 testkey 公钥摘要，按标准两阶段执行")
        }
        if (!vbmetaFile.isFile || vbmetaFile.length() <= 0L) {
            return AospTrustReport(BuildRoute.TWO_STAGE, "", 0, "缺少 FactoryImage/vbmeta.img，按标准两阶段执行")
        }
        if (!initBootFile.isFile || initBootFile.length() <= 0L) {
            return AospTrustReport(BuildRoute.TWO_STAGE, "", 0, "缺少 FactoryImage/init_boot.img，按标准两阶段执行")
        }

        return runCatching {
            val vbInfo = AvbResign.inspect(vbmetaFile)
            if (!vbInfo.avb || !vbInfo.signed) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 不是已签名 AVB 镜像，按标准两阶段执行",
                )
            }
            if (vbInfo.keyBits != 4096 || !vbInfo.keySha1.equals(normalizedExpected, ignoreCase = true)) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 为非 AOSP 公钥(${vbInfo.keySha1.take(12)} / RSA${vbInfo.keyBits})，按标准两阶段执行",
                )
            }
            if (!AvbResign.verify(vbmetaFile)) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 签名自检未通过，保守按标准两阶段执行",
                )
            }

            val vbFlags = readVbmetaFlags(vbmetaFile)
            if (vbFlags != 0) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 含有非常规 flags=$vbFlags，按标准两阶段执行",
                )
            }

            val descriptors = AvbTool.descriptors(vbmetaFile)
            val initHashDescs = descriptors.filter { it.tag == 2 && it.partitionName == "init_boot" }
            if (initHashDescs.size != 1) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 中 init_boot 哈希描述符数量异常(${initHashDescs.size})，按标准两阶段执行",
                )
            }
            val initHashDesc = initHashDescs.first()
            if (!initHashDesc.hashAlgorithm.equals("sha256", ignoreCase = true)) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 中 init_boot 哈希算法为 ${initHashDesc.hashAlgorithm}(非 sha256)，按标准两阶段执行",
                )
            }
            val hasInitChain = descriptors.any { it.tag == 4 && it.partitionName == "init_boot" }
            if (hasInitChain) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 对 init_boot 使用链式描述符而非哈希描述符，按标准两阶段执行",
                )
            }

            val initInfo = AvbResign.inspect(initBootFile)
            if (!initInfo.avb || initInfo.signed || initInfo.source != "footer") {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 init_boot AVB 结构非无签名 AVBf 尾部(${initInfo.source}/${initInfo.algorithm})，按标准两阶段执行",
                )
            }
            if (!hashDescriptorMatchesFile(initHashDesc, initBootFile)) {
                return@runCatching AospTrustReport(
                    BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                    "原厂 vbmeta 中 init_boot 哈希描述符与 FactoryImage/init_boot.img 内容不一致，保守回退标准两阶段",
                )
            }

            // 校验所有已提取出的子链镜像（boot / recovery / vbmeta_system，含早期 RSA2048 vbmeta_system）
            // 与原厂 vbmeta 里的 Chain 描述符一一对应且自身验签通过。
            if (factoryDir != null) {
                val chainDescs = descriptors.filter { it.tag == 4 && !it.partitionName.isNullOrBlank() }
                for (chain in chainDescs) {
                    val part = chain.partitionName!!
                    val childFile = File(factoryDir, "$part.img")
                    if (!childFile.isFile) continue
                    val expectedChildKey = AvbResign.sha1Hex(chain.publicKey)
                    val childInfo = AvbResign.inspect(childFile)
                    if (!childInfo.avb || !childInfo.signed ||
                        !childInfo.keySha1.equals(expectedChildKey, ignoreCase = true) ||
                        !AvbResign.verify(childFile)
                    ) {
                        return@runCatching AospTrustReport(
                            BuildRoute.TWO_STAGE, vbInfo.keySha1, vbInfo.keyBits,
                            "原厂 $part.img 与 vbmeta 链式描述符不一致或验签未通过，保守回退标准两阶段",
                        )
                    }
                }
            }

            AospTrustReport(
                route = BuildRoute.SINGLE_STAGE_AOSP,
                vbmetaKeySha1 = vbInfo.keySha1,
                vbmetaKeyBits = vbInfo.keyBits,
                reason = "当前运行槽 vbmeta 已由 AOSP testkey_rsa4096(${vbInfo.keySha1.take(12)}) 签名且整组 AVB 链自检通过，自动切换为单阶段直通",
            )
        }.getOrElse { failure ->
            AospTrustReport(
                BuildRoute.TWO_STAGE, "", 0,
                "解析原厂 vbmeta 信任链异常(${failure.message ?: "未知"})，安全回退为标准两阶段",
            )
        }
    }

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
