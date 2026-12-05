package com.dashroot.ui

internal enum class ManagerKind { KERNELSU, SUKISU_NOVA }

internal sealed interface CliNaming {
    data class Fixed(val fileName: String) : CliNaming

    data class Randomized(
        val excludedNames: Set<String>,
        val minBytes: Long,
        val pattern: Regex = Regex("^lib[a-zA-Z0-9_]{4,32}\\.so$"),
    ) : CliNaming
}

private val apkSha256Pattern = Regex("[0-9a-fA-F]{64}")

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
        builtinApkAsset = "manager/kernelsu-32680.apk",
        builtinApkSha256 = "b4a059ace71de2fa65cc7f12b1c58d55fc23ab25e057ee4230ce779742abe450",
        cliNaming = CliNaming.Fixed("libksud.so"),
        enabled = true,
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
        builtinVersionName = "3.0.0",
        builtinVersionCode = 35000L,
        builtinSignerSha256 = "947ae944f3de4ed4c21a7e4f7953ecf351bfa2b36239da37a34111ad29993eef",
        builtinApkAsset = "manager/sukisu-nova-35000.apk",
        builtinApkSha256 = "1202adb835a64d8b3df703da7884a2966f8728c131cffb29fb5f48d31d81ac85",
        cliNaming = CliNaming.Randomized(
            excludedNames = setOf("libadbroot.so", "libkptools.so", "libkernelsu.so"),
            minBytes = 2L * 1024L * 1024L,
        ),
        enabled = true,
    )

    val default: ManagerSpec = KERNELSU
    val all: List<ManagerSpec> = listOf(KERNELSU, SUKISU_NOVA)
    val enabledSpecs: List<ManagerSpec> = all.filter { it.enabled }

    fun spec(kind: ManagerKind): ManagerSpec = when (kind) {
        ManagerKind.KERNELSU -> KERNELSU
        ManagerKind.SUKISU_NOVA -> SUKISU_NOVA
    }

    fun findById(id: String?): ManagerSpec? {
        val key = id?.trim() ?: return null
        return all.firstOrNull {
            key.equals(it.id, ignoreCase = true) ||
                key.equals(it.legacyKey, ignoreCase = true) ||
                key.equals(it.displayName, ignoreCase = true)
        }
    }
}
