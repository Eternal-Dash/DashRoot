package com.dashroot.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal const val BUILTIN_MANAGER_PACKAGE = "me.weishu.kernelsu"
internal const val BUILTIN_MANAGER_VERSION = "3.3.1"
internal const val BUILTIN_MANAGER_CODE = 32680L
internal const val BUILTIN_MANAGER_SIGNER_SHA256 = "c371061b19d8c7d7d6133c6a9bafe198fa944e50c1b31c9d8daa8d7f1fc2d2d6"

internal fun ByteArray.hexDigest(): String = joinToString("") { "%02x".format(it) }

/** 管理器是否已安装。查询被系统限制时返回 UNKNOWN，调用方据此避免误拦或误判。 */
internal enum class ManagerPresence { INSTALLED, MISSING, UNKNOWN }

/** 管理器安装与兼容性检测结果（单一事实源，供选择页卡片、进入前拦截与安装引导弹窗共用）。 */
internal enum class ManagerInstallStatus {
    MATCHED,
    MISSING,
    VERSION_OLDER,
    VERSION_NEWER,
    SIGNATURE_MISMATCH,
    PR_VARIANT,
    QUERY_RESTRICTED,
}

internal data class ManagerInspection(
    val status: ManagerInstallStatus,
    val installedPackage: String? = null,
    val installedVersionName: String? = null,
    val installedVersionCode: Long? = null,
    val signerTrusted: Boolean? = null,
    val spec: ManagerSpec = ManagerCatalog.default,
) {
    /** 这些状态需要在点击「继续」时弹出安装/兼容性引导弹窗。 */
    val requiresGate: Boolean
        get() = status in setOf(
            ManagerInstallStatus.MISSING,
            ManagerInstallStatus.VERSION_OLDER,
            ManagerInstallStatus.VERSION_NEWER,
            ManagerInstallStatus.SIGNATURE_MISMATCH,
            ManagerInstallStatus.PR_VARIANT,
        )

    /** 是否可以直接唤起内置 APK 安装或覆盖升级（签名不同或已装更新版本会被系统拒绝覆盖）。 */
    val canDirectInstallBuiltin: Boolean
        get() = spec.hasCompleteBuiltinApk && status in setOf(
            ManagerInstallStatus.MISSING,
            ManagerInstallStatus.VERSION_OLDER,
            ManagerInstallStatus.PR_VARIANT,
            ManagerInstallStatus.QUERY_RESTRICTED,
        )

    /** 设备上已存在 KernelSU 实例，用户确认风险后允许沿用当前版本继续。 */
    val canContinueWithCurrent: Boolean
        get() = status in setOf(
            ManagerInstallStatus.MATCHED,
            ManagerInstallStatus.VERSION_OLDER,
            ManagerInstallStatus.VERSION_NEWER,
            ManagerInstallStatus.SIGNATURE_MISMATCH,
            ManagerInstallStatus.PR_VARIANT,
        )

    val installedDisplay: String
        get() = when (status) {
            ManagerInstallStatus.MISSING -> "未安装"
            ManagerInstallStatus.QUERY_RESTRICTED -> "系统限制查询"
            else -> {
                val prefix = if (status == ManagerInstallStatus.PR_VARIANT) spec.prDisplayName else spec.displayName
                val version = installedVersionName?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    if (it.startsWith("v", ignoreCase = true)) it else "v$it"
                } ?: "版本未知"
                val code = installedVersionCode?.takeIf { it > 0L }?.let { " ($it)" }.orEmpty()
                "$prefix $version$code"
            }
        }

    val cardSummary: String
        get() = when (status) {
            ManagerInstallStatus.MATCHED -> if (spec.builtinVersionCode != null) "$installedDisplay · 已核对正式版本与签名"
            else "$installedDisplay · 已核对正式包签名"
            ManagerInstallStatus.MISSING -> "未安装 ${spec.displayName} 管理器"
            ManagerInstallStatus.VERSION_OLDER -> "$installedDisplay · 低于内置 v${spec.builtinVersionName}，建议升级"
            ManagerInstallStatus.VERSION_NEWER ->
                if (signerTrusted == true) "$installedDisplay · 高于内置 v${spec.builtinVersionName}，支持直接沿用(未逐版实测)"
                else "$installedDisplay · 高于内置 v${spec.builtinVersionName}(签名未核验)"
            ManagerInstallStatus.SIGNATURE_MISMATCH ->
                if (signerTrusted == false) {
                    val reference = if (spec.hasCompleteBuiltinApk) "内置正式版" else "预期签名"
                    "$installedDisplay · 签名与${reference}不一致"
                }
                else "$installedDisplay · 系统未提供签名信息"
            ManagerInstallStatus.PR_VARIANT -> "$installedDisplay · PR 测试版，未做配套核验"
            ManagerInstallStatus.QUERY_RESTRICTED -> "系统限制查询，可在管理器内自行查看版本"
        }
}

/** 纯逻辑判定，便于单测覆盖全部兼容性组合。 */
internal fun classifyManagerPackage(
    packageName: String,
    versionName: String?,
    versionCode: Long,
    signerSha256List: List<String>?,
    spec: ManagerSpec = ManagerCatalog.default,
): ManagerInspection {
    val trusted = signerSha256List?.singleOrNull()?.equals(spec.builtinSignerSha256, ignoreCase = true)
    if (packageName != spec.officialPackage) {
        return ManagerInspection(
            status = ManagerInstallStatus.PR_VARIANT,
            installedPackage = packageName,
            installedVersionName = versionName,
            installedVersionCode = versionCode,
            signerTrusted = trusted,
            spec = spec,
        )
    }
    if (trusted == false) {
        return ManagerInspection(
            status = ManagerInstallStatus.SIGNATURE_MISMATCH,
            installedPackage = packageName,
            installedVersionName = versionName,
            installedVersionCode = versionCode,
            signerTrusted = false,
            spec = spec,
        )
    }
    val builtinCode = spec.builtinVersionCode
    val status = when {
        builtinCode != null && versionCode < builtinCode -> ManagerInstallStatus.VERSION_OLDER
        builtinCode != null && versionCode > builtinCode -> ManagerInstallStatus.VERSION_NEWER
        trusted == null -> ManagerInstallStatus.SIGNATURE_MISMATCH
        else -> ManagerInstallStatus.MATCHED
    }
    return ManagerInspection(
        status = status,
        installedPackage = packageName,
        installedVersionName = versionName,
        installedVersionCode = versionCode,
        signerTrusted = trusted,
        spec = spec,
    )
}

@Suppress("DEPRECATION")
internal fun inspectManager(context: Context, spec: ManagerSpec = ManagerCatalog.default): ManagerInspection {
    val pm = context.packageManager
    var restricted = false
    for (name in spec.candidatePackages) {
        val info = try {
            val flags = if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            pm.getPackageInfo(name, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            continue
        } catch (_: SecurityException) {
            restricted = true
            continue
        } catch (_: RuntimeException) {
            restricted = true
            continue
        }
        val signers: List<String>? = if (Build.VERSION.SDK_INT >= 28) {
            val signingInfo = info.signingInfo
            val raw = when {
                signingInfo == null -> null
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                else -> signingInfo.signingCertificateHistory
            }
            raw?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hexDigest() }
        } else {
            info.signatures?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hexDigest() }
        }
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return classifyManagerPackage(name, info.versionName, code, signers, spec)
    }
    return ManagerInspection(
        status = if (restricted) ManagerInstallStatus.QUERY_RESTRICTED else ManagerInstallStatus.MISSING,
        spec = spec,
    )
}

internal fun managerPresence(context: Context, spec: ManagerSpec = ManagerCatalog.default): ManagerPresence = when (inspectManager(context, spec).status) {
    ManagerInstallStatus.MISSING -> ManagerPresence.MISSING
    ManagerInstallStatus.QUERY_RESTRICTED -> ManagerPresence.UNKNOWN
    else -> ManagerPresence.INSTALLED
}

/** Keep the only file shared with the system installer in an app-private directory. */
internal fun managerInstallerIntent(context: Context, spec: ManagerSpec = ManagerCatalog.default): Intent {
    check(spec.hasCompleteBuiltinApk) { "${spec.displayName} 未配置内置安装包" }
    val asset = checkNotNull(spec.builtinApkAsset)
    val dir = File(context.cacheDir, "manager-installer")
    check(dir.isDirectory || dir.mkdirs()) { "无法创建安装文件目录" }
    val apk = File(dir, asset.substringAfterLast('/'))
    val writer = AtomicFile(apk)
    val digest = MessageDigest.getInstance("SHA-256")
    val stream = writer.startWrite()
    try {
        context.assets.open(asset).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
                stream.write(buffer, 0, size)
            }
        }
        check(digest.digest().hexDigest().equals(spec.builtinApkSha256, ignoreCase = true)) { "内置管理器校验失败" }
        writer.finishWrite(stream)
    } catch (failure: Exception) { writer.failWrite(stream); throw failure }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.managerfiles", apk)
    return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

@Composable
internal fun ManagerPackageCard(spec: ManagerSpec = ManagerCatalog.default) {
    key(spec) { ManagerPackageCardContent(spec) }
}

@Composable
private fun ManagerPackageCardContent(spec: ManagerSpec) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var inspection by remember { mutableStateOf<ManagerInspection?>(null) }
    var message by rememberSaveable { mutableStateOf("") }
    var preparing by remember { mutableStateOf(false) }
    var awaitingSource by remember { mutableStateOf(false) }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                revision++
                if (awaitingSource) {
                    scope.launch {
                        delay(150)
                        if (awaitingSource) {
                            awaitingSource = false
                            if (!context.packageManager.canRequestPackageInstalls()) {
                                message = "尚未开启「允许安装未知应用」权限，请开启后重试。"
                            }
                        }
                    }
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(revision) { inspection = withContext(Dispatchers.IO) { inspectManager(context, spec) } }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        revision++
        message = "已返回 DashRoot，安装状态以系统重新读取的结果为准。"
    }
    fun presentInstall() {
        if (preparing) return
        preparing = true
        message = ""
        scope.launch {
            try {
                readPower(context).modificationPause?.let { message = it; return@launch }
                val current = withContext(Dispatchers.IO) { inspectManager(context, spec) }
                inspection = current
                if (!current.canDirectInstallBuiltin) {
                    message = current.cardSummary
                    return@launch
                }
                val intent = withContext(Dispatchers.IO) { managerInstallerIntent(context, spec) }
                installer.launch(intent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "无法打开系统安装界面"
            } finally {
                preparing = false
            }
        }
    }
    val sources = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (awaitingSource) {
            awaitingSource = false
            if (context.packageManager.canRequestPackageInstalls()) presentInstall()
            else message = "系统未允许 DashRoot 发起安装，可在此重试。"
        }
    }
    val current = inspection
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("当前管理器检测", color = P.sub, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Text(
                    current?.cardSummary ?: "正在读取 ${spec.displayName} 版本…",
                    color = P.ink,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (current?.canDirectInstallBuiltin == true) {
                val actionLabel = when {
                    preparing -> "正在准备安装包…"
                    current.status == ManagerInstallStatus.VERSION_OLDER -> "升级至 v${spec.builtinVersionName}"
                    else -> "安装内置 ${spec.displayName} v${spec.builtinVersionName}"
                }
                TextButton(enabled = !preparing && !awaitingSource && Build.VERSION.SDK_INT >= 31, onClick = {
                    if (context.packageManager.canRequestPackageInstalls()) presentInstall()
                    else try {
                        awaitingSource = true
                        sources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    } catch (_: RuntimeException) {
                        awaitingSource = false
                        message = "系统安装授权页不可用"
                    }
                }) { Text(actionLabel, color = P.ink, fontWeight = FontWeight.SemiBold) }
            }
        }
        if (current?.canDirectInstallBuiltin == true && Build.VERSION.SDK_INT < 31) {
            Spacer(Modifier.height(4.dp))
            Text("内置版本需要 Android 12 或更高版本。", color = P.sub, fontSize = 12.sp)
        }
        if (message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(message, color = P.sub, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}
