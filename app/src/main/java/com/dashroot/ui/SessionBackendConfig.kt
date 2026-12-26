package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** Profile 来源分类：既有 GhostLock 内置、新扩展目录内置、设备端外部热加载目录。 */
internal enum class ProfileSourceKind(val label: String) {
    BUNDLED_GHOSTLOCK("内置 GhostLock"),
    BUNDLED_EXT("内置扩展目录"),
    EXTERNAL_EXT("外置 ExtProfiles"),
}

/** 一份可供临时会话后端使用的 Profile 描述条目。 */
internal data class ProfileEntry(
    val id: String,
    val displayName: String,
    val source: ProfileSourceKind,
    /** 内置来源为 assets 相对路径（如 `profiles/gki_*.bin` 或 `ext_profiles/...`）；外置来源为绝对文件路径。 */
    val assetOrPath: String,
    val backendHint: TempSessionBackendKind?,
    val kernelRelease: String,
    val sizeBytes: Long = 0L,
    val deviceModel: String = "",
    /** 可选配对 kallsyms 文件（Re98260 必需；内置为 assets 相对路径，外置为绝对文件路径）。 */
    val kallsymsAssetOrPath: String = "",
)

/** 用户在「设置 → 会话后端与 Profile」里配置的手动覆写项（空串表示自动匹配）。 */
internal data class SessionBackendOverride(
    val forcedBackendLibrary: String = "",
    val forcedProfileId: String = "",
) {
    val hasBackendOverride: Boolean get() = forcedBackendLibrary.isNotBlank()
    val hasProfileOverride: Boolean get() = forcedProfileId.isNotBlank()
    val hasAnyOverride: Boolean get() = hasBackendOverride || hasProfileOverride
}

/** 运行时探测到的一个原生 `.so` 后端候选。 */
internal data class DiscoveredBackend(
    val spec: TempSessionBackendSpec,
    val exists: Boolean,
    val sha256: String,
    val shaMatches: Boolean,
    val dynamicCustom: Boolean = false,
) {
    val ready: Boolean get() = exists && shaMatches
}

/** 最终决策好的临时会话执行方案（供临时 Root 页展示与 TempSessionWorker 实际执行共用）。 */
internal data class ResolvedSessionPlan(
    val backend: TempSessionBackendSpec?,
    val backendForced: Boolean,
    val profile: ProfileEntry?,
    val profileForced: Boolean,
    val summary: String,
) {
    /** 展示在「检查设备环境」胶囊里的方案编号：`43499` / `98260` / `Re98260` / `未匹配`。 */
    val planCode: String get() = backend?.shortCode ?: "未匹配"
    /** `98260` 与 `Re98260` 均需要通过内置无线调试（UID 2000）通道执行。 */
    val requiresWirelessAdb: Boolean
        get() = backend?.kind == TempSessionBackendKind.TB322_EXT || backend?.kind == TempSessionBackendKind.RE98260
}

/** 设置页覆写配置持久化与响应式状态流。 */
internal object SessionBackendPrefs {
    private const val PREFS = "dashroot_session_backend"
    private const val KEY_BACKEND = "forced_backend_library"
    private const val KEY_PROFILE = "forced_profile_id"

    private val mutable = MutableStateFlow(SessionBackendOverride())
    val state = mutable.asStateFlow()

    fun load(context: Context): SessionBackendOverride {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val loaded = SessionBackendOverride(
            forcedBackendLibrary = prefs.getString(KEY_BACKEND, "").orEmpty().trim(),
            forcedProfileId = prefs.getString(KEY_PROFILE, "").orEmpty().trim(),
        )
        mutable.value = loaded
        return loaded
    }

    fun update(context: Context, override: SessionBackendOverride) {
        val clean = SessionBackendOverride(
            forcedBackendLibrary = override.forcedBackendLibrary.trim(),
            forcedProfileId = override.forcedProfileId.trim(),
        )
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BACKEND, clean.forcedBackendLibrary)
            .putString(KEY_PROFILE, clean.forcedProfileId)
            .apply()
        mutable.value = clean
    }

    fun clear(context: Context) = update(context, SessionBackendOverride())

    fun badgeSummary(override: SessionBackendOverride): String = when {
        !override.hasAnyOverride -> "自动匹配"
        override.hasBackendOverride && override.hasProfileOverride ->
            "已强选 ${override.forcedBackendLibrary.removePrefix("lib").removeSuffix(".so")} + Profile"
        override.hasBackendOverride -> "已强选 ${override.forcedBackendLibrary}"
        else -> "已强选 Profile"
    }
}

/**
 * 统一的后端与三线 Profile 目录扫描与匹配引擎（纯判定部分无 Android 依赖，便于单测）。
 *
 * 目录分工：
 * - `assets/profiles/`：既有原厂 A15/A16 GhostLock (`43499`) 专用 `gki_*.bin`（零改动）；
 * - `assets/ext_profiles/98260/`：原厂 A17 (`98260`) 专用目录；
 * - `assets/ext_profiles/Re98260/`：第三方已知移植 ROM (`Re98260`) 专用 `.c982` + `kallsyms` 目录；
 * - `/storage/emulated/0/TempFiles/ExtProfiles/`（含子目录 `Re98260/`、`98260/`）：设备端热加载目录。
 */
internal object SessionProfileCatalog {

    const val ASSETS_GHOSTLOCK_DIR = "profiles"
    const val ASSETS_EXT_DIR = "ext_profiles"
    const val EXTERNAL_EXT_DIR_NAME = "ExtProfiles"

    /** 属于 DashRoot 自身或管理器/修补工具而非临时会话后端的 `.so` 名单。 */
    private val NON_BACKEND_LIBRARIES = setOf(
        "libadb.so",
        "libextract.so",
        "libksud.so",
        "libkptools.so",
        "libmagiskboot.so",
        "libandroidx.graphics.path.so",
    )

    private val PROFILE_EXTENSIONS = setOf("bin", "c982", "conf", "json", "profile", "dat")

    fun externalExtProfilesDir(): File = File(WorkspacePaths.root(), EXTERNAL_EXT_DIR_NAME)

    /** 判定当前设备是否为「硬件 Y700 四代但运行第三方移植 ROM」（所有移植 ROM 仅允许走 Re98260）。 */
    fun isPortedTargetDevice(device: DetectedDevice): Boolean =
        device.confirmedPortedTarget ||
            device.suspectedPortedTarget ||
            device.unmatchedPortedRom ||
            (device.matchesPlannedRange && device.zuxosVersion == null && !device.system.startsWith("ZUXOS", ignoreCase = true))

    /**
     * 启动时轻量核验当前宿主机内核版本是否存在成对的 `Re98260` Profile（`.c982` + 配对 `kallsyms`）。
     *
     * 仅检查外置 `TempFiles/ExtProfiles`（含 `Re98260/` 子目录）与内置 `assets/ext_profiles/Re98260/`，
     * 绝不读取数 MB 的 `kallsyms` 文本内容，确保启动首帧零卡顿。
     */
    fun hasRe98260ProfileForKernel(context: Context, uname: String?): Boolean {
        val cleanUname = uname?.trim().orEmpty()
        if (cleanUname.isEmpty()) return false

        // 1) 设备端外置热加载目录（优先）
        val extDirs = listOf(
            File(externalExtProfilesDir(), "Re98260"),
            externalExtProfilesDir(),
        )
        for (dir in extDirs) {
            if (!dir.isDirectory) continue
            val files = runCatching { dir.listFiles()?.filter { it.isFile } }.getOrNull().orEmpty()
            val names = files.map { it.name }
            for (file in files) {
                if (!file.name.endsWith(".c982", ignoreCase = true) || file.length() != C982ProfileBin.EXACT_SIZE.toLong()) {
                    continue
                }
                val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
                if (C982ProfileBin.releaseOf(bytes) != cleanUname) continue
                val ksName = findPairedKallsymsName(file.name, names) ?: continue
                val ksFile = File(dir, ksName)
                if (ksFile.isFile && ksFile.length() > 0L) return true
            }
        }

        // 2) 内置 assets/ext_profiles/Re98260/
        val assets = context.assets
        val bundledDir = "$ASSETS_EXT_DIR/Re98260"
        val subEntries = runCatching { assets.list(bundledDir)?.toList() }.getOrNull().orEmpty()
        if (subEntries.isEmpty()) return false
        val subEntrySet = subEntries.toHashSet()
        if ("manifest.json" in subEntrySet) {
            val manifestText = runCatching {
                assets.open("$bundledDir/manifest.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
            if (!manifestText.isNullOrBlank()) {
                for (entry in parseExtManifest(manifestText, bundledDir)) {
                    val fileName = entry.assetOrPath.substringAfterLast('/')
                    val ksName = entry.kallsymsAssetOrPath.substringAfterLast('/')
                    if (fileName !in subEntrySet || ksName.isBlank() || ksName !in subEntrySet) continue
                    val rel = entry.kernelRelease.ifBlank {
                        runCatching {
                            assets.open(entry.assetOrPath).use { C982ProfileBin.releaseOf(it.readBytes()) }
                        }.getOrDefault("")
                    }
                    if (rel == cleanUname) return true
                }
            }
        }
        for (fileName in subEntries) {
            if (!fileName.endsWith(".c982", ignoreCase = true)) continue
            val ksName = findPairedKallsymsName(fileName, subEntries) ?: continue
            if (ksName !in subEntrySet) continue
            val rel = runCatching {
                assets.open("$bundledDir/$fileName").use { C982ProfileBin.releaseOf(it.readBytes()) }
            }.getOrDefault("")
            if (rel == cleanUname) return true
        }
        return false
    }

    /** 发现本机已注册后端以及额外放入 `nativeLibraryDir` 的自定义后端 `.so`。 */
    fun discoverBackends(nativeLibraryDir: File?): List<DiscoveredBackend> {
        val result = ArrayList<DiscoveredBackend>()
        val knownNames = HashSet<String>()
        for (spec in TempSessionBackendRegistry.all) {
            knownNames.add(spec.libraryName)
            val file = nativeLibraryDir?.let { File(it, spec.libraryName) }
            val check = if (file != null) {
                TempSessionBackendRegistry.verifyBinaryIntegrity(file, spec)
            } else {
                BinaryCheckResult.Missing(spec.libraryName, spec.libraryName)
            }
            result.add(
                when (check) {
                    is BinaryCheckResult.Ready -> DiscoveredBackend(spec, exists = true, sha256 = check.sha256, shaMatches = true)
                    is BinaryCheckResult.ShaMismatch -> DiscoveredBackend(spec, exists = true, sha256 = check.actual, shaMatches = false)
                    is BinaryCheckResult.Missing -> DiscoveredBackend(spec, exists = false, sha256 = "", shaMatches = true)
                },
            )
        }
        // 自动发现未来额外放入 nativeLibraryDir 的自定义后端 .so，支持直接强选
        if (nativeLibraryDir != null && nativeLibraryDir.isDirectory) {
            nativeLibraryDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("lib") && it.name.endsWith(".so") }
                ?.sortedBy { it.name }
                ?.forEach { extra ->
                    if (extra.name in knownNames || extra.name in NON_BACKEND_LIBRARIES) return@forEach
                    val customSpec = TempSessionBackendRegistry.customSpecFor(extra.name)
                    val sha = runCatching { sha256OfFile(extra) }.getOrDefault("")
                    result.add(
                        DiscoveredBackend(
                            spec = customSpec,
                            exists = true,
                            sha256 = sha,
                            shaMatches = true,
                            dynamicCustom = true,
                        ),
                    )
                }
        }
        return result
    }

    /** 扫描所有内置（旧 profiles + 新 ext_profiles）与外置（TempFiles/ExtProfiles 及子目录）Profile。 */
    fun scanAllProfiles(context: Context): List<ProfileEntry> {
        val out = ArrayList<ProfileEntry>()
        val assets = context.assets

        // 1) 既有 GhostLock profiles/
        val ghostFiles = runCatching {
            assets.list(ASSETS_GHOSTLOCK_DIR)?.filter { it.endsWith(".bin") }?.sorted()
        }.getOrNull().orEmpty().ifEmpty { TempSessionWorker.BUNDLED_PROFILES }
        for (name in ghostFiles) {
            val bytes = runCatching {
                assets.open("$ASSETS_GHOSTLOCK_DIR/$name").use { it.readBytes() }
            }.getOrNull() ?: continue
            val release = GhProfileBin.releaseOf(bytes)
            out.add(
                ProfileEntry(
                    id = "ghostlock:$name",
                    displayName = name.removeSuffix(".bin"),
                    source = ProfileSourceKind.BUNDLED_GHOSTLOCK,
                    assetOrPath = "$ASSETS_GHOSTLOCK_DIR/$name",
                    backendHint = TempSessionBackendKind.GHOSTLOCK,
                    kernelRelease = release,
                    sizeBytes = bytes.size.toLong(),
                ),
            )
        }

        // 2) 新内置扩展目录 ext_profiles/（98260 / Re98260 / tb322-ext，支持 manifest.json + 成对 .c982 自动发现）
        val declaredExtAssets = HashSet<String>()
        val extRootEntries = runCatching { assets.list(ASSETS_EXT_DIR)?.sorted() }.getOrNull().orEmpty()
        for (child in extRootEntries) {
            val childPath = "$ASSETS_EXT_DIR/$child"
            val subEntries = runCatching { assets.list(childPath)?.sorted() }.getOrNull().orEmpty()
            if (subEntries.isNotEmpty()) {
                val folderHint = backendHintForFolder(child)
                if ("manifest.json" in subEntries) {
                    val manifestText = runCatching {
                        assets.open("$childPath/manifest.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    }.getOrNull()
                    if (!manifestText.isNullOrBlank()) {
                        parseExtManifest(manifestText, childPath).forEach { entry ->
                            val bytes = runCatching {
                                assets.open(entry.assetOrPath).use { it.readBytes() }
                            }.getOrNull() ?: return@forEach
                            val resolvedRelease = entry.kernelRelease.ifBlank {
                                if (entry.assetOrPath.endsWith(".c982", ignoreCase = true)) C982ProfileBin.releaseOf(bytes)
                                else if (entry.assetOrPath.endsWith(".bin", ignoreCase = true)) GhProfileBin.releaseOf(bytes)
                                else ""
                            }
                            declaredExtAssets.add(entry.assetOrPath)
                            out.add(entry.copy(sizeBytes = bytes.size.toLong(), kernelRelease = resolvedRelease))
                        }
                    }
                }
                for (fileName in subEntries) {
                    if (fileName.equals("manifest.json", ignoreCase = true) ||
                        fileName.equals("README.txt", ignoreCase = true)
                    ) continue
                    val fullAsset = "$childPath/$fileName"
                    if (fullAsset in declaredExtAssets) continue
                    val ext = fileName.substringAfterLast('.', "").lowercase()
                    if (ext !in PROFILE_EXTENSIONS) continue
                    val bytes = runCatching { assets.open(fullAsset).use { it.readBytes() } }.getOrNull() ?: continue
                    val parsedRelease = when (ext) {
                        "c982" -> C982ProfileBin.releaseOf(bytes)
                        "bin" -> GhProfileBin.releaseOf(bytes)
                        else -> ""
                    }
                    val pairedKallsyms = if (ext == "c982") {
                        findPairedKallsymsName(fileName, subEntries)?.let { "$childPath/$it" }.orEmpty()
                    } else ""
                    val hint = if (ext == "c982") TempSessionBackendKind.RE98260 else folderHint
                    out.add(
                        ProfileEntry(
                            id = "ext:$child/$fileName",
                            displayName = "$child / ${fileName.removeSuffix(".c982")}",
                            source = ProfileSourceKind.BUNDLED_EXT,
                            assetOrPath = fullAsset,
                            backendHint = hint,
                            kernelRelease = parsedRelease,
                            sizeBytes = bytes.size.toLong(),
                            kallsymsAssetOrPath = pairedKallsyms,
                        ),
                    )
                }
            } else {
                if (child.equals("README.txt", ignoreCase = true) || child.equals("manifest.json", ignoreCase = true)) continue
                val ext = child.substringAfterLast('.', "").lowercase()
                if (ext !in PROFILE_EXTENSIONS) continue
                val bytes = runCatching { assets.open(childPath).use { it.readBytes() } }.getOrNull() ?: continue
                val parsedRelease = when (ext) {
                    "c982" -> C982ProfileBin.releaseOf(bytes)
                    "bin" -> GhProfileBin.releaseOf(bytes)
                    else -> ""
                }
                val pairedKallsyms = if (ext == "c982") {
                    findPairedKallsymsName(child, extRootEntries)?.let { "$ASSETS_EXT_DIR/$it" }.orEmpty()
                } else ""
                out.add(
                    ProfileEntry(
                        id = "ext:$child",
                        displayName = child,
                        source = ProfileSourceKind.BUNDLED_EXT,
                        assetOrPath = childPath,
                        backendHint = if (ext == "c982") TempSessionBackendKind.RE98260 else TempSessionBackendKind.TB322_EXT,
                        kernelRelease = parsedRelease,
                        sizeBytes = bytes.size.toLong(),
                        kallsymsAssetOrPath = pairedKallsyms,
                    ),
                )
            }
        }

        // 3) 设备端外置热加载目录 TempFiles/ExtProfiles/（支持根目录及子目录如 Re98260/、98260/）
        scanExternalDirectory(externalExtProfilesDir(), out)
        return out
    }

    /** 根据 `.c982` 文件名在同一目录中自动匹配成对的 `kallsyms` 文本文件。 */
    internal fun findPairedKallsymsName(c982FileName: String, siblingNames: List<String>): String? {
        val stem = c982FileName.substringBeforeLast('.')
        val tag = stem.removePrefix("kernel-").removePrefix("profile-")
        val candidates = listOf(
            "kallsyms-$tag.txt",
            "kallsyms_$tag.txt",
            "$stem.kallsyms.txt",
            "$stem.txt",
            "kallsyms.txt",
        )
        for (cand in candidates) {
            val hit = siblingNames.firstOrNull { it.equals(cand, ignoreCase = true) }
            if (hit != null) return hit
        }
        return siblingNames.firstOrNull {
            it.endsWith(".txt", ignoreCase = true) && it.contains(tag, ignoreCase = true)
        }
    }

    private fun backendHintForFolder(folderName: String): TempSessionBackendKind = when {
        folderName.equals("Re98260", ignoreCase = true) || folderName.equals("re98260", ignoreCase = true) ->
            TempSessionBackendKind.RE98260
        folderName.equals("ghostlock", ignoreCase = true) || folderName.equals("43499", ignoreCase = true) ->
            TempSessionBackendKind.GHOSTLOCK
        else -> TempSessionBackendKind.TB322_EXT
    }

    /** 扫描外部目录（含一层子目录，如 `Re98260/`、`98260/`）里的自定义 profile 文件（纯文件 IO，便于单元测试）。 */
    fun scanExternalDirectory(
        dir: File,
        target: MutableList<ProfileEntry> = ArrayList(),
        relPrefix: String = "",
    ): List<ProfileEntry> {
        if (!dir.isDirectory) return target
        runCatching {
            val children = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
            val fileNames = children.filter { it.isFile }.map { it.name }
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory && relPrefix.isEmpty()) {
                    scanExternalDirectory(child, target, relPrefix = child.name)
                    continue
                }
                if (!child.isFile || child.length() <= 0L) continue
                val ext = child.name.substringAfterLast('.', "").lowercase()
                if (ext !in PROFILE_EXTENSIONS) continue
                val (release, hint, pairedKallsyms) = when (ext) {
                    "c982" -> {
                        val bytes = runCatching { child.readBytes() }.getOrNull() ?: ByteArray(0)
                        val rel = C982ProfileBin.releaseOf(bytes)
                        val ks = findPairedKallsymsName(child.name, fileNames)
                            ?.let { File(dir, it).absolutePath }
                            .orEmpty()
                        Triple(rel, TempSessionBackendKind.RE98260, ks)
                    }
                    "bin" -> {
                        val rel = runCatching {
                            FileInputStream(child).use { input ->
                                val head = ByteArray(minOf(child.length(), 4096L).toInt())
                                val n = input.read(head)
                                if (n > 18) GhProfileBin.releaseOf(head.copyOf(n)) else ""
                            }
                        }.getOrDefault("")
                        Triple(
                            rel,
                            if (rel.isNotEmpty()) TempSessionBackendKind.GHOSTLOCK else backendHintForFolder(relPrefix),
                            "",
                        )
                    }
                    else -> Triple("", backendHintForFolder(relPrefix), "")
                }
                val idSuffix = if (relPrefix.isEmpty()) child.name else "$relPrefix/${child.name}"
                val display = if (relPrefix.isEmpty()) child.name else "$relPrefix / ${child.name}"
                target.add(
                    ProfileEntry(
                        id = "external:$idSuffix",
                        displayName = display,
                        source = ProfileSourceKind.EXTERNAL_EXT,
                        assetOrPath = child.absolutePath,
                        backendHint = hint,
                        kernelRelease = release,
                        sizeBytes = child.length(),
                        kallsymsAssetOrPath = pairedKallsyms,
                    ),
                )
            }
        }
        return target
    }

    private val MANIFEST_BACKEND_ID = Regex(""""backendId"\s*:\s*"([^"]*)"""")
    private val MANIFEST_PROFILES_BLOCK = Regex(""""profiles"\s*:\s*\[([\s\S]*?)]""")
    private val MANIFEST_OBJECT_BLOCK = Regex("""\{([^{}]*)\}""")
    private val MANIFEST_STRING_FIELD = Regex(""""([A-Za-z0-9_]+)"\s*:\s*"((?:\\.|[^"\\])*)"""")

    /** 解析 `ext_profiles/<dir>/manifest.json` 中的 `profiles` 数组（纯 Kotlin 无 Android 依赖，便于 JVM 单测）。 */
    fun parseExtManifest(jsonText: String, baseAssetDir: String): List<ProfileEntry> {
        val list = ArrayList<ProfileEntry>()
        val backendId = MANIFEST_BACKEND_ID.find(jsonText)?.groupValues?.get(1)?.trim().orEmpty()
        val arrayBody = MANIFEST_PROFILES_BLOCK.find(jsonText)?.groupValues?.get(1) ?: return list
        for (objMatch in MANIFEST_OBJECT_BLOCK.findAll(arrayBody)) {
            val fields = HashMap<String, String>()
            for (kv in MANIFEST_STRING_FIELD.findAll(objMatch.groupValues[1])) {
                fields[kv.groupValues[1]] = kv.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\")
            }
            val file = fields["file"]?.trim().orEmpty()
            if (file.isEmpty() || file.contains("..")) continue
            val kallsyms = fields["kallsyms"]?.trim().orEmpty().takeIf { it.isNotEmpty() && !it.contains("..") }.orEmpty()
            val relAsset = "$baseAssetDir/$file"
            val relKallsyms = if (kallsyms.isNotEmpty()) "$baseAssetDir/$kallsyms" else ""
            val name = fields["displayName"]?.trim().orEmpty().ifEmpty { file }
            val kernel = fields["kernelRelease"]?.trim().orEmpty()
            val model = fields["deviceModel"]?.trim().orEmpty()
            val hint = when {
                backendId.equals("Re98260", ignoreCase = true) || file.endsWith(".c982", ignoreCase = true) ->
                    TempSessionBackendKind.RE98260
                backendId.equals("ghostlock", ignoreCase = true) || backendId.equals("43499", ignoreCase = true) ->
                    TempSessionBackendKind.GHOSTLOCK
                else -> TempSessionBackendKind.TB322_EXT
            }
            list.add(
                ProfileEntry(
                    id = "ext:${baseAssetDir.removePrefix("$ASSETS_EXT_DIR/")}/$file",
                    displayName = name,
                    source = ProfileSourceKind.BUNDLED_EXT,
                    assetOrPath = relAsset,
                    backendHint = hint,
                    kernelRelease = kernel,
                    deviceModel = model,
                    kallsymsAssetOrPath = relKallsyms,
                ),
            )
        }
        return list
    }

    /** 读取指定 ProfileEntry 的原始字节。 */
    fun readProfileBytes(context: Context, entry: ProfileEntry): ByteArray? = runCatching {
        when (entry.source) {
            ProfileSourceKind.BUNDLED_GHOSTLOCK,
            ProfileSourceKind.BUNDLED_EXT,
            -> context.assets.open(entry.assetOrPath).use { it.readBytes() }
            ProfileSourceKind.EXTERNAL_EXT -> File(entry.assetOrPath).readBytes()
        }
    }.getOrNull()

    /** 将指定 ProfileEntry 配对的 kallsyms 流式复制到目标文件（避免 4~64MB 文本在堆上整块分配）。 */
    fun copyKallsymsTo(context: Context, entry: ProfileEntry, destination: File): Boolean {
        if (entry.kallsymsAssetOrPath.isBlank()) return false
        return runCatching {
            destination.parentFile?.mkdirs()
            val input = when (entry.source) {
                ProfileSourceKind.BUNDLED_GHOSTLOCK,
                ProfileSourceKind.BUNDLED_EXT,
                -> context.assets.open(entry.kallsymsAssetOrPath)
                ProfileSourceKind.EXTERNAL_EXT -> FileInputStream(File(entry.kallsymsAssetOrPath))
            }
            input.use { src ->
                destination.outputStream().use { dst ->
                    src.copyTo(dst, bufferSize = 32 * 1024)
                    dst.fd.sync()
                }
            }
            destination.isFile && destination.length() > 0L
        }.getOrDefault(false)
    }

    /**
     * 纯三线路由裁决：综合本机 `uname -r`、是否第三方移植 ROM、安全补丁、已发现后端、所有已扫描 Profile 与用户覆写设置，
     * 给出本次临时会话应当执行的唯一方案。
     */
    fun resolvePlan(
        uname: String,
        backends: List<DiscoveredBackend>,
        profiles: List<ProfileEntry>,
        override: SessionBackendOverride,
        securityPatch: String? = null,
        isPortedRom: Boolean = false,
    ): ResolvedSessionPlan {
        val cleanUname = uname.trim()
        val forcedProfile = override.forcedProfileId.takeIf { it.isNotBlank() }
            ?.let { id -> profiles.firstOrNull { it.id == id } }
        val autoGhostProfile = profiles.firstOrNull {
            it.source == ProfileSourceKind.BUNDLED_GHOSTLOCK && cleanUname.isNotEmpty() && it.kernelRelease == cleanUname
        }
        // 第三方热加载目录优先于内置 Re98260，方便用户免重编热更测试新移植 ROM Profile
        val autoRe98260Profile = profiles.firstOrNull {
            it.source == ProfileSourceKind.EXTERNAL_EXT &&
                it.backendHint == TempSessionBackendKind.RE98260 &&
                cleanUname.isNotEmpty() &&
                it.kernelRelease == cleanUname &&
                it.kallsymsAssetOrPath.isNotBlank()
        } ?: profiles.firstOrNull {
            it.backendHint == TempSessionBackendKind.RE98260 &&
                cleanUname.isNotEmpty() &&
                it.kernelRelease == cleanUname &&
                it.kallsymsAssetOrPath.isNotBlank()
        }
        val autoTb322ExtProfile = profiles.firstOrNull {
            it.source != ProfileSourceKind.BUNDLED_GHOSTLOCK &&
                it.backendHint == TempSessionBackendKind.TB322_EXT &&
                cleanUname.isNotEmpty() &&
                it.kernelRelease == cleanUname
        }

        val backendForced = override.hasBackendOverride
        val resolvedBackend: TempSessionBackendSpec? = if (backendForced) {
            backends.firstOrNull { it.spec.libraryName == override.forcedBackendLibrary }?.spec
                ?: TempSessionBackendRegistry.all.firstOrNull { it.libraryName == override.forcedBackendLibrary }
                ?: TempSessionBackendRegistry.customSpecFor(override.forcedBackendLibrary)
        } else {
            val base = TempSessionBackendRegistry.resolveForKernel(
                uname = cleanUname,
                hasGhostLockPreset = autoGhostProfile != null,
                securityPatch = securityPatch,
                isPortedRom = isPortedRom,
                hasRe98260Profile = autoRe98260Profile != null,
            )
            base ?: if (!isPortedRom && autoTb322ExtProfile != null) TempSessionBackendRegistry.TB322_EXT else null
        }

        val resolvedProfile: ProfileEntry? = when {
            forcedProfile != null -> forcedProfile
            resolvedBackend == null -> null
            resolvedBackend.kind == TempSessionBackendKind.GHOSTLOCK -> autoGhostProfile
            resolvedBackend.kind == TempSessionBackendKind.RE98260 -> autoRe98260Profile
            else -> autoTb322ExtProfile
        }

        val summary = buildString {
            if (resolvedBackend == null) {
                append(if (isPortedRom) "当前移植 ROM 内核未匹配 Re98260 Profile" else "未自动匹配到可用方案")
            } else {
                append(resolvedBackend.displayName)
                append(" (")
                append(resolvedBackend.libraryName)
                append(")")
                if (backendForced) append(" · 手动指定")
                if (resolvedProfile != null) {
                    append(" · ")
                    append(resolvedProfile.displayName)
                    if (forcedProfile != null) append("(手动)")
                } else if (resolvedBackend.kind == TempSessionBackendKind.TB322_EXT) {
                    append(" · 内置直连模式")
                }
            }
        }
        return ResolvedSessionPlan(
            backend = resolvedBackend,
            backendForced = backendForced,
            profile = resolvedProfile,
            profileForced = forcedProfile != null,
            summary = summary,
        )
    }

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 14)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 供「检查设备环境」步骤前置执行的后端选型与完整性预检查（纯 IO，不占 DashRootApp 寄存器）。
     */
    data class DevicePreflightOutcome(
        val ok: Boolean,
        val planCode: String,
        val needsShizuku: Boolean,
        val summary: String,
        val errorMessage: String = "",
    )

    fun evaluateDevicePreflight(
        context: Context,
        managerSpec: ManagerSpec = ManagerCatalog.default,
    ): DevicePreflightOutcome {
        val app = context.applicationContext
        val nativeLibDir = File(app.applicationInfo.nativeLibraryDir)
        val uname = runCatching { android.system.Os.uname()?.release.orEmpty() }.getOrDefault("")
        val securityPatch = android.os.Build.VERSION.SECURITY_PATCH
        val facts = readDeviceFacts(app)
        val isPortedRom = isPortedTargetDevice(facts)
        val override = SessionBackendPrefs.load(app)
        val backends = discoverBackends(nativeLibDir)
        val profiles = scanAllProfiles(app)
        val plan = resolvePlan(
            uname = uname,
            backends = backends,
            profiles = profiles,
            override = override,
            securityPatch = securityPatch,
            isPortedRom = isPortedRom,
        )
        val backend = plan.backend ?: return DevicePreflightOutcome(
            ok = false,
            planCode = "未匹配",
            needsShizuku = false,
            summary = plan.summary,
            errorMessage = if (isPortedRom) {
                "当前移植 ROM 内核($uname)尚未匹配到 Re98260 外置 Profile（.c982 + kallsyms.txt）。请放入 /storage/emulated/0/TempFiles/ExtProfiles/Re98260/ 或在「设置 → 会话后端与 Profile」手动指定。"
            } else {
                "当前内核($uname)与安全补丁($securityPatch)未匹配到内置执行方案，请在「设置 → 会话后端与 Profile」手动指定。"
            },
        )
        val runner = File(nativeLibDir, backend.libraryName)
        when (val check = TempSessionBackendRegistry.verifyBinaryIntegrity(runner, backend)) {
            is BinaryCheckResult.Missing -> return DevicePreflightOutcome(
                ok = false,
                planCode = plan.planCode,
                needsShizuku = plan.requiresWirelessAdb,
                summary = plan.summary,
                errorMessage = "执行组件缺失(${check.libraryName})，安装包不完整，已停止。",
            )
            is BinaryCheckResult.ShaMismatch -> return DevicePreflightOutcome(
                ok = false,
                planCode = plan.planCode,
                needsShizuku = plan.requiresWirelessAdb,
                summary = plan.summary,
                errorMessage = "执行组件校验失败(${check.libraryName})：SHA-256 不一致，已停止。",
            )
            is BinaryCheckResult.Ready -> Unit
        }
        if (backend.kind == TempSessionBackendKind.GHOSTLOCK && plan.profile == null) {
            return DevicePreflightOutcome(
                ok = false,
                planCode = plan.planCode,
                needsShizuku = false,
                summary = plan.summary,
                errorMessage = "当前选用方案 43499（GhostLock），但未找到匹配本机内核($uname)的内置 Profile。请前往「设置 → 会话后端与 Profile」手动指定。",
            )
        }
        if (backend.kind == TempSessionBackendKind.RE98260) {
            val profile = plan.profile
            if (profile == null || profile.kallsymsAssetOrPath.isBlank()) {
                return DevicePreflightOutcome(
                    ok = false,
                    planCode = plan.planCode,
                    needsShizuku = true,
                    summary = plan.summary,
                    errorMessage = "当前选用方案 Re98260，但缺少匹配本机内核($uname)的成对 .c982 与 kallsyms.txt 文件。",
                )
            }
        }
        val extraHint = if (plan.requiresWirelessAdb) "，已自动插入「激活 Shizuku」步骤" else ""
        val routeNote = if (backend.kind == TempSessionBackendKind.RE98260) {
            "移植 ROM · 计划选用 Re98260（外置 Profile）$extraHint"
        } else {
            "安全补丁 ${securityPatch.ifBlank { "未知" }}，计划选用 ${plan.planCode}（${backend.displayName}）$extraHint"
        }
        return DevicePreflightOutcome(
            ok = true,
            planCode = plan.planCode,
            needsShizuku = plan.requiresWirelessAdb,
            summary = routeNote,
        )
    }
}
