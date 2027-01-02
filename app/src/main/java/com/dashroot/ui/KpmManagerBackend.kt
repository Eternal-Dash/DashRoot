package com.dashroot.ui

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * DashRoot 原生 KPM 内核模块全栈后端：
 * - 暴力拆解并完全内置 KPatch-Next 工具链（libkpatch.so / libkptools.so / libmagiskboot.so / kpimg），
 *   彻底脱离第三方 KPatch-Next-Module WebUI；
 * - 支持三种运行方式：临时加载（RUNTIME）、持久加载（PERSIST）、嵌入内核（EMBEDDED）；
 * - 任何涉及改动 boot.img 的操作（启用底座 / 批量嵌入或移除 KPM / 重签被第三方修改的 boot）均强制走
 *   「锁槽位 + 15% 电量锁 + 写前整份备份 + AOSP CHAIN(boot) 流式链式重签 + 写后整段 SHA-256 回读核验」。
 */
internal object KpmManagerBackend {

    private const val PRIVATE_STATE_DIR = "kpm_state"
    private const val EMBEDDED_SUBDIR = "embedded"
    private const val BACKUP_RECEIPTS_SUBDIR = "backup_receipts"
    private const val WRITE_MARKER_FILE = "write_in_progress.json"
    private const val EMBEDDED_MANIFEST = "manifest.json"
    private const val PERSIST_ROOT = "/data/adb/dashroot/kpm"
    private const val PERSIST_BIN = "/data/adb/dashroot/bin/kpatch"
    private const val PERSIST_SERVICE_SCRIPT = "/data/adb/service.d/dashroot-kpm.sh"
    private const val LEGACY_KP_NEXT_DIR = "/data/adb/kp-next/kpm"
    private const val BOOT_APPLY_REPORT = "kpm-boot-apply.json"
    private const val MAX_KPM_IMPORT_BYTES = 32L * 1024L * 1024L

    private val ELF_MAGIC = byteArrayOf(0x7f, 0x45, 0x4c, 0x46)
    private val manifestMutex = Mutex()

    private fun nativeTool(app: Context, libName: String, expectedSha256: String): File {
        val f = File(app.applicationInfo.nativeLibraryDir, libName)
        check(f.isFile && f.canExecute()) { "缺少或无法执行内置组件（$libName）" }
        val actual = sha256Of(f)
        check(actual.equals(expectedSha256, ignoreCase = true)) {
            "内置组件 $libName 校验不匹配（${actual.take(12)}），安装包可能已损坏"
        }
        return f
    }

    private fun kpatchBin(app: Context): File =
        nativeTool(app, KpmAssets.LIB_KPATCH, KpmAssets.LIB_KPATCH_SHA256)

    private fun kptoolsBin(app: Context): File =
        nativeTool(app, KpmAssets.LIB_KPTOOLS, KpmAssets.LIB_KPTOOLS_SHA256)

    private fun magiskbootBin(app: Context): File =
        nativeTool(app, KpmAssets.LIB_MAGISKBOOT, KpmAssets.LIB_MAGISKBOOT_SHA256)

    /** 权威嵌入清单与已校验 `.kpm` 副本一律存放在应用私有目录，杜绝外部共享存储篡改或路径穿越。 */
    private fun privateStateDir(app: Context): File =
        File(app.filesDir, PRIVATE_STATE_DIR).apply { if (!isDirectory) mkdirs() }

    private fun embeddedDir(app: Context): File =
        File(privateStateDir(app), EMBEDDED_SUBDIR).apply { if (!isDirectory) mkdirs() }

    private fun backupReceiptsDir(app: Context, slot: BootSlot): File =
        File(privateStateDir(app), "$BACKUP_RECEIPTS_SUBDIR/${slot.label}").apply { if (!isDirectory) mkdirs() }

    private fun writeMarkerFile(app: Context): File = File(privateStateDir(app), WRITE_MARKER_FILE)

    private fun isInsideEmbeddedDir(app: Context, file: File): Boolean = runCatching {
        val rootPath = embeddedDir(app).canonicalFile.toPath()
        val targetPath = file.canonicalFile.toPath()
        targetPath.startsWith(rootPath) && targetPath != rootPath
    }.getOrDefault(false)

    private fun safeDeleteInsideEmbedded(app: Context, path: String) {
        if (path.isBlank()) return
        val f = File(path)
        if (isInsideEmbeddedDir(app, f)) {
            runCatching { f.delete() }
        }
    }

    private fun embeddedManifestFile(app: Context): File = File(embeddedDir(app), EMBEDDED_MANIFEST)

    private fun readEmbeddedManifest(app: Context): List<KpmEmbeddedModule> {
        val f = embeddedManifestFile(app)
        if (!f.isFile) return emptyList()
        return KpmManagerParser.decodeEmbeddedManifest(runCatching { f.readText(Charsets.UTF_8) }.getOrDefault(""))
            .filter { it.filePath.isNotBlank() && isInsideEmbeddedDir(app, File(it.filePath)) }
    }

    private fun writeEmbeddedManifest(app: Context, items: List<KpmEmbeddedModule>) {
        val file = embeddedManifestFile(app)
        val tmp = File(file.parentFile, ".${file.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(KpmManagerParser.encodeEmbeddedManifest(items).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        moveAtomic(tmp, file)
    }

    private data class VerifiedBackupReceipt(
        val backupFile: File,
        val sha256: String,
        val bytes: Long,
        val slotLabel: String,
        val fingerprint: String,
        val createdAtMs: Long,
        val embeddedManifestJson: String,
    )

    private fun writeBackupReceipt(
        app: Context,
        slot: BootSlot,
        backupFile: File,
        sha256: String,
        bytes: Long,
        embeddedItems: List<KpmEmbeddedModule>,
    ) {
        val dir = backupReceiptsDir(app, slot)
        val receiptFile = File(dir, "${backupFile.name}.json")
        val tmp = File(dir, ".${backupFile.name}.${UUID.randomUUID().toString().take(6)}.tmp")
        val payload = JSONObject()
            .put("format", "dashroot-kpm-backup-receipt-v1")
            .put("backup_path", backupFile.absolutePath)
            .put("backup_name", backupFile.name)
            .put("sha256", sha256)
            .put("bytes", bytes)
            .put("slot", slot.label)
            .put("fingerprint", Build.FINGERPRINT)
            .put("created_at_ms", System.currentTimeMillis())
            .put("embedded_manifest", KpmManagerParser.encodeEmbeddedManifest(embeddedItems))
        FileOutputStream(tmp).use { out ->
            out.write(payload.toString(2).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        moveAtomic(tmp, receiptFile)
    }

    private fun listVerifiedBackupReceipts(
        app: Context,
        slot: BootSlot,
        excludeName: String? = null,
    ): List<VerifiedBackupReceipt> {
        val dir = backupReceiptsDir(app, slot)
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().mapNotNull { rf ->
            runCatching {
                val obj = JSONObject(rf.readText(Charsets.UTF_8))
                val name = obj.optString("backup_name")
                val path = obj.optString("backup_path")
                val sha = obj.optString("sha256")
                val bytes = obj.optLong("bytes", 0L)
                val slotLabel = obj.optString("slot")
                val fp = obj.optString("fingerprint")
                val created = obj.optLong("created_at_ms", 0L)
                val manifest = obj.optString("embedded_manifest", "")
                if (name.isBlank() || name == excludeName) return@runCatching null
                if (slotLabel != slot.label || fp != Build.FINGERPRINT) return@runCatching null
                if (!sha.matches(Regex("""[0-9a-fA-F]{64}""")) || bytes < 16L * 1024L * 1024L) return@runCatching null
                val bf = File(path)
                if (!bf.isFile || bf.length() != bytes) return@runCatching null
                VerifiedBackupReceipt(bf, sha, bytes, slotLabel, fp, created, manifest)
            }.getOrNull()
        }.sortedByDescending { it.createdAtMs }
    }

    /** 只读采集完整 KPM 运行态、持久托管态、嵌入清单与当前槽信息。 */
    suspend fun inspectStatus(
        context: Context,
        checkBootAvb: Boolean = false,
    ): KpmKernelStatus = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val rootProbe = ContinuityEnvChecker.probeSilentRoot()
        val slot = readRunningSlot().slot
        val embeddedList = readEmbeddedManifest(app)

        if (rootProbe != ContinuityRootState.GRANTED) {
            return@withContext KpmKernelStatus(
                rootGranted = false,
                slot = slot,
                embeddedModules = embeddedList,
                error = "尚未获得 DashRoot Root 授权，请先在管理器中授权后刷新。",
            )
        }

        val kpatch = runCatching { kpatchBin(app) }.getOrElse { err ->
            return@withContext KpmKernelStatus(
                rootGranted = true,
                slot = slot,
                embeddedModules = embeddedList,
                error = err.message ?: "内置 kpatch 组件不可用",
            )
        }

        val kpCmd = shQuote(kpatch.absolutePath)
        val probeCmd = buildString {
            append("echo \"HELLO=\$($kpCmd hello 2>/dev/null | head -n 1)\"; ")
            append("echo \"KPVER=\$($kpCmd kpver 2>/dev/null | head -n 1)\"; ")
            append("echo \"KVER=\$($kpCmd kver 2>/dev/null | head -n 1)\"; ")
            append("echo \"---LIST---\"; ")
            append("$kpCmd kpm list 2>/dev/null; echo \"\"; ")
            append("echo \"---PERSIST---\"; ")
            append("for f in $PERSIST_ROOT/*.kpm; do [ -f \"\$f\" ] || continue; ")
            append("DIS=0; [ -f \"\${f}.disabled\" ] && DIS=1; ")
            append("SZ=\$(wc -c < \"\$f\" 2>/dev/null || echo 0); ")
            append("ARGS=\$(cat \"\${f}.args\" 2>/dev/null | tr '\n' ' '); ")
            append("echo \"P|\$f|\$DIS|\$SZ|\$ARGS\"; done; ")
            append("for f in $LEGACY_KP_NEXT_DIR/*.kpm; do [ -f \"\$f\" ] || continue; ")
            append("SZ=\$(wc -c < \"\$f\" 2>/dev/null || echo 0); ")
            append("echo \"L|\$f|0|\$SZ|\"; done")
        }

        val probeRes = execSu(probeCmd, 15_000L)
        var hello = ""
        var kpVer = ""
        var kVer = ""
        val listLines = mutableListOf<String>()
        val persistLines = mutableListOf<String>()
        var section = 0
        for (raw in probeRes.output.lineSequence()) {
            val line = raw.trim()
            when {
                line == "---LIST---" -> { section = 1; continue }
                line == "---PERSIST---" -> { section = 2; continue }
            }
            when (section) {
                0 -> when {
                    line.startsWith("HELLO=") -> hello = line.removePrefix("HELLO=").trim()
                    line.startsWith("KPVER=") -> kpVer = line.removePrefix("KPVER=").trim()
                    line.startsWith("KVER=") -> kVer = line.removePrefix("KVER=").trim()
                }
                1 -> if (line.isNotEmpty()) listLines += line
                2 -> if (line.isNotEmpty()) persistLines += line
            }
        }

        val baseActive = KpmManagerParser.isBaseHelloOk(hello)
        val cleanKpVer = KpmManagerParser.sanitizeKpVersion(kpVer, baseActive)
        val cleanKVer = KpmManagerParser.sanitizeKpVersion(kVer, baseActive)
        val runtimeNames = if (baseActive) KpmManagerParser.parseKpatchList(listLines.joinToString("\n")) else emptyList()
        val runtimeModules = runtimeNames.map { name ->
            val infoRes = execSu("$kpCmd kpm info ${shQuote(name)} 2>/dev/null", 5_000L)
            val meta = KpmManagerParser.parseKeyValueMetadata(infoRes.output, fallbackName = name)
            KpmRuntimeModule(
                name = meta.name,
                version = meta.version,
                author = meta.author,
                license = meta.license,
                description = meta.description,
                args = meta.args,
            )
        }
        val loadedNameSet = runtimeModules.map { it.name.lowercase(Locale.ROOT) }.toSet()

        val kptools = runCatching { kptoolsBin(app) }.getOrNull()
        val persistModules = persistLines.mapNotNull { row ->
            val parts = row.split('|', limit = 5)
            if (parts.size < 4) return@mapNotNull null
            val legacy = parts[0] == "L"
            val path = parts[1]
            val disabled = parts[2] == "1"
            val size = parts[3].trim().toLongOrNull() ?: 0L
            val args = parts.getOrNull(4).orEmpty().trim()
            val fileName = path.substringAfterLast('/')
            val fallbackName = fileName.removeSuffix(".kpm")
            val meta = if (kptools != null) {
                val r = execSu("${shQuote(kptools.absolutePath)} -l -M ${shQuote(path)} 2>/dev/null", 5_000L)
                KpmManagerParser.parseKeyValueMetadata(r.output, fallbackName = fallbackName)
            } else KpmMetadata(name = fallbackName)
            KpmPersistModule(
                id = "${if (legacy) "legacy" else "dash"}:$fileName",
                fileName = fileName,
                path = path,
                name = meta.name,
                version = meta.version,
                author = meta.author,
                description = meta.description,
                args = args,
                enabled = !disabled,
                loadedNow = meta.name.lowercase(Locale.ROOT) in loadedNameSet,
                legacySource = legacy,
                sizeBytes = size,
            )
        }

        val (avbHealth, avbDetail) = if (checkBootAvb && slot != null) {
            inspectBootAvbHealth(app, slot)
        } else {
            KpmBootAvbHealth.UNCHECKED to ""
        }
        val backupInfo = findLatestBootBackup(app, slot)

        KpmKernelStatus(
            rootGranted = true,
            baseActive = baseActive,
            kpVersion = cleanKpVer,
            kernelVersion = cleanKVer,
            slot = slot,
            avbHealth = avbHealth,
            avbDetail = avbDetail,
            runtimeModules = runtimeModules,
            persistModules = persistModules,
            embeddedModules = embeddedList,
            latestBackupPath = backupInfo.path,
            latestBackupLabel = backupInfo.label,
            backupCount = backupInfo.count,
        )
    }

    private data class BootBackupSummary(val path: String = "", val label: String = "", val count: Int = 0)

    private fun findLatestBootBackup(app: Context, slot: BootSlot?): BootBackupSummary = runCatching {
        if (slot == null) return@runCatching BootBackupSummary()
        val receipts = listVerifiedBackupReceipts(app, slot)
        if (receipts.isNotEmpty()) {
            val latest = receipts.first()
            val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(latest.createdAtMs))
            return@runCatching BootBackupSummary(latest.backupFile.absolutePath, "已校验写前备份 ($stamp)", receipts.size)
        }
        BootBackupSummary()
    }.getOrDefault(BootBackupSummary())

    /** 只读核验当前活动槽 `boot_<slot>` 与顶层 `vbmeta_<slot>` 的 AOSP `CHAIN(boot)` 签名是否完整。 */
    private fun inspectBootAvbHealth(app: Context, slot: BootSlot): Pair<KpmBootAvbHealth, String> {
        val tmpDir = File(app.cacheDir, "kpm-avb-check-${UUID.randomUUID().toString().take(8)}")
        if (!tmpDir.mkdirs()) return KpmBootAvbHealth.UNCHECKED to "无法创建临时验签目录"
        return try {
            val bootNode = "/dev/block/by-name/boot${slot.suffix}"
            val vbNode = "/dev/block/by-name/vbmeta${slot.suffix}"
            val bootCopy = File(tmpDir, "boot.img")
            val vbCopy = File(tmpDir, "vbmeta.img")
            val dumpBoot = execSu("dd if=$bootNode of=${shQuote(bootCopy.absolutePath)} bs=1048576 2>&1", 60_000L)
            val dumpVb = execSu("dd if=$vbNode of=${shQuote(vbCopy.absolutePath)} bs=65536 2>&1", 20_000L)
            if (dumpBoot.exitCode != 0 || dumpVb.exitCode != 0 || !bootCopy.isFile || !vbCopy.isFile) {
                return KpmBootAvbHealth.UNCHECKED to "未能读取当前槽 boot / vbmeta 镜像"
            }
            val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
            val keyBlob = AvbResign.pubBlob(key)
            val parentChains = AvbTool.descriptors(vbCopy).filter { it.tag == 4 && it.partitionName == "boot" }
            if (parentChains.size != 1 || !MessageDigest.isEqual(parentChains.single().publicKey, keyBlob)) {
                return KpmBootAvbHealth.UNSUPPORTED to "当前顶层 vbmeta 未绑定 DashRoot AOSP testkey 链"
            }
            val verifyResult = runCatching {
                AvbTool.verifyChainedPartition(
                    parentVbmeta = vbCopy,
                    childImage = bootCopy,
                    partitionName = "boot",
                    expectedPublicKey = keyBlob,
                    expectedPartitionSize = bootCopy.length(),
                )
            }
            verifyResult.fold(
                onSuccess = { v ->
                    KpmBootAvbHealth.VERIFIED to "CHAIN(boot) 签名有效（${v.algorithm}，rollback=${v.rollbackIndex}）"
                },
                onFailure = { err ->
                    KpmBootAvbHealth.NEEDS_RESIGN to "检测到当前 boot 分区签名不匹配或已被外部修改（${err.message ?: "验签失败"}），建议重启前立刻执行 AOSP 链式重签！"
                },
            )
        } finally {
            runCatching { tmpDir.deleteRecursively() }
        }
    }

    /** 通过 SAF 导入用户选择的 `.kpm` 文件，流式限额拷贝并校验 ELF64 与 `libkptools.so -l -M` 真实 KPM 元数据。 */
    suspend fun importAndInspectKpm(
        context: Context,
        uri: Uri,
        rawDisplayName: String,
    ): KpmMetadata = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val kptools = kptoolsBin(app)
        val stageDir = File(app.cacheDir, "kpm-import")
        if (!stageDir.isDirectory) stageDir.mkdirs()
        val safeName = KpmManagerParser.sanitizeKpmFileName(rawDisplayName)
        val dest = File(stageDir, "${UUID.randomUUID().toString().take(8)}_$safeName")
        try {
            val input = app.contentResolver.openInputStream(uri)
                ?: error("无法读取所选 .kpm 文件")
            var totalBytes = 0L
            input.use { stream ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        totalBytes += n
                        check(totalBytes <= MAX_KPM_IMPORT_BYTES) {
                            "文件体积超过 32 MB 上限，不是合法的 .kpm 内核模块"
                        }
                        out.write(buf, 0, n)
                    }
                    out.fd.sync()
                }
            }
            check(totalBytes >= 64L) { "文件过小（$totalBytes B），不是有效的 .kpm 模块" }
            val magic = ByteArray(4)
            FileInputStream(dest).use { it.read(magic) }
            check(magic.contentEquals(ELF_MAGIC)) { "所选文件不是合法的 ARM64 ELF/KPM 二进制模块" }
            val res = execLocal(listOf(kptools.absolutePath, "-l", "-M", dest.absolutePath), stageDir, 15_000L)
            check(res.exitCode == 0 && res.output.contains("name=", ignoreCase = true)) {
                "无法通过 KPM 模块头校验（并非有效 .kpm 模块）：${res.summary()}"
            }
            val parsed = KpmManagerParser.parseKeyValueMetadata(res.output, fallbackName = "")
            check(parsed.name.isNotBlank()) { "该 ELF 文件缺少 KPM 模块名称元信息，已拒绝导入" }
            val sha = sha256Of(dest)
            parsed.copy(
                fileName = safeName,
                filePath = dest.absolutePath,
                sha256 = sha,
                sizeBytes = totalBytes,
            )
        } catch (err: Exception) {
            runCatching { dest.delete() }
            throw err
        }
    }

    /** 方式 1：临时加载（本次开机生效，重启消失）。 */
    suspend fun loadRuntime(context: Context, meta: KpmMetadata, args: String): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val kpatch = kpatchBin(app)
        val src = File(meta.filePath)
        check(src.isFile && src.length() > 0L) { "待加载的 .kpm 文件不存在" }
        val cmd = buildString {
            append(shQuote(kpatch.absolutePath)).append(" kpm load ").append(shQuote(src.absolutePath))
            if (args.isNotBlank()) append(' ').append(shQuote(args.trim()))
        }
        val res = execSu(cmd, 20_000L)
        check(res.exitCode == 0) { "临时加载失败（exit=${res.exitCode}）：${res.summary()}" }
        JournalQueue.enqueue(app) { it.append("KPM 临时加载成功：${meta.name}（args=${args.ifBlank { "无" }}）", "KPM_RT_LOAD") }
        "已临时加载 ${meta.name}（本次开机生效，重启后自动清除）"
    }

    suspend fun unloadRuntime(context: Context, moduleName: String): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val kpatch = kpatchBin(app)
        val res = execSu("${shQuote(kpatch.absolutePath)} kpm unload ${shQuote(moduleName)}", 15_000L)
        check(res.exitCode == 0) { "卸载 $moduleName 失败（exit=${res.exitCode}）：${res.summary()}" }
        JournalQueue.enqueue(app) { it.append("KPM 热卸载成功：$moduleName", "KPM_RT_UNLOAD") }
        "已热卸载 $moduleName"
    }

    suspend fun controlRuntime(context: Context, moduleName: String, ctlArgs: String): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val kpatch = kpatchBin(app)
        check(ctlArgs.isNotBlank()) { "请输入要发送给模块的控制指令参数" }
        val res = execSu("${shQuote(kpatch.absolutePath)} kpm ctl0 ${shQuote(moduleName)} ${shQuote(ctlArgs.trim())}", 15_000L)
        check(res.exitCode == 0) { "控制指令执行失败（exit=${res.exitCode}）：${res.summary()}" }
        res.output.trim().ifBlank { "指令已下发（返回空输出）" }
    }

    /** 方式 2：持久加载（托管到 `/data/adb/dashroot/kpm/` + 自启脚本 `service.d/dashroot-kpm.sh`，不改 boot）。 */
    suspend fun installPersist(
        context: Context,
        meta: KpmMetadata,
        args: String,
        loadImmediately: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val kpatch = kpatchBin(app)
        val src = File(meta.filePath)
        check(src.isFile && src.length() > 0L) { "待托管的 .kpm 文件不存在" }
        val safeName = KpmManagerParser.sanitizeKpmFileName(meta.fileName.ifBlank { "${meta.name}.kpm" })
        val dstPath = "$PERSIST_ROOT/$safeName"
        ensurePersistAutoLoaderInstalled(app, kpatch)

        val copyCmd = buildString {
            append("mkdir -p $PERSIST_ROOT && ")
            append("cp -f ${shQuote(src.absolutePath)} ${shQuote(dstPath)} && ")
            append("chmod 0644 ${shQuote(dstPath)} && ")
            append("rm -f ${shQuote("$dstPath.disabled")} && ")
            if (args.isNotBlank()) {
                append("printf '%s' ${shQuote(args.trim())} > ${shQuote("$dstPath.args")}")
            } else {
                append("rm -f ${shQuote("$dstPath.args")}")
            }
        }
        val cpRes = execSu(copyCmd, 15_000L)
        check(cpRes.exitCode == 0) { "写入持久托管目录失败：${cpRes.summary()}" }

        var loadNote = "将在下次开机自动加载"
        if (loadImmediately) {
            val ldCmd = buildString {
                append(shQuote(kpatch.absolutePath)).append(" kpm load ").append(shQuote(dstPath))
                if (args.isNotBlank()) append(' ').append(shQuote(args.trim()))
            }
            val ldRes = execSu(ldCmd, 20_000L)
            loadNote = if (ldRes.exitCode == 0) {
                "已立即加载，并设为开机自动持久加载"
            } else {
                "已设为开机持久加载（当前即时加载未生效：${ldRes.summary().take(80)}）"
            }
        }
        JournalQueue.enqueue(app) { it.append("KPM 持久托管已添加：${meta.name} -> $dstPath", "KPM_PERSIST_ADD") }
        "${meta.name}：$loadNote"
    }

    suspend fun setPersistEnabled(context: Context, module: KpmPersistModule, enabled: Boolean): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val flag = "${module.path}.disabled"
        val cmd = if (enabled) "rm -f ${shQuote(flag)}" else "touch ${shQuote(flag)}"
        val res = execSu(cmd, 10_000L)
        check(res.exitCode == 0) { "切换持久加载状态失败：${res.summary()}" }
        JournalQueue.enqueue(app) { it.append("KPM 持久模块 ${module.name} 已${if (enabled) "启用" else "停用"}", "KPM_PERSIST_TOGGLE") }
        if (enabled) "已启用 ${module.name} 开机自启" else "已停用 ${module.name} 开机自启（下次重启不加载）"
    }

    suspend fun removePersist(context: Context, module: KpmPersistModule, unloadNow: Boolean): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val kpatch = kpatchBin(app)
        if (unloadNow && module.loadedNow) {
            execSu("${shQuote(kpatch.absolutePath)} kpm unload ${shQuote(module.name)}", 15_000L)
        }
        val cmd = "rm -f ${shQuote(module.path)} ${shQuote("${module.path}.args")} ${shQuote("${module.path}.disabled")}"
        val res = execSu(cmd, 10_000L)
        check(res.exitCode == 0) { "移除持久模块失败：${res.summary()}" }
        JournalQueue.enqueue(app) { it.append("KPM 持久模块已移除：${module.name}", "KPM_PERSIST_DEL") }
        "已移除持久模块 ${module.name}"
    }

    private fun ensurePersistAutoLoaderInstalled(app: Context, kpatch: File) {
        val scriptTmp = File(app.cacheDir, "dashroot-kpm.sh")
        scriptTmp.writeText(KpmManagerParser.buildPersistBootScript(PERSIST_BIN), Charsets.UTF_8)
        val cmd = buildString {
            append("mkdir -p /data/adb/dashroot/bin $PERSIST_ROOT /data/adb/service.d && ")
            append("cp -f ${shQuote(kpatch.absolutePath)} $PERSIST_BIN && chmod 0755 $PERSIST_BIN && ")
            append("cp -f ${shQuote(scriptTmp.absolutePath)} $PERSIST_SERVICE_SCRIPT && chmod 0755 $PERSIST_SERVICE_SCRIPT")
        }
        val res = execSu(cmd, 15_000L)
        runCatching { scriptTmp.delete() }
        check(res.exitCode == 0) { "部署 DashRoot KPM 自启脚本失败：${res.summary()}" }
    }

    /** 方式 3（队列管理）：把导入的 `.kpm` 加入「待嵌入内核」队列（持久化至应用私有目录，互锁防竞争且不覆盖已嵌入副本）。 */
    suspend fun stageAddEmbedded(context: Context, meta: KpmMetadata, args: String): List<KpmEmbeddedModule> = withContext(Dispatchers.IO) {
        manifestMutex.withLock {
            val app = context.applicationContext
            val src = File(meta.filePath)
            check(src.isFile && src.length() > 0L) { "源文件不存在" }
            val dir = embeddedDir(app)
            val safeName = KpmManagerParser.sanitizeKpmFileName(meta.fileName.ifBlank { "${meta.name}.kpm" })
            val id = "emb-${UUID.randomUUID().toString().take(8)}"
            // 使用独立前缀文件名，避免同名重导入覆盖已嵌入原件导致撤销丢失
            val dst = File(dir, "${id}_$safeName")
            copyStream(src, dst)
            val sha = sha256Of(dst)

            val current = readEmbeddedManifest(app).toMutableList()
            // 仅替换尚未写入的同名暂存项；已写入 boot 的同名项标记为待移除以便撤销可完整还原
            val toDrop = current.filter {
                !it.installedInBoot && (it.name.equals(meta.name, ignoreCase = true) || it.fileName.equals(safeName, ignoreCase = true))
            }
            toDrop.forEach { safeDeleteInsideEmbedded(app, it.filePath) }
            current.removeAll(toDrop.toSet())
            for (i in current.indices) {
                val item = current[i]
                if (item.installedInBoot && item.name.equals(meta.name, ignoreCase = true)) {
                    current[i] = item.copy(pendingAction = KpmPendingEmbedAction.REMOVE)
                }
            }
            val projected = KpmManagerParser.resolveFinalEmbeddedList(current).size + 1
            if (projected > KpmManagerParser.MAX_EMBEDDED_MODULES) {
                safeDeleteInsideEmbedded(app, dst.absolutePath)
                error("静态嵌入模块数量已达内核上限（${KpmManagerParser.MAX_EMBEDDED_MODULES} 个）")
            }
            current += KpmEmbeddedModule(
                id = id,
                name = meta.name,
                fileName = safeName,
                filePath = dst.absolutePath,
                version = meta.version,
                author = meta.author,
                description = meta.description,
                args = args.trim(),
                event = "pre-kernel-init",
                sha256 = sha,
                sizeBytes = dst.length(),
                installedInBoot = false,
                pendingAction = KpmPendingEmbedAction.ADD,
            )
            writeEmbeddedManifest(app, current)
            current
        }
    }

    /** 方式 3（队列管理）：标记移除或撤销某个待处理嵌入项。 */
    suspend fun toggleRemoveEmbedded(context: Context, moduleId: String): List<KpmEmbeddedModule> = withContext(Dispatchers.IO) {
        manifestMutex.withLock {
            val app = context.applicationContext
            val current = readEmbeddedManifest(app).toMutableList()
            val idx = current.indexOfFirst { it.id == moduleId }
            if (idx < 0) return@withLock current
            val target = current[idx]
            when {
                !target.installedInBoot && target.pendingAction == KpmPendingEmbedAction.ADD -> {
                    current.removeAt(idx)
                    safeDeleteInsideEmbedded(app, target.filePath)
                }
                target.installedInBoot && target.pendingAction == KpmPendingEmbedAction.REMOVE -> {
                    current[idx] = target.copy(pendingAction = KpmPendingEmbedAction.NONE)
                }
                target.installedInBoot -> {
                    current[idx] = target.copy(pendingAction = KpmPendingEmbedAction.REMOVE)
                }
            }
            writeEmbeddedManifest(app, current)
            current
        }
    }

    /** 方式 3（撤销队列更改）：丢弃所有未写入 boot 的待嵌入/待移除变更，恢复到与当前 boot 一致。 */
    suspend fun discardPendingEmbeddedChanges(context: Context): List<KpmEmbeddedModule> = withContext(Dispatchers.IO) {
        manifestMutex.withLock {
            val app = context.applicationContext
            val current = readEmbeddedManifest(app)
            current.filter { !it.installedInBoot }.forEach { staged ->
                safeDeleteInsideEmbedded(app, staged.filePath)
            }
            val cleaned = KpmManagerParser.discardPendingEmbeddedChanges(current)
            writeEmbeddedManifest(app, cleaned)
            JournalQueue.enqueue(app) { it.append("已撤销全部未应用的 KPM 嵌入队列变更", "KPM_EMBED_UNDO") }
            cleaned
        }
    }

    /**
     * 核心原子流水线（五大启动镜像操作共用）：
     * - [KpmBootOperationKind.ENABLE_BASE]：启用 KPM 内核底座（注入底座 + AOSP 链式重签 + 写入回读）；
     * - [KpmBootOperationKind.APPLY_EMBEDDED]：批量静态嵌入/移除 `.kpm`（干净内核 + 注入底座 + 批量 `-M` + AOSP 链式重签 + 写入回读）；
     * - [KpmBootOperationKind.RESIGN_BOOT_ONLY]：补签当前 `boot`（保留载荷，直接补打 AOSP `CHAIN(boot)` 签名并回写）；
     * - [KpmBootOperationKind.UNINSTALL_BASE]：卸载 KPM 底座（反打脱壳/还原纯净内核 + 停用自启 + AOSP 链式重签 + 写入回读）；
     * - [KpmBootOperationKind.RESTORE_BACKUP]：还原最近一次写前备份 `boot`（自动校验/补打 AOSP 链式签名并回读）。
     */
    suspend fun executeBootOperation(
        context: Context,
        kind: KpmBootOperationKind,
        onProgress: (KpmBootStepProgress) -> Unit,
    ): KpmBootStepProgress = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workId = UUID.randomUUID().toString().take(10)
        val workDir = File(app.cacheDir, "kpm-boot-apply-$workId")
        var wrotePartition = false
        var latestBackupPath = ""
        var currentStep = 0

        try {
            val workspace = WorkspacePaths.prepare(app)
            val kptools = kptoolsBin(app)
            val magiskboot = magiskbootBin(app)

            val currentEmbedded = manifestMutex.withLock { readEmbeddedManifest(app) }
            val finalEmbeddedList = if (kind == KpmBootOperationKind.APPLY_EMBEDDED) {
                KpmManagerParser.resolveFinalEmbeddedList(currentEmbedded)
            } else {
                currentEmbedded.filter { it.installedInBoot }
            }
            if (kind == KpmBootOperationKind.APPLY_EMBEDDED || kind == KpmBootOperationKind.ENABLE_BASE) {
                check(finalEmbeddedList.size <= KpmManagerParser.MAX_EMBEDDED_MODULES) {
                    "待嵌入模块数量（${finalEmbeddedList.size}）超过上限（${KpmManagerParser.MAX_EMBEDDED_MODULES}）"
                }
                finalEmbeddedList.forEach { mod ->
                    val f = File(mod.filePath)
                    check(isInsideEmbeddedDir(app, f) && f.isFile && f.length() > 0L) {
                        "嵌入源文件缺失或路径越界：${mod.fileName}，请重新导入"
                    }
                    if (mod.sha256.isNotBlank()) {
                        check(sha256Of(f).equals(mod.sha256, ignoreCase = true)) {
                            "嵌入源文件 ${mod.fileName} SHA-256 摘要不匹配，已拦截！"
                        }
                    }
                }
            }

            if (workDir.exists()) workDir.deleteRecursively()
            check(workDir.mkdirs()) { "无法创建启动镜像处理暂存目录" }

            acquireExportLock().use {
                // ===== 阶段 1/5：锁定槽位、15% 电量锁、写前整份备份当前 boot 与核验父 vbmeta =====
                currentCoroutineContext().ensureActive()
                currentStep = 0
                onProgress(
                    KpmBootStepProgress(
                        stepIndex = 0,
                        stageTitle = "锁定槽位与写前整份备份",
                        detail = "正在核验电量、当前活动运行槽，并备份当前槽 boot 分区…",
                        fraction = 0.10f,
                    ),
                )
                PartitionGuard.requirePower(app, "boot")
                val slot = readRunningSlot().slot ?: error("无法确认当前活动运行槽，已停止操作。")
                val bootNode = "/dev/block/by-name/boot${slot.suffix}"
                val vbNode = "/dev/block/by-name/vbmeta${slot.suffix}"
                val bootCapacity = SuShell.run("blockdev --getsize64 $bootNode").trim().toLongOrNull()
                    ?: error("无法读取 boot 分区容量（$bootNode）")
                check(bootCapacity in (16L * 1024L * 1024L)..(512L * 1024L * 1024L)) {
                    "boot 分区容量异常（$bootCapacity B）"
                }

                val backupDir = File(workspace, "Backup/${slot.label}")
                check(backupDir.isDirectory || backupDir.mkdirs()) { "无法创建备份目录" }
                val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val backupBoot = File(backupDir, "kpm-boot-$ts.img")
                SuShell.orThrow("dd if=$bootNode of=${shQuote(backupBoot.absolutePath)} bs=1048576 conv=fsync")
                check(backupBoot.isFile && backupBoot.length() == bootCapacity) {
                    "写前备份 boot 不完整（期望 $bootCapacity B，实际 ${backupBoot.length()} B），已中止。"
                }
                val backupSha = sha256Of(backupBoot)
                val liveBootSha = SuShell.run("head -c $bootCapacity $bootNode | sha256sum").substringBefore(' ').trim()
                check(liveBootSha.equals(backupSha, ignoreCase = true)) {
                    "写前备份 boot 校验不一致，已中止。"
                }
                latestBackupPath = backupBoot.absolutePath
                // 写入私有目录完整校验收据（含 SHA-256、槽位、系统指纹与当前嵌入清单快照）
                writeBackupReceipt(app, slot, backupBoot, backupSha, bootCapacity, currentEmbedded)

                val liveVbmeta = File(workDir, "vbmeta.img")
                SuShell.orThrow("dd if=$vbNode of=${shQuote(liveVbmeta.absolutePath)} bs=65536 conv=fsync")
                check(liveVbmeta.isFile && liveVbmeta.length() > 0L) { "无法读取当前槽顶层 vbmeta" }

                val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
                val keyBlob = AvbResign.pubBlob(key)
                val keySha1 = AvbResign.sha1Hex(keyBlob)
                val parentChains = AvbTool.descriptors(liveVbmeta).filter { it.tag == 4 && it.partitionName == "boot" }
                check(parentChains.size == 1 && MessageDigest.isEqual(parentChains.single().publicKey, keyBlob)) {
                    "当前顶层 vbmeta 的 CHAIN(boot) 公钥不是 DashRoot 内置 AOSP testkey，无法安全链式重签，已拦截！"
                }

                // 仅当原厂备份属于当前同槽且与当前系统指纹匹配时才允许作为应急回退源，防止旧系统回退降级 rollbackIndex 或误移植旧内核
                val factoryBoot = File(workspace, "FactoryImage/boot.img").takeIf { f ->
                    if (!f.isFile || f.length() != bootCapacity) return@takeIf false
                    val tagFile = File(workspace, "FactoryImage/slot_tag.json")
                    val reportFile = File(workspace, "报告/factory-backup.json")
                    val fpMatches = listOf(tagFile, reportFile).any { rf ->
                        rf.isFile && runCatching { rf.readText(Charsets.UTF_8).contains(Build.FINGERPRINT) }.getOrDefault(false)
                    }
                    fpMatches
                }

                // 严格优先以当前实时 boot（backupBoot）作为 AVB 元数据基准，防止陈旧原厂镜像降级 rollbackIndex
                val liveHdr = readAvbHeader(backupBoot)?.takeIf { it.algo != 0 }
                val factoryHdr = factoryBoot?.let { readAvbHeader(it) }?.takeIf { it.algo != 0 }
                val metaSourceBoot = when {
                    liveHdr != null -> backupBoot
                    factoryHdr != null && factoryBoot != null -> factoryBoot
                    else -> error("无法从当前 boot 读取有效的链式 AVB 元数据，无法安全重签。")
                }
                val metaHdr = requireNotNull(readAvbHeader(metaSourceBoot))
                val effectiveRollback = maxOf(metaHdr.rollback, liveHdr?.rollback ?: 0L)
                val metaDescs = AvbTool.descriptors(metaSourceBoot)
                val metaHashDesc = metaDescs.firstOrNull { it.tag == 2 && it.partitionName == "boot" }
                    ?: error("基准 boot 镜像缺少 HASH(boot) 描述符")
                val salt = metaHashDesc.salt.takeIf { it.isNotEmpty() } ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
                val hashAlg = metaHashDesc.hashAlgorithm.ifBlank { "sha256" }
                val propsRaw = metaDescs.filter { it.tag == 0 }.map { it.raw }

                // ===== 阶段 2/5 与 3/5：按操作类型准备待签名 boot 载荷 =====
                val unsignedBootToSign: File
                var alreadyVerifiedSignedBoot: File? = null
                var restoredReceipt: VerifiedBackupReceipt? = null
                when (kind) {
                    KpmBootOperationKind.RESIGN_BOOT_ONLY -> {
                        currentCoroutineContext().ensureActive()
                        currentStep = 1
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 1,
                                stageTitle = "保留当前 boot 镜像载荷",
                                detail = "已完整备份当前 boot（SHA-256 ${backupSha.take(12)}…），准备读取链式签名元数据…",
                                fraction = 0.36f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        currentStep = 2
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 2,
                                stageTitle = "读取当前 AVB 链式元数据",
                                detail = "已定位 CHAIN(boot) 签名算法与回滚索引（rollback=$effectiveRollback），准备补打 AOSP 链式签名…",
                                fraction = 0.56f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        unsignedBootToSign = backupBoot
                    }

                    KpmBootOperationKind.RESTORE_BACKUP -> {
                        currentCoroutineContext().ensureActive()
                        currentStep = 1
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 1,
                                stageTitle = "读取目标历史 boot 备份",
                                detail = "正在定位同槽同版本已校验写前备份（本次现场已另存为 ${backupBoot.name}）…",
                                fraction = 0.32f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        val receipts = listVerifiedBackupReceipts(app, slot, excludeName = backupBoot.name)
                        val chosen = receipts.firstOrNull { it.bytes == bootCapacity }
                            ?: error("未找到当前系统指纹且经过完整性登记的历史 boot 备份，为防止刷入损坏或跨版本镜像已拦截。")

                        currentStep = 2
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 2,
                                stageTitle = "核验镜像完整性与 SHA-256",
                                detail = "正在全量校验备份 ${chosen.backupFile.name} 的原始 SHA-256 与 AOSP 链式签名…",
                                fraction = 0.52f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        val restoreWork = File(workDir, "restore-target.img")
                        copyStream(chosen.backupFile, restoreWork)
                        val actualRestoreSha = sha256Of(restoreWork)
                        check(actualRestoreSha.equals(chosen.sha256, ignoreCase = true)) {
                            "目标备份文件 ${chosen.backupFile.name} 的 SHA-256 已被篡改或磁盘损坏（期望 ${chosen.sha256.take(12)}，实际 ${actualRestoreSha.take(12)}），已拒绝还原并禁止重签！"
                        }
                        val restoreHdr = readAvbHeader(restoreWork)
                        if (restoreHdr != null && restoreHdr.rollback < effectiveRollback) {
                            error("目标备份回滚索引（${restoreHdr.rollback}）低于当前槽（$effectiveRollback），拒绝降级写回。")
                        }
                        val preVerified = runCatching {
                            AvbTool.verifyChainedPartition(
                                parentVbmeta = liveVbmeta,
                                childImage = restoreWork,
                                partitionName = "boot",
                                expectedPublicKey = keyBlob,
                                expectedPartitionSize = bootCapacity,
                            )
                        }.isSuccess
                        if (preVerified) {
                            alreadyVerifiedSignedBoot = restoreWork
                        }
                        restoredReceipt = chosen
                        unsignedBootToSign = restoreWork
                    }

                    KpmBootOperationKind.UNINSTALL_BASE -> {
                        currentCoroutineContext().ensureActive()
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 1,
                                stageTitle = "解包并反打脱壳剥离底座",
                                detail = "正在解包当前 boot 并剥离内核底座与全部静态嵌入模块…",
                                fraction = 0.30f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        val unpackDir = File(workDir, "unpack-uninstall").apply { mkdirs() }
                        val workBoot = File(unpackDir, "boot.img")
                        copyStream(backupBoot, workBoot)
                        val unpackRes = execLocal(listOf(magiskboot.absolutePath, "unpack", workBoot.absolutePath), unpackDir, 60_000L)
                        check(unpackRes.exitCode == 0) { "解包当前 boot 失败：${unpackRes.summary()}" }
                        val kernelFile = File(unpackDir, "kernel")
                        check(kernelFile.isFile && kernelFile.length() > 0L) { "解包后未找到 kernel 载荷" }

                        val preList = execLocal(listOf(kptools.absolutePath, "-i", kernelFile.absolutePath, "-l"), unpackDir, 30_000L)
                        val patchState = KpmPatchPolicy.parseKernelPatchState(preList.output)
                        val cleanKernel = File(unpackDir, "kernel.clean")
                        when (patchState) {
                            KpmPatchPolicy.KernelPatchState.PATCHED -> {
                                val unpatchRes = execLocal(
                                    listOf(kptools.absolutePath, "-u", "-i", kernelFile.absolutePath, "-o", cleanKernel.absolutePath),
                                    unpackDir,
                                    60_000L,
                                )
                                if (unpatchRes.exitCode != 0 || !cleanKernel.isFile || cleanKernel.length() <= 0L) {
                                    check(factoryBoot != null) {
                                        "内核反打脱壳失败（${unpatchRes.summary()}），且缺少原厂 FactoryImage/boot.img 基准。"
                                    }
                                    val facDir = File(workDir, "fac-unpack").apply { mkdirs() }
                                    val facCopy = File(facDir, "boot.img")
                                    copyStream(factoryBoot, facCopy)
                                    val facUnpack = execLocal(listOf(magiskboot.absolutePath, "unpack", facCopy.absolutePath), facDir, 60_000L)
                                    val facKernel = File(facDir, "kernel")
                                    check(facUnpack.exitCode == 0 && facKernel.isFile) { "解包原厂 FactoryImage/boot.img 失败" }
                                    copyStream(facKernel, cleanKernel)
                                }
                            }
                            KpmPatchPolicy.KernelPatchState.UNPATCHED -> {
                                copyStream(kernelFile, cleanKernel)
                            }
                            KpmPatchPolicy.KernelPatchState.UNKNOWN -> {
                                error("无法确认当前 kernel 的修补状态（${preList.summary()}），已保守中止。")
                            }
                        }

                        val postCleanList = execLocal(listOf(kptools.absolutePath, "-i", cleanKernel.absolutePath, "-l"), unpackDir, 30_000L)
                        check(KpmPatchPolicy.parseKernelPatchState(postCleanList.output) == KpmPatchPolicy.KernelPatchState.UNPATCHED) {
                            "脱壳后校验仍存在修补残留，已中止写入以防异常。"
                        }

                        currentCoroutineContext().ensureActive()
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 2,
                                stageTitle = "重打包纯净内核并停用自启",
                                detail = "正在将脱壳后的纯净内核重新打包为 boot.img 并停用 DashRoot KPM 自启脚本…",
                                fraction = 0.52f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        if (kernelFile.exists()) kernelFile.delete()
                        check(cleanKernel.renameTo(kernelFile)) { "无法替换为纯净 kernel 文件" }
                        val repackRes = execLocal(listOf(magiskboot.absolutePath, "repack", workBoot.absolutePath), unpackDir, 60_000L)
                        val newBoot = File(unpackDir, "new-boot.img")
                        check(repackRes.exitCode == 0 && newBoot.isFile && newBoot.length() > 0L) {
                            "重打包纯净 boot 失败：${repackRes.summary()}"
                        }
                        check(newBoot.length() <= bootCapacity) {
                            "重打包后的纯净 boot（${newBoot.length()} B）超过分区容量（$bootCapacity B），已中止。"
                        }
                        unsignedBootToSign = newBoot
                    }

                    KpmBootOperationKind.ENABLE_BASE, KpmBootOperationKind.APPLY_EMBEDDED -> {
                        currentCoroutineContext().ensureActive()
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 1,
                                stageTitle = "解包并核验干净内核源",
                                detail = "正在解包启动镜像并核验 CONFIG_KALLSYMS_ALL 与当前内核修补状态…",
                                fraction = 0.28f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        val kpimg = File(workDir, "kpimg")
                        app.assets.open(KpmAssets.KPIMG_ASSET).use { input ->
                            FileOutputStream(kpimg).use { output -> input.copyTo(output); output.fd.sync() }
                        }
                        check(sha256Of(kpimg).equals(KpmAssets.KPIMG_SHA256, ignoreCase = true)) {
                            "内置内核底座映像摘要校验失败，安装包可能已损坏"
                        }

                        val unpackDir = File(workDir, "unpack").apply { mkdirs() }
                        val workBoot = File(unpackDir, "boot.img")
                        copyStream(backupBoot, workBoot)
                        val unpackRes = execLocal(listOf(magiskboot.absolutePath, "unpack", workBoot.absolutePath), unpackDir, 60_000L)
                        check(unpackRes.exitCode == 0) { "magiskboot 解包失败：${unpackRes.summary()}" }
                        val kernelFile = File(unpackDir, "kernel")
                        check(kernelFile.isFile && kernelFile.length() > 0L) { "解包后未找到 kernel 载荷" }

                        val preList = execLocal(listOf(kptools.absolutePath, "-i", kernelFile.absolutePath, "-l"), unpackDir, 30_000L)
                        val patchState = KpmPatchPolicy.parseKernelPatchState(preList.output)
                        val kernelOri = File(unpackDir, "kernel.ori")
                        when (patchState) {
                            KpmPatchPolicy.KernelPatchState.PATCHED -> {
                                val unpatchRes = execLocal(
                                    listOf(kptools.absolutePath, "-u", "-i", kernelFile.absolutePath, "-o", kernelOri.absolutePath),
                                    unpackDir,
                                    60_000L,
                                )
                                if (unpatchRes.exitCode != 0 || !kernelOri.isFile || kernelOri.length() <= 0L) {
                                    check(factoryBoot != null) {
                                        "当前内核已修补但反打补丁失败（${unpatchRes.summary()}），且缺少 FactoryImage/boot.img 原厂留底。"
                                    }
                                    val facDir = File(workDir, "fac-unpack").apply { mkdirs() }
                                    val facCopy = File(facDir, "boot.img")
                                    copyStream(factoryBoot, facCopy)
                                    val facUnpack = execLocal(listOf(magiskboot.absolutePath, "unpack", facCopy.absolutePath), facDir, 60_000L)
                                    val facKernel = File(facDir, "kernel")
                                    check(facUnpack.exitCode == 0 && facKernel.isFile) { "解包原厂 FactoryImage/boot.img 失败" }
                                    copyStream(facKernel, kernelOri)
                                }
                            }
                            KpmPatchPolicy.KernelPatchState.UNPATCHED -> {
                                check(kernelFile.renameTo(kernelOri)) { "无法暂存原始 kernel 文件" }
                            }
                            KpmPatchPolicy.KernelPatchState.UNKNOWN -> {
                                error("无法识别当前 kernel 的底座状态（${preList.summary()}），已保守中止。")
                            }
                        }

                        val cfgRes = execLocal(listOf(kptools.absolutePath, "-i", kernelOri.absolutePath, "-f"), unpackDir, 45_000L)
                        check(cfgRes.exitCode == 0) { "读取内核配置失败：${cfgRes.summary()}" }
                        KpmPatchPolicy.verifyKernelConfig(cfgRes.output)?.let { error(it) }

                        currentCoroutineContext().ensureActive()
                        onProgress(
                            KpmBootStepProgress(
                                stepIndex = 2,
                                stageTitle = if (finalEmbeddedList.isEmpty()) "静态注入 KPM 内核底座" else "静态嵌入 ${finalEmbeddedList.size} 个 KPM 模块",
                                detail = if (finalEmbeddedList.isEmpty()) {
                                    "正在将 DashRoot 原生 KPM 底座静态注入内核并重打包…"
                                } else {
                                    "正在将 ${finalEmbeddedList.joinToString("、") { it.name }} 静态嵌入内核并重打包…"
                                },
                                fraction = 0.50f,
                                backupPath = backupBoot.absolutePath,
                            ),
                        )
                        if (kernelFile.exists()) kernelFile.delete()
                        val embedArgs = KpmManagerParser.buildKptoolsEmbedArgs(
                            kptoolsPath = kptools.absolutePath,
                            srcKernelPath = kernelOri.absolutePath,
                            kpimgPath = kpimg.absolutePath,
                            outKernelPath = kernelFile.absolutePath,
                            embeddedList = finalEmbeddedList,
                        )
                        val patchRes = execLocal(embedArgs, unpackDir, 120_000L)
                        check(patchRes.exitCode == 0 && kernelFile.isFile && kernelFile.length() > 0L) {
                            "kptools 修补/嵌入失败（exit=${patchRes.exitCode}）：${patchRes.summary()}"
                        }
                        val postList = execLocal(listOf(kptools.absolutePath, "-i", kernelFile.absolutePath, "-l"), unpackDir, 30_000L)
                        check(postList.exitCode == 0 && KpmPatchPolicy.isKernelPatched(postList.output)) {
                            "修补后未确认 patched=true，已中止（${postList.summary()}）"
                        }
                        if (finalEmbeddedList.isNotEmpty()) {
                            val actualEmbedded = KpmManagerParser.parseEmbeddedNamesFromKernelList(postList.output)
                                .map { it.lowercase(Locale.ROOT) }.toSet()
                            val missing = finalEmbeddedList.filter { it.name.lowercase(Locale.ROOT) !in actualEmbedded }
                            check(missing.isEmpty()) {
                                "修补后内核未检出待嵌入模块（${missing.joinToString("、") { it.name }}），已中止写入！"
                            }
                        }

                        val repackRes = execLocal(listOf(magiskboot.absolutePath, "repack", workBoot.absolutePath), unpackDir, 60_000L)
                        val newBoot = File(unpackDir, "new-boot.img")
                        check(repackRes.exitCode == 0 && newBoot.isFile && newBoot.length() > 0L) {
                            "magiskboot 重打包失败：${repackRes.summary()}"
                        }
                        check(newBoot.length() <= bootCapacity) {
                            "重打包后的 boot.img（${newBoot.length()} B）超过分区容量（$bootCapacity B），已中止。"
                        }
                        unsignedBootToSign = newBoot
                    }
                }

                // ===== 阶段 4/5：AOSP CHAIN(boot) 流式链式重签 + 父子全字节公钥/载荷验收 =====
                currentCoroutineContext().ensureActive()
                currentStep = 3
                onProgress(
                    KpmBootStepProgress(
                        stepIndex = 3,
                        stageTitle = "AOSP 链式重签与验签",
                        detail = if (alreadyVerifiedSignedBoot != null) {
                            "目标备份自带完好 AOSP 链式签名，正在复核父子 CHAIN(boot) 信任链…"
                        } else {
                            "正在流式为 boot.img 签署 AOSP testkey 链式尾部并执行父子 CHAIN(boot) 全字节核验…"
                        },
                        fraction = 0.72f,
                        backupPath = backupBoot.absolutePath,
                    ),
                )
                val signedBoot = alreadyVerifiedSignedBoot ?: File(workDir, "boot-signed.img").also { dst ->
                    AvbTool.addHashFooterToCopy(
                        src = unsignedBootToSign,
                        dst = dst,
                        partitionSize = bootCapacity,
                        partitionName = "boot",
                        algId = metaHdr.algo,
                        key = key,
                        rollbackIndex = effectiveRollback,
                        salt = salt,
                        propsRaw = propsRaw,
                        hashAlgorithm = hashAlg,
                        headerFlags = 0,
                        rollbackIndexLocation = 0,
                    )
                }
                check(signedBoot.length() == bootCapacity) {
                    "链式重签后的 boot.img 长度（${signedBoot.length()} B）与分区容量（$bootCapacity B）不符！"
                }
                val verified = AvbTool.verifyChainedPartition(
                    parentVbmeta = liveVbmeta,
                    childImage = signedBoot,
                    partitionName = "boot",
                    expectedPublicKey = keyBlob,
                    expectedPartitionSize = bootCapacity,
                    expectedRollbackIndex = effectiveRollback,
                )
                val signedSha = sha256Of(signedBoot)

                // ===== 阶段 5/5：写入当前槽 boot 分区 + 整段 SHA-256 回读校验 + 同步托管清单 =====
                currentCoroutineContext().ensureActive()
                currentStep = 4
                onProgress(
                    KpmBootStepProgress(
                        stepIndex = 4,
                        stageTitle = "写入分区与整段回读核验",
                        detail = "正在写入 ${slot.label} 槽 boot 分区并执行全容量 SHA-256 读回比对…",
                        fraction = 0.88f,
                        backupPath = backupBoot.absolutePath,
                    ),
                )
                PartitionGuard.requirePower(app, "boot")
                // 落盘写入中事务标记，若写入阶段中断可明确区分写前失败与写中中断
                val marker = writeMarkerFile(app)
                runCatching {
                    marker.writeText(
                        JSONObject()
                            .put("operation", kind.name)
                            .put("slot", slot.label)
                            .put("backup_path", backupBoot.absolutePath)
                            .put("backup_sha256", backupSha)
                            .put("target_sha256", signedSha)
                            .put("started_at_ms", System.currentTimeMillis())
                            .toString(2),
                        Charsets.UTF_8,
                    )
                }
                wrotePartition = true
                SuShell.orThrow("dd if=${shQuote(signedBoot.absolutePath)} of=$bootNode bs=1048576 conv=fsync")
                val readBackSha = SuShell.run("head -c $bootCapacity $bootNode | sha256sum").substringBefore(' ').trim()
                check(readBackSha.equals(signedSha, ignoreCase = true)) {
                    "boot 分区写后回读 SHA-256 不一致（期望 ${signedSha.take(16)}，实际 ${readBackSha.take(16)}），请勿重启并立即从已校验写前备份恢复！"
                }
                runCatching { marker.delete() }
                wrotePartition = false

                // 同步托管清单与自启脚本状态
                manifestMutex.withLock {
                    when (kind) {
                        KpmBootOperationKind.APPLY_EMBEDDED -> {
                            currentEmbedded.filter { it.pendingAction == KpmPendingEmbedAction.REMOVE }.forEach { removed ->
                                safeDeleteInsideEmbedded(app, removed.filePath)
                            }
                            val committed = finalEmbeddedList.map {
                                it.copy(installedInBoot = true, pendingAction = KpmPendingEmbedAction.NONE)
                            }
                            writeEmbeddedManifest(app, committed)
                        }
                        KpmBootOperationKind.UNINSTALL_BASE -> {
                            execSu("rm -f $PERSIST_SERVICE_SCRIPT", 10_000L)
                            currentEmbedded.forEach { mod -> safeDeleteInsideEmbedded(app, mod.filePath) }
                            writeEmbeddedManifest(app, emptyList())
                        }
                        KpmBootOperationKind.RESTORE_BACKUP -> {
                            val restoredItems = restoredReceipt?.embeddedManifestJson
                                ?.takeIf { it.isNotBlank() }
                                ?.let { KpmManagerParser.decodeEmbeddedManifest(it) }
                                ?.filter { it.installedInBoot && isInsideEmbeddedDir(app, File(it.filePath)) && File(it.filePath).isFile }
                                .orEmpty()
                            writeEmbeddedManifest(app, restoredItems)
                        }
                        else -> Unit
                    }
                }
                // 若启用底座或嵌入后存在已启用的 DashRoot 持久模块，自动补装自启加载脚本
                if (kind == KpmBootOperationKind.ENABLE_BASE || kind == KpmBootOperationKind.APPLY_EMBEDDED) {
                    val hasPersist = execSu("ls $PERSIST_ROOT/*.kpm 2>/dev/null | head -n 1", 5_000L).output.isNotBlank()
                    if (hasPersist) {
                        runCatching { ensurePersistAutoLoaderInstalled(app, kpatchBin(app)) }
                    }
                }

                // 落盘溯源报告
                val reportDir = File(workspace, "报告").apply { mkdirs() }
                val reportFile = File(reportDir, BOOT_APPLY_REPORT)
                val reportJson = JSONObject()
                    .put("format", "dashroot-kpm-boot-apply-v1")
                    .put("operation", kind.name)
                    .put("created_at_ms", System.currentTimeMillis())
                    .put("slot", slot.label)
                    .put("backup_file", backupBoot.absolutePath)
                    .put("backup_sha256", backupSha)
                    .put("output_sha256", signedSha)
                    .put("bytes", bootCapacity)
                    .put("avb_algorithm", verified.algorithm)
                    .put("rollback_index", verified.rollbackIndex)
                    .put("key_sha1", keySha1)
                    .put("embedded_modules", JSONArray(if (kind == KpmBootOperationKind.UNINSTALL_BASE) emptyList<String>() else finalEmbeddedList.map { it.name }))
                val tmpReport = File(reportDir, ".$BOOT_APPLY_REPORT.tmp")
                FileOutputStream(tmpReport).use { out ->
                    out.write(reportJson.toString(2).toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                moveAtomic(tmpReport, reportFile)

                val doneMsg = when (kind) {
                    KpmBootOperationKind.ENABLE_BASE ->
                        "KPM 内核底座已注入并完成 AOSP 链式重签写入（${slot.label} 槽，回读 SHA-256 一致），重启设备后生效。"
                    KpmBootOperationKind.APPLY_EMBEDDED ->
                        "已完成 ${finalEmbeddedList.size} 个嵌入模块的内核修补、AOSP 链式重签与 ${slot.label} 槽写入校验，重启设备后立即生效。"
                    KpmBootOperationKind.RESIGN_BOOT_ONLY ->
                        "已完成当前 ${slot.label} 槽 boot 镜像的 AOSP 链式重签与回读校验，可安全重启。"
                    KpmBootOperationKind.UNINSTALL_BASE ->
                        "已卸载 KPM 内核底座并完成纯净 boot 的 AOSP 链式重签与 ${slot.label} 槽写入校验，重启后恢复原厂纯净内核。"
                    KpmBootOperationKind.RESTORE_BACKUP ->
                        "已将历史备份 boot 经 AOSP 链式签名核验后写回 ${slot.label} 槽，重启后恢复至备份前状态。"
                }
                JournalQueue.enqueue(app) { it.append(doneMsg, "KPM_BOOT_APPLY_OK") }
                val finalState = KpmBootStepProgress(
                    stepIndex = 4,
                    stageTitle = "全部完成 · 等待重启生效",
                    detail = doneMsg,
                    fraction = 1f,
                    finished = true,
                    succeeded = true,
                    backupPath = backupBoot.absolutePath,
                    reportPath = reportFile.absolutePath,
                )
                onProgress(finalState)
                finalState
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            val errMsg = err.message ?: "操作过程中发生未知异常"
            JournalQueue.enqueue(app) { it.append("KPM 启动镜像操作失败（${kind.title}）：$errMsg", "KPM_BOOT_APPLY_FAIL") }
            val failState = KpmBootStepProgress(
                stepIndex = currentStep,
                stageTitle = if (wrotePartition) "写入阶段异常 · 请勿重启" else "操作已中止",
                detail = if (wrotePartition) {
                    "$errMsg\n\n请勿重启设备，先通过「底座维护 → 还原最近写前备份 boot」恢复已校验的写前备份。"
                } else errMsg,
                fraction = 0f,
                finished = true,
                succeeded = false,
                wrotePartition = wrotePartition,
                error = errMsg,
                backupPath = latestBackupPath,
            )
            onProgress(failState)
            failState
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    suspend fun rebootDevice(): Boolean = withContext(Dispatchers.IO) {
        val res = execSu("svc power reboot || reboot", 8_000L)
        res.exitCode == 0
    }

    private data class CmdResult(val exitCode: Int, val output: String) {
        fun summary(): String = output.trim().lines().takeLast(3).joinToString(" | ").take(240)
    }

    private fun execSu(command: String, timeoutMs: Long): CmdResult {
        val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        return awaitProcess(proc, timeoutMs)
    }

    private fun execLocal(argv: List<String>, dir: File, timeoutMs: Long): CmdResult {
        val proc = ProcessBuilder(argv).directory(dir).redirectErrorStream(true).start()
        return awaitProcess(proc, timeoutMs)
    }

    private fun awaitProcess(proc: Process, timeoutMs: Long): CmdResult {
        val buf = ByteArrayOutputStream()
        val reader = Thread {
            runCatching {
                proc.inputStream.use { input ->
                    val chunk = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val n = input.read(chunk)
                        if (n <= 0) break
                        if (total < 128 * 1024) {
                            val keep = minOf(n, 128 * 1024 - total)
                            buf.write(chunk, 0, keep)
                            total += keep
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val done = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!done) {
            proc.destroyForcibly()
            reader.join(500)
            return CmdResult(124, "命令执行超时（${timeoutMs / 1000}s）")
        }
        reader.join(1000)
        return CmdResult(proc.exitValue(), buf.toString(Charsets.UTF_8.name()))
    }

    private fun readAvbHeader(file: File): AvbResign.Hdr? = runCatching {
        RandomAccessFile(file, "r").use { rf ->
            val loc = AvbResign.locate(rf) ?: return@runCatching null
            AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256))
        }
    }.getOrNull()

    private fun copyStream(src: File, dst: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { out ->
                input.copyTo(out, bufferSize = 1 shl 20)
                out.fd.sync()
            }
        }
    }

    private fun moveAtomic(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun shQuote(path: String): String = "'" + path.replace("'", "'\"'\"'") + "'"
}
