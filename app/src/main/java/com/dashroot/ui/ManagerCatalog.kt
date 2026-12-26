package com.dashroot.ui

internal enum class ManagerKind {
    KERNELSU,
    SUKISU_NOVA,
    KERNELSU_NEXT,
    BAKASU,
    FINASU,
}

internal sealed interface CliNaming {
    data class Fixed(val fileName: String) : CliNaming

    data class Randomized(
        val excludedNames: Set<String>,
        val minBytes: Long,
        val pattern: Regex = Regex("^lib[a-zA-Z0-9_]{4,32}\\.so$"),
    ) : CliNaming
}

private val apkSha256Pattern = Regex("[0-9a-fA-F]{64}")

internal data class ManagerUpdateSpec(
    val repository: String,
    val releaseApkPattern: Regex,
    val lkmAssetPattern: Regex? = null,
    val ksuinitAssetName: String? = null,
    val trustedSignerSha256: Set<String>,
    val enabled: Boolean = true,
) {
    init {
        require(repository.matches(Regex("""[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+""")) && ".." !in repository)
        require(trustedSignerSha256.isNotEmpty() && trustedSignerSha256.all {
            it.matches(apkSha256Pattern) && it == it.lowercase()
        })
    }
}

internal data class ManagerSpec(
    val kind: ManagerKind,
    val id: String,
    val legacyKey: String,
    val displayName: String,
    val prDisplayName: String,
    val officialPackage: String,
    val prPackage: String?,
    val activityClass: String,
    val builtinVersionName: String?,
    val builtinVersionCode: Long?,
    val builtinSignerSha256: String,
    val builtinApkAsset: String?,
    val builtinApkSha256: String?,
    val cliNaming: CliNaming,
    val enabled: Boolean,
    val updateSpec: ManagerUpdateSpec? = null,
    val shortSummary: String = "",
    val fallbackIconRes: Int? = null,
) {
    val hasCompleteBuiltinApk: Boolean
        get() = !builtinVersionName.isNullOrBlank() &&
            builtinVersionCode != null && builtinVersionCode > 0L &&
            builtinApkAsset?.substringAfterLast('/')?.let {
                it.endsWith(".apk", ignoreCase = true) && it.dropLast(4).isNotBlank()
            } == true &&
            builtinApkSha256?.matches(apkSha256Pattern) == true

    val candidatePackages: List<String>
        get() = listOfNotNull(officialPackage, prPackage)
}

internal object ManagerCatalog {
    private const val SUKISU_NOVA_SIGNER = "947ae944f3de4ed4c21a7e4f7953ecf351bfa2b36239da37a34111ad29993eef"
    private const val KERNELSU_NEXT_SIGNER = "79e590113c4c4c0c222978e413a5faa801666957b1212a328e46c00c69821bf7"
    private const val BAKASU_SIGNER = "d3469712b6214462764a1d8d3e5cbe1d6819a0b629791b9f4101867821f1df64"
    private const val FINASU_SIGNER = "2d89b50aaf1db013c2b6738f973f48b62ea21a3a8d7216bfec3521065d448458"

    val KERNELSU = ManagerSpec(
        kind = ManagerKind.KERNELSU,
        id = "kernelsu",
        legacyKey = "KernelSU",
        displayName = "KernelSU",
        prDisplayName = "KernelSU PR",
        officialPackage = BUILTIN_MANAGER_PACKAGE,
        prPackage = "me.weishu.kernelsu.pr",
        activityClass = "me.weishu.kernelsu.ui.MainActivity",
        builtinVersionName = BUILTIN_MANAGER_VERSION,
        builtinVersionCode = BUILTIN_MANAGER_CODE,
        builtinSignerSha256 = BUILTIN_MANAGER_SIGNER_SHA256,
        builtinApkAsset = "manager/kernelsu-32767.apk",
        builtinApkSha256 = "6ec8cf9be90b88328e9298702b43be42c1d12f8843c34dddf8de6bee38115790",
        cliNaming = CliNaming.Fixed("libksud.so"),
        enabled = true,
        updateSpec = ManagerUpdateSpec(
            repository = "tiann/KernelSU",
            releaseApkPattern = Regex("""^KernelSU_v(\d+(?:\.\d+)+)_(\d+)-release\.apk$"""),
            lkmAssetPattern = Regex("""^lkm-aarch64-(android\d+-\d+\.\d+)_kernelsu\.ko$"""),
            ksuinitAssetName = "ksuinit-aarch64",
            trustedSignerSha256 = setOf(BUILTIN_MANAGER_SIGNER_SHA256),
        ),
        shortSummary = "官方主线，唯一内置配套，支持离线与云端双源校验",
        fallbackIconRes = null,
    )

    val SUKISU_NOVA = ManagerSpec(
        kind = ManagerKind.SUKISU_NOVA,
        id = "sukisu-nova",
        legacyKey = "SukiSU Nova",
        displayName = "SukiSU Nova",
        prDisplayName = "SukiSU PR",
        officialPackage = "com.sukisu.nova",
        prPackage = "com.sukisu.nova.pr",
        activityClass = "com.sukisu.nova.ui.MainActivity",
        builtinVersionName = null,
        builtinVersionCode = null,
        builtinSignerSha256 = SUKISU_NOVA_SIGNER,
        builtinApkAsset = null,
        builtinApkSha256 = null,
        cliNaming = CliNaming.Randomized(
            excludedNames = setOf(
                "libadbroot.so",
                "libkptools.so",
                "libkernelsu.so",
                "libandroidx.graphics.path.so",
                "libdatastore_shared_counter.so",
            ),
            minBytes = 2L * 1024L * 1024L,
        ),
        enabled = true,
        updateSpec = ManagerUpdateSpec(
            repository = "SukiSU-Nova/SukiSU-Nova",
            releaseApkPattern = Regex("""^SukiSU_Nova_v(\d+(?:\.\d+)+)_(\d+)-arm64-v8a-release\.apk$"""),
            lkmAssetPattern = Regex("""^lkm-aarch64-(android\d+-\d+\.\d+)_kernelsu\.ko$"""),
            ksuinitAssetName = "ksuinit-aarch64",
            trustedSignerSha256 = setOf(SUKISU_NOVA_SIGNER),
        ),
        shortSummary = "社区增强分支，支持 KPM / SUSFS 与随机化 CLI，联网验真获取",
        fallbackIconRes = R.drawable.ic_sukisu_official_fg,
    )

    val KERNELSU_NEXT = ManagerSpec(
        kind = ManagerKind.KERNELSU_NEXT,
        id = "kernelsu-next",
        legacyKey = "KernelSU-Next",
        displayName = "KernelSU-Next",
        prDisplayName = "KernelSU-Next PR",
        officialPackage = "com.rifsxd.ksunext",
        prPackage = null,
        activityClass = "com.rifsxd.ksunext.ui.MainActivity",
        builtinVersionName = null,
        builtinVersionCode = null,
        builtinSignerSha256 = KERNELSU_NEXT_SIGNER,
        builtinApkAsset = null,
        builtinApkSha256 = null,
        cliNaming = CliNaming.Fixed("libksud.so"),
        enabled = true,
        updateSpec = ManagerUpdateSpec(
            repository = "KernelSU-Next/KernelSU-Next",
            releaseApkPattern = Regex("""^KernelSU_Next_v(\d+(?:\.\d+)+)_(\d+)-release\.apk$"""),
            lkmAssetPattern = Regex("""^aarch64_(android\d+-\d+\.\d+)_kernelsu\.ko$"""),
            ksuinitAssetName = null,
            trustedSignerSha256 = setOf(KERNELSU_NEXT_SIGNER),
        ),
        shortSummary = "活跃衍生分支，附带同源 LKM 模块与内置 ksuinit，联网验真获取",
        fallbackIconRes = R.drawable.ic_ksunext_official_fg,
    )

    val BAKASU = ManagerSpec(
        kind = ManagerKind.BAKASU,
        id = "bakasu",
        legacyKey = "BakaSU",
        displayName = "BakaSU",
        prDisplayName = "BakaSU PR",
        officialPackage = "com.resukisu.resukisu",
        prPackage = "org.bakasu.bakasu",
        activityClass = "org.bakasu.bakasu.ui.MainActivity",
        builtinVersionName = null,
        builtinVersionCode = null,
        builtinSignerSha256 = BAKASU_SIGNER,
        builtinApkAsset = null,
        builtinApkSha256 = null,
        cliNaming = CliNaming.Fixed("libksud.so"),
        enabled = true,
        updateSpec = ManagerUpdateSpec(
            repository = "Baka-SU/BakaSU",
            releaseApkPattern = Regex("""^BakaSU_v(\d+(?:\.\d+)+)_(\d+)-arm64-v8a-release\.apk$"""),
            lkmAssetPattern = null,
            ksuinitAssetName = null,
            trustedSignerSha256 = setOf(BAKASU_SIGNER),
        ),
        shortSummary = "集成全系 GKI LKM 于单包 CLI，轻量极简，联网验真获取",
        fallbackIconRes = R.drawable.ic_bakasu_official_fg,
    )

    val FINASU = ManagerSpec(
        kind = ManagerKind.FINASU,
        id = "finasu",
        legacyKey = "FinaSU",
        displayName = "FinaSU",
        prDisplayName = "FinaSU PR",
        officialPackage = "me.yuki.fina",
        prPackage = null,
        activityClass = "me.yuki.fina.ui.MainActivity",
        builtinVersionName = null,
        builtinVersionCode = null,
        builtinSignerSha256 = FINASU_SIGNER,
        builtinApkAsset = null,
        builtinApkSha256 = null,
        cliNaming = CliNaming.Fixed("libksud.so"),
        enabled = true,
        updateSpec = ManagerUpdateSpec(
            repository = "LyraVoid/FinaSU",
            releaseApkPattern = Regex("""^FinaSU_v(\d+(?:\.\d+)+)_(\d+)-release\.apk$"""),
            lkmAssetPattern = Regex("""^aarch64_(android\d+-\d+\.\d+)_kernelsu\.ko$"""),
            ksuinitAssetName = "aarch64_ksuinit",
            trustedSignerSha256 = setOf(FINASU_SIGNER),
        ),
        shortSummary = "内置 FolkZygisk / Sui 与 SUSFS 隐藏，同源 LKM 联网验真获取",
        fallbackIconRes = R.drawable.ic_finasu_official_fg,
    )

    val default: ManagerSpec = KERNELSU
    val all: List<ManagerSpec> = listOf(KERNELSU, SUKISU_NOVA, KERNELSU_NEXT, BAKASU, FINASU)
    val enabledSpecs: List<ManagerSpec> = all.filter { it.enabled }

    fun spec(kind: ManagerKind): ManagerSpec = when (kind) {
        ManagerKind.KERNELSU -> KERNELSU
        ManagerKind.SUKISU_NOVA -> SUKISU_NOVA
        ManagerKind.KERNELSU_NEXT -> KERNELSU_NEXT
        ManagerKind.BAKASU -> BAKASU
        ManagerKind.FINASU -> FINASU
    }

    fun findById(id: String?): ManagerSpec? {
        val key = id?.trim() ?: return null
        return all.firstOrNull {
            key.equals(it.id, ignoreCase = true) ||
                key.equals(it.legacyKey, ignoreCase = true) ||
                key.equals(it.displayName, ignoreCase = true) ||
                key.equals(it.officialPackage, ignoreCase = true)
        }
    }
}
