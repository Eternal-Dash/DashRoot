package com.dashroot.ui

internal enum class DetectionSource(val label: String) {
    MANUAL_OVERRIDE("手动确认"),
    KERNEL_VERSION_CODE("内核版本码"),
    RUNTIME_SIGNATURE("运行时标识"),
    KSUD_HASH("CLI 摘要"),
    VERSION_NAME("版本名推测"),
    SINGLE_INSTALLED_WEAK("仅按安装情况推测"),
    AMBIGUOUS_UNCONFIRMED("当前管理器待确认"),
}

internal data class ManagerDetection(
    val kind: ManagerKind? = null,
    val source: DetectionSource = DetectionSource.AMBIGUOUS_UNCONFIRMED,
) {
    val confirmed = kind != null && source in setOf(
        DetectionSource.MANUAL_OVERRIDE, DetectionSource.KERNEL_VERSION_CODE,
        DetectionSource.RUNTIME_SIGNATURE, DetectionSource.KSUD_HASH,
    )
}

internal object ManagerIdentityPolicy {
    private val markers = mapOf(
        ManagerKind.SUKISU_NOVA to Regex("""\b(?:sukisu(?:[ _-]?nova)?|nova)\b"""),
        ManagerKind.KERNELSU_NEXT to Regex("""\b(?:kernelsu|ksu|ksud)[ _-]?next\b"""),
        ManagerKind.BAKASU to Regex("""\b(?:bakasu|resukisu)\b"""),
        ManagerKind.FINASU to Regex("""\b(?:finasu|folkzygisk)\b"""),
    )
    private val version = Regex("""(?i)\bv?(\d+\.\d+(?:\.\d+)*)\b""")
    private val foreign = Regex("""\b(?:magisk(?:su)?|apatch|supersu)\b""")

    private val packages = ManagerCatalog.enabledSpecs.associate { spec ->
        spec.kind to Regex("""(?<![\w.])(?:${spec.candidatePackages.joinToString("|") { Regex.escape(it) }})(?![\w.])""")
    }

    fun signatures(text: String): Set<ManagerKind> {
        val lower = text.lowercase()
        return markers.filterValues { it.containsMatchIn(lower) }.keys +
            packages.filterValues { it.containsMatchIn(lower) }.keys
    }

    /**
     * 严格分层证据裁决引擎（防止卸载管理器后张冠李戴，也防止多管理器共存时默认盲选 KernelSU）：
     * 1. 强证据层：内核版本码（su -V）精确命中、运行时分支关键字/包名、内核授权管理器 UID 对应真实包名；
     *    若多种强证据互相冲突，直接返回 AMBIGUOUS_UNCONFIRMED 由用户手动确认，绝不张冠李戴；
     * 2. 次强证据层：/data/adb/ksud 的 SHA-256 精确命中唯一已装管理器原生 CLI（需与 UID 线索一致）；
     * 3. 弱证据层：su -v / ksud --version 主版本号精确匹配唯一管理器；
     * 4. 兜底弱推测：仅当无任何外部/异分支矛盾证据、且机内仅安装了 1 个受信任管理器时，才做弱推测
     *    （SINGLE_INSTALLED_WEAK，UI 保留「这不是我的管理器！」随时一键纠正）；
     *    若内核 su -V 与所有已装管理器版本码完全不符，且连 CLI 摘要/版本名也不匹配，则不盲目张冠李戴。
     */
    fun detect(
        inspections: Collection<ManagerInspection>,
        identity: MoreAccessPolicy.RootIdentityProbe,
        hashMatches: () -> Set<ManagerKind> = { emptySet() },
    ): ManagerDetection {
        val unknown = ManagerDetection()
        if (identity.probe != ContinuityRootState.GRANTED) return unknown
        val installed = inspections.filter { SchemeSwitchRepository.isManagerPresent(it) }
        val trusted = installed.filter { it.signerTrusted == true }
        val liveCode = identity.suVersionCode?.takeIf { it > 0 }

        // 异构非 KSU 系 Root（Magisk / APatch / SuperSU）立即拒绝归属到 KSU 列表
        if (foreign.containsMatchIn(identity.suVersionText.lowercase())) return unknown

        // 1a. 内核实时版本码（su -V）精确匹配
        val codes = if (liveCode == null) emptySet() else
            trusted.filter { it.installedVersionCode == liveCode }.map { it.spec.kind }.toSet() +
                ManagerCatalog.enabledSpecs.filter { it.builtinVersionCode == liveCode }.map { it.kind }

        // 1b. 运行时分支关键字与包名（su -v / debug get-manager / ksud --version / help）
        val runtime = listOf(identity.suVersionText, identity.runtimeHint, identity.versionLine, identity.helpLine)
        val branches = runtime.flatMap(::signatures).toSet()

        // 1c. 内核 debug get-manager 返回的 UID 对应的真实包名（正向识别 + 否决校验）
        val uidKind: ManagerKind? = if (identity.managerUid != null) {
            val matchedByUid = ManagerCatalog.enabledSpecs
                .filter { spec -> spec.candidatePackages.any { it in identity.uidPackages } }
                .map { it.kind }
                .toSet()
            if (matchedByUid.size > 1) return unknown
            val resolvedUidKind = matchedByUid.singleOrNull()
            // 若内核明确给出了一个 managerUid，但该 UID 对应包不属于当前任何已装 KSU 管理器（例如已卸载或异分支），
            // 仅当其对应的非空包名指向其他管理器时才作为否决条件。
            if (resolvedUidKind != null && installed.none { it.spec.kind == resolvedUidKind }) {
                return ManagerDetection(resolvedUidKind, DetectionSource.RUNTIME_SIGNATURE)
            }
            if (resolvedUidKind == null && identity.uidPackages.isNotEmpty()) return unknown
            resolvedUidKind
        } else null

        // 强证据冲突检查
        if (branches.size > 1) return unknown
        if (codes.isNotEmpty() && branches.any { it !in codes }) return unknown
        if (uidKind != null && codes.isNotEmpty() && uidKind !in codes) return unknown
        if (uidKind != null && branches.isNotEmpty() && uidKind !in branches) return unknown

        codes.singleOrNull()?.let { return ManagerDetection(it, DetectionSource.KERNEL_VERSION_CODE) }
        branches.singleOrNull()?.let { return ManagerDetection(it, DetectionSource.RUNTIME_SIGNATURE) }
        if (uidKind != null && installed.any { it.spec.kind == uidKind }) {
            return ManagerDetection(uidKind, DetectionSource.RUNTIME_SIGNATURE)
        }

        // 若多个已装管理器共享同一个 su -V 版本码冲突，停止继续向下猜测
        if (codes.size > 1) return unknown

        // 2. /data/adb/ksud SHA-256 精确匹配唯一已装管理器原生 CLI
        val hashes = hashMatches()
        if (hashes.size > 1) return unknown
        hashes.singleOrNull()?.let { hashKind ->
            // 当 su -V 已存在但远不同于该管理器已装版本码时（常见于旧管理器残留 /data/adb/ksud），拒绝用旧哈希错认
            val hashIns = trusted.firstOrNull { it.spec.kind == hashKind }
            val versionCodeFarDiverged = liveCode != null && hashIns?.installedVersionCode != null &&
                kotlin.math.abs(liveCode - hashIns.installedVersionCode) > 500L
            if (!versionCodeFarDiverged) {
                return ManagerDetection(hashKind, DetectionSource.KSUD_HASH)
            }
        }

        // 3. su -v / ksud --version 主版本号精确匹配唯一管理器
        val names = listOf(identity.suVersionText, identity.versionLine).mapNotNull {
            version.find(it)?.groupValues?.get(1)
        }.toSet()
        if (names.isNotEmpty()) {
            val name = names.singleOrNull() ?: return unknown
            val matches = trusted.filter { it.installedVersionName?.trim()?.trimStart('v', 'V') == name }
                .map { it.spec.kind }.toSet() +
                ManagerCatalog.enabledSpecs.filter { it.builtinVersionName == name }.map { it.kind }
            val kind = matches.singleOrNull()
            if (kind != null) {
                val verIns = trusted.firstOrNull { it.spec.kind == kind }
                val versionCodeFarDiverged = liveCode != null && verIns?.installedVersionCode != null &&
                    kotlin.math.abs(liveCode - verIns.installedVersionCode) > 500L
                if (!versionCodeFarDiverged) {
                    return ManagerDetection(kind, DetectionSource.VERSION_NAME)
                }
            }
            if (matches.size > 1) return unknown
        }

        // 4. 若内核版本码存在但与唯一已装管理器版本码差距极大，说明真正运行的管理器大概率已卸载，绝不强行张冠李戴
        val single = installed.singleOrNull() ?: return unknown
        if (inspections.any { it.status == ManagerInstallStatus.QUERY_RESTRICTED } ||
            single.signerTrusted == false
        ) return unknown
        if (liveCode != null && single.installedVersionCode != null &&
            kotlin.math.abs(liveCode - single.installedVersionCode) > 2000L
        ) {
            return unknown
        }
        return ManagerDetection(single.spec.kind, DetectionSource.SINGLE_INSTALLED_WEAK)
    }
}
