package com.dashroot.ui

/** KPM 内核模块的三种托管运行方式（严格按 临时 → 持久 → 嵌入 排序）。 */
internal enum class KpmLoadMode(val label: String, val shortDesc: String) {
    RUNTIME("临时加载", "仅本次开机立即生效，关机或重启后自动清除"),
    PERSIST("持久加载", "通过自启脚本在每次开机自动加载，不改动 boot 分区"),
    EMBEDDED("嵌入内核", "静态写入 boot 并自动过 AOSP 链式重签，开机最早生效"),
}

internal enum class KpmBootAvbHealth(val label: String) {
    UNCHECKED("未核验"),
    VERIFIED("AOSP 链式签名完好"),
    NEEDS_RESIGN("签名异常 · 需 AOSP 重签"),
    UNSUPPORTED("非 AOSP 链式环境"),
}

internal enum class KpmPendingEmbedAction {
    NONE,
    ADD,
    REMOVE,
}

internal data class KpmMetadata(
    val name: String,
    val version: String = "",
    val author: String = "",
    val license: String = "",
    val description: String = "",
    val args: String = "",
    val fileName: String = "",
    val filePath: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
)

internal data class KpmRuntimeModule(
    val name: String,
    val version: String = "",
    val author: String = "",
    val license: String = "",
    val description: String = "",
    val args: String = "",
)

internal data class KpmPersistModule(
    val id: String,
    val fileName: String,
    val path: String,
    val name: String,
    val version: String = "",
    val author: String = "",
    val description: String = "",
    val args: String = "",
    val enabled: Boolean = true,
    val loadedNow: Boolean = false,
    val legacySource: Boolean = false,
    val sizeBytes: Long = 0L,
)

internal data class KpmEmbeddedModule(
    val id: String,
    val name: String,
    val fileName: String,
    val filePath: String,
    val version: String = "",
    val author: String = "",
    val description: String = "",
    val args: String = "",
    val event: String = "pre-kernel-init",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val installedInBoot: Boolean = false,
    val pendingAction: KpmPendingEmbedAction = KpmPendingEmbedAction.NONE,
)

internal data class KpmKernelStatus(
    val rootGranted: Boolean = false,
    val baseActive: Boolean = false,
    val kpVersion: String = "",
    val kernelVersion: String = "",
    val slot: BootSlot? = null,
    val avbHealth: KpmBootAvbHealth = KpmBootAvbHealth.UNCHECKED,
    val avbDetail: String = "",
    val runtimeModules: List<KpmRuntimeModule> = emptyList(),
    val persistModules: List<KpmPersistModule> = emptyList(),
    val embeddedModules: List<KpmEmbeddedModule> = emptyList(),
    val latestBackupPath: String = "",
    val latestBackupLabel: String = "",
    val backupCount: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val pendingChangeCount: Int
        get() = embeddedModules.count { it.pendingAction != KpmPendingEmbedAction.NONE }
    val hasBootBackup: Boolean
        get() = latestBackupPath.isNotBlank()
}

internal enum class KpmBootOperationKind(val title: String, val subtitle: String, val steps: List<String>) {
    ENABLE_BASE(
        title = "启用 KPM 内核底座",
        subtitle = "备份当前 boot，注入原生内核底座并自动执行 AOSP 链式重签，避免锁 BL 验签失败。",
        steps = listOf(
            "锁定槽位与写前整份备份",
            "解包并核验干净内核源",
            "静态注入 KPM 内核底座",
            "AOSP 链式重签与父子验签",
            "写入当前槽与 SHA-256 回读",
        ),
    ),
    APPLY_EMBEDDED(
        title = "静态嵌入并重签 boot",
        subtitle = "将待嵌入队列统一编译写入 boot 内核，并自动补打 AOSP 链式签名。",
        steps = listOf(
            "锁定槽位与写前整份备份",
            "解包并还原干净内核基准",
            "批量静态嵌入目标模块",
            "AOSP 链式重签与父子验签",
            "写入当前槽与 SHA-256 回读",
        ),
    ),
    RESIGN_BOOT_ONLY(
        title = "AOSP 链式补签 boot",
        subtitle = "保留当前 boot 载荷不变，直接补打 DashRoot AOSP 链式签名并整段校验回写。",
        steps = listOf(
            "锁定槽位与写前整份备份",
            "保留当前 boot 镜像载荷",
            "读取原厂 AVB 链式元数据",
            "AOSP 链式重签与父子验签",
            "写入当前槽与 SHA-256 回读",
        ),
    ),
    UNINSTALL_BASE(
        title = "卸载 KPM 内核底座",
        subtitle = "剥离内核底座与全部静态嵌入模块、停用自启脚本，并自动过 AOSP 链式重签还原纯净 boot。",
        steps = listOf(
            "锁定槽位与写前整份备份",
            "解包并反打脱壳剥离底座",
            "重打包纯净内核并停用自启",
            "AOSP 链式重签与父子验签",
            "写入当前槽与 SHA-256 回读",
        ),
    ),
    RESTORE_BACKUP(
        title = "还原最近写前备份 boot",
        subtitle = "撤销最近一次 boot 镜像修改，自动校验 AOSP 链式签名后安全写回当前活动槽。",
        steps = listOf(
            "锁定槽位并留存当前现场",
            "读取目标历史 boot 备份",
            "核验镜像容量与载荷完整性",
            "校验或补打 AOSP 链式签名",
            "写回当前槽与 SHA-256 回读",
        ),
    ),
}

internal data class KpmBootStepProgress(
    val stepIndex: Int, // 0..4
    val totalSteps: Int = 5,
    val stageTitle: String,
    val detail: String,
    val fraction: Float,
    val finished: Boolean = false,
    val succeeded: Boolean = false,
    val wrotePartition: Boolean = false,
    val error: String? = null,
    val backupPath: String = "",
    val reportPath: String = "",
)

/**
 * 纯逻辑解析与规划器（零 Android 依赖，便于 JVM 单元测试完整覆盖）：
 * - 解析 `kpatch kpm list` / `kpatch kpm info`；
 * - 解析 `kptools -l -M <kpm>` 与 `kptools -l -i kernel`；
 * - 计算批量嵌入目标集合与构造安全的 `service.d/dashroot-kpm.sh` 持久自启脚本。
 */
internal object KpmManagerParser {

    private val SAFE_FILE_NAME = Regex("""[^A-Za-z0-9._-]""")

    fun sanitizeKpmFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = SAFE_FILE_NAME.replace(base, "_").trimStart('.')
        val withExt = if (cleaned.endsWith(".kpm", ignoreCase = true)) cleaned else "$cleaned.kpm"
        return if (withExt == ".kpm" || withExt.isBlank()) "module_${System.currentTimeMillis()}.kpm" else withExt
    }

    /** 解析 `kpatch hello` 是否确认 KPatch-Next 内核底座激活。 */
    fun isBaseHelloOk(output: String): Boolean {
        val text = output.trim()
        return text.contains("hello", ignoreCase = true)
    }

    /** 过滤底座未激活时 `kpatch kpver/kver` 返回的 `ffffffff` / `0` 哨兵值，并将紧凑十六进制版本号（如 `d05` -> `0.13.5`）转为可读 semver。 */
    fun sanitizeKpVersion(raw: String, baseActive: Boolean): String {
        if (!baseActive) return ""
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val lower = text.lowercase()
        if (lower == "ffffffff" || lower == "0xffffffff" || lower == "0" || lower == "0x0" || lower.startsWith("error")) {
            return ""
        }
        // kpatch kpver 返回 (MAJOR << 16 | MINOR << 8 | PATCH) 十六进制，例如 d05 == 0x000d05 == 0.13.5
        val hexBody = lower.removePrefix("0x")
        if (hexBody.matches(Regex("""[0-9a-f]{3,6}""")) && '.' !in text) {
            val code = hexBody.toLongOrNull(16)
            if (code != null && code > 0L) {
                val major = (code ushr 16) and 0xFF
                val minor = (code ushr 8) and 0xFF
                val patch = code and 0xFF
                return "$major.$minor.$patch"
            }
        }
        return text
    }

    /** 解析 `kpatch kpm list` 输出的已加载模块名列表。 */
    fun parseKpatchList(output: String): List<String> =
        output.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("error", ignoreCase = true) &&
                    !line.startsWith("usage", ignoreCase = true) &&
                    !line.startsWith("try ", ignoreCase = true)
            }
            .distinct()
            .toList()

    /** 解析 `kpatch kpm info <name>` 或 `kptools -l -M <kpm>` 的 key=value / key: value 元数据。 */
    fun parseKeyValueMetadata(output: String, fallbackName: String = ""): KpmMetadata {
        val map = linkedMapOf<String, String>()
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val sep = when {
                '=' in line && (':' !in line || line.indexOf('=') < line.indexOf(':')) -> '='
                ':' in line -> ':'
                else -> continue
            }
            val idx = line.indexOf(sep)
            val key = line.substring(0, idx).trim().lowercase()
            val value = line.substring(idx + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty() && key !in map) {
                map[key] = value
            }
        }
        return KpmMetadata(
            name = map["name"]?.takeIf { it.isNotBlank() } ?: fallbackName,
            version = map["version"].orEmpty(),
            author = map["author"].orEmpty(),
            license = map["license"].orEmpty(),
            description = map["description"].orEmpty(),
            args = map["args"].orEmpty(),
        )
    }

    /**
     * 解析 `kptools -i kernel -l` 输出中已静态嵌入内核的 KPM 名称列表。
     * kptools 输出中嵌入项通常表现为 `type=kpm` 与 `name=...`（按 `extra N` 或分段列出）。
     */
    fun parseEmbeddedNamesFromKernelList(output: String): List<String> {
        val names = linkedSetOf<String>()
        var currentType = ""
        var currentName = ""
        fun flush() {
            if (currentName.isNotBlank() && (currentType.isBlank() || currentType.equals("kpm", ignoreCase = true))) {
                names += currentName
            }
            currentType = ""
            currentName = ""
        }
        var insideExtra = false
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[extra", ignoreCase = true) ||
                line.startsWith("extra", ignoreCase = true) ||
                line.startsWith("---")
            ) {
                if (insideExtra) flush()
                insideExtra = !line.equals("[extras]", ignoreCase = true)
                continue
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                if (insideExtra) flush()
                insideExtra = false
                continue
            }
            if (!insideExtra) continue
            val sep = when {
                '=' in line -> '='
                ':' in line -> ':'
                else -> continue
            }
            val idx = line.indexOf(sep)
            val k = line.substring(0, idx).trim().lowercase()
            val v = line.substring(idx + 1).trim()
            when (k) {
                "type" -> currentType = v
                "name" -> currentName = v
            }
        }
        if (insideExtra) flush()
        return names.toList()
    }

    /** 计算应用到启动镜像后的最终需要静态嵌入内核的模块列表（保留未删旧项 + 新增排队项）。 */
    fun resolveFinalEmbeddedList(items: List<KpmEmbeddedModule>): List<KpmEmbeddedModule> =
        items.filter { item ->
            when (item.pendingAction) {
                KpmPendingEmbedAction.REMOVE -> false
                KpmPendingEmbedAction.ADD -> true
                KpmPendingEmbedAction.NONE -> item.installedInBoot
            }
        }

    /** 一键撤销全部未应用的嵌入队列修改：丢弃未写入的新增项，取消已写入项的待移除标记。 */
    fun discardPendingEmbeddedChanges(items: List<KpmEmbeddedModule>): List<KpmEmbeddedModule> =
        items.mapNotNull { item ->
            if (!item.installedInBoot) null
            else item.copy(pendingAction = KpmPendingEmbedAction.NONE)
        }

    const val MAX_EMBEDDED_MODULES = 32

    /**
     * 生成 `kptools -p` 静态注入底座并批量嵌入多个 `.kpm` 的命令行参数。
     * 注意：上游 `kptools` 要求每个 `-M <path>` 必须配套 `-T kpm`（否则报 `extra type none`），且上限 32 个。
     */
    fun buildKptoolsEmbedArgs(
        kptoolsPath: String,
        srcKernelPath: String,
        kpimgPath: String,
        outKernelPath: String,
        embeddedList: List<KpmEmbeddedModule>,
    ): List<String> {
        require(embeddedList.size <= MAX_EMBEDDED_MODULES) {
            "静态嵌入模块数量（${embeddedList.size}）超过内核上限（$MAX_EMBEDDED_MODULES）"
        }
        return buildList {
            add(kptoolsPath)
            add("-p")
            add("-i"); add(srcKernelPath)
            add("-k"); add(kpimgPath)
            embeddedList.forEach { mod ->
                add("-M"); add(mod.filePath)
                add("-T"); add("kpm")
                if (mod.event.isNotBlank()) {
                    add("-V"); add(mod.event)
                }
                if (mod.args.isNotBlank()) {
                    add("-A"); add(mod.args)
                }
            }
            add("-o"); add(outKernelPath)
        }
    }

    /**
     * 生成由 DashRoot 自身托管的 `/data/adb/service.d/dashroot-kpm.sh` 持久加载自启脚本：
     * - 安全模式或存在 `/data/adb/dashroot/kpm_skip` 时自动跳过；
     * - `kpatch hello` 未激活时静默退出不报错；
     * - 顺序加载 `/data/adb/dashroot/kpm` 下的 `.kpm`（跳过存在 `.disabled` 标记的文件），读取同名 `.args` 参数；
     * - 单模块加载失败记录日志并自动跳过，不阻塞其余模块。
     */
    fun buildPersistBootScript(kpatchBinPath: String): String = """
        #!/system/bin/sh
        # DashRoot Managed KPM Auto-Loader (service.d)
        KPM_DIR="/data/adb/dashroot/kpm"
        LOG_FILE="/data/adb/dashroot/kpm-boot.log"
        KPATCH="$kpatchBinPath"
        [ -x "${'$'}KPATCH" ] || KPATCH="/data/adb/dashroot/bin/kpatch"
        [ -x "${'$'}KPATCH" ] || exit 0
        [ -f "/data/adb/dashroot/kpm_skip" ] && exit 0
        [ "${'$'}(getprop persist.sys.safemode 2>/dev/null)" = "1" ] && exit 0
        [ -z "${'$'}("${'$'}KPATCH" hello 2>/dev/null)" ] && exit 0
        [ -d "${'$'}KPM_DIR" ] || exit 0
        mkdir -p /data/adb/dashroot
        echo "=== DashRoot KPM boot load ${'$'}(date) ===" > "${'$'}LOG_FILE"
        for f in "${'$'}KPM_DIR"/*.kpm; do
          [ -s "${'$'}f" ] || continue
          [ -f "${'$'}{f}.disabled" ] && continue
          ARGS=""
          [ -f "${'$'}{f}.args" ] && ARGS="${'$'}(cat "${'$'}{f}.args" 2>/dev/null)"
          if [ -n "${'$'}ARGS" ]; then
            "${'$'}KPATCH" kpm load "${'$'}f" "${'$'}ARGS" >> "${'$'}LOG_FILE" 2>&1 || echo "FAILED: ${'$'}f" >> "${'$'}LOG_FILE"
          else
            "${'$'}KPATCH" kpm load "${'$'}f" >> "${'$'}LOG_FILE" 2>&1 || echo "FAILED: ${'$'}f" >> "${'$'}LOG_FILE"
          fi
        done
    """.trimIndent() + "\n"

    /** 序列化/反序列化嵌入托管清单（TempFiles/KpmWorkspace/embedded/manifest.json），纯 Kotlin 实现避免 JVM 单测依赖 Android org.json stub。 */
    fun encodeEmbeddedManifest(items: List<KpmEmbeddedModule>): String = buildString {
        appendLine("{")
        appendLine("  \"format\": \"dashroot-kpm-embedded-v1\",")
        appendLine("  \"items\": [")
        items.forEachIndexed { idx, m ->
            appendLine("    {")
            appendLine("      \"id\": ${jsonQuote(m.id)},")
            appendLine("      \"name\": ${jsonQuote(m.name)},")
            appendLine("      \"file_name\": ${jsonQuote(m.fileName)},")
            appendLine("      \"file_path\": ${jsonQuote(m.filePath)},")
            appendLine("      \"version\": ${jsonQuote(m.version)},")
            appendLine("      \"author\": ${jsonQuote(m.author)},")
            appendLine("      \"description\": ${jsonQuote(m.description)},")
            appendLine("      \"args\": ${jsonQuote(m.args)},")
            appendLine("      \"event\": ${jsonQuote(m.event)},")
            appendLine("      \"sha256\": ${jsonQuote(m.sha256)},")
            appendLine("      \"size_bytes\": ${m.sizeBytes},")
            appendLine("      \"installed_in_boot\": ${m.installedInBoot},")
            appendLine("      \"pending_action\": ${jsonQuote(m.pendingAction.name)}")
            append("    }")
            if (idx < items.lastIndex) append(",")
            appendLine()
        }
        appendLine("  ]")
        append("}")
    }

    fun decodeEmbeddedManifest(rawJson: String): List<KpmEmbeddedModule> = runCatching {
        val itemsIdx = rawJson.indexOf("\"items\"")
        if (itemsIdx < 0) return@runCatching emptyList()
        val arrStart = rawJson.indexOf('[', itemsIdx)
        val arrEnd = rawJson.lastIndexOf(']')
        if (arrStart < 0 || arrEnd <= arrStart) return@runCatching emptyList()
        val objects = splitTopLevelJsonObjects(rawJson.substring(arrStart + 1, arrEnd))
        buildList {
            for (objText in objects) {
                val fields = parseFlatJsonObject(objText)
                val name = fields["name"].orEmpty().ifBlank { fields["file_name"].orEmpty().removeSuffix(".kpm") }
                if (name.isBlank()) continue
                val pending = runCatching {
                    KpmPendingEmbedAction.valueOf(fields["pending_action"] ?: "NONE")
                }.getOrDefault(KpmPendingEmbedAction.NONE)
                add(
                    KpmEmbeddedModule(
                        id = fields["id"].orEmpty().ifBlank { name },
                        name = name,
                        fileName = fields["file_name"].orEmpty().ifBlank { "$name.kpm" },
                        filePath = fields["file_path"].orEmpty(),
                        version = fields["version"].orEmpty(),
                        author = fields["author"].orEmpty(),
                        description = fields["description"].orEmpty(),
                        args = fields["args"].orEmpty(),
                        event = fields["event"].orEmpty().ifBlank { "pre-kernel-init" },
                        sha256 = fields["sha256"].orEmpty(),
                        sizeBytes = fields["size_bytes"]?.toLongOrNull() ?: 0L,
                        installedInBoot = fields["installed_in_boot"] == "true",
                        pendingAction = pending,
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun jsonQuote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }

    private fun splitTopLevelJsonObjects(body: String): List<String> {
        val result = mutableListOf<String>()
        var depth = 0
        var inString = false
        var escape = false
        var start = -1
        for (i in body.indices) {
            val ch = body[i]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        result += body.substring(start, i + 1)
                        start = -1
                    }
                }
            }
        }
        return result
    }

    private fun parseFlatJsonObject(objText: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        var i = 0
        val n = objText.length
        fun skipWs() {
            while (i < n && objText[i].isWhitespace()) i++
        }
        fun readJsonString(): String? {
            skipWs()
            if (i >= n || objText[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val ch = objText[i++]
                if (ch == '\\' && i < n) {
                    when (val esc = objText[i++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        else -> sb.append(esc)
                    }
                } else if (ch == '"') {
                    return sb.toString()
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }
        while (i < n) {
            skipWs()
            if (i >= n) break
            if (objText[i] == '{' || objText[i] == '}' || objText[i] == ',') {
                i++
                continue
            }
            val key = readJsonString() ?: break
            skipWs()
            if (i >= n || objText[i] != ':') break
            i++
            skipWs()
            if (i >= n) break
            val value = if (objText[i] == '"') {
                readJsonString().orEmpty()
            } else {
                val start = i
                while (i < n && objText[i] != ',' && objText[i] != '}' && !objText[i].isWhitespace()) i++
                objText.substring(start, i)
            }
            map[key] = value
        }
        return map
    }
}
