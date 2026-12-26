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
import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
internal const val BUILTIN_MANAGER_VERSION = "3.3.2"
internal const val BUILTIN_MANAGER_CODE = 32767L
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

    /** 与安装引导的继续操作保持一致，旧版与 PR 包需先安装正式版并重新检查。 */
    val canContinueWithCurrent: Boolean
        get() = status in setOf(
            ManagerInstallStatus.MATCHED,
            ManagerInstallStatus.VERSION_NEWER,
            ManagerInstallStatus.SIGNATURE_MISMATCH,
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

/** 为已验真并落盘至 filesDir/manager_verified/ 的云端 APK 构造系统安装器 Intent。 */
internal fun verifiedApkInstallerIntent(context: Context, apkFile: File): Intent {
    val verifiedRoot = File(context.filesDir, "manager_verified").canonicalFile
    val canonicalApk = apkFile.canonicalFile
    check(canonicalApk.isFile && canonicalApk.path.startsWith(verifiedRoot.path + File.separator)) {
        "云端安装包路径不在受信任的验真目录内"
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.managerfiles", canonicalApk)
    return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** 快速从 /proc/version 与 Os.uname().release 读取并归一化本机 KMI（如 android15-6.6），兼容 Android 16 SELinux 限制。 */
internal fun detectDeviceKmiQuick(): String? = runCatching {
    val fromProc = runCatching {
        val procVersion = File("/proc/version")
        if (procVersion.canRead()) KsuPackageExtractor.normalizeKmi(procVersion.readText().take(4096)) else null
    }.getOrNull()
    if (!fromProc.isNullOrBlank()) return@runCatching fromProc
    val unameRelease = runCatching { android.system.Os.uname()?.release }.getOrNull()
    KsuPackageExtractor.normalizeKmi(unameRelease)
        ?: KsuPackageExtractor.normalizeKmi(System.getProperty("os.version"))
}.getOrNull()

@Composable
internal fun ManagerPackageCard(spec: ManagerSpec = ManagerCatalog.default) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(22.dp))
            .animateContentSize(
                animationSpec = if (reducedMotion) tween(0) else tween(260, easing = WizardMotion.EnterEasing),
            )
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        AnimatedContent(
            targetState = spec,
            contentKey = { it.kind },
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    val forward = targetState.kind.ordinal >= initialState.kind.ordinal
                    val dir = if (forward) 1 else -1
                    (fadeIn(tween(260, delayMillis = 45, easing = WizardMotion.EnterEasing)) +
                        slideInHorizontally(tween(280, easing = WizardMotion.EnterEasing)) { dir * 24 }) togetherWith
                        (fadeOut(tween(150, easing = WizardMotion.ExitEasing)) +
                            slideOutHorizontally(tween(170, easing = WizardMotion.ExitEasing)) { -dir * 18 })
                }
            },
            label = "manager-package-card-swap",
        ) { activeSpec ->
            ManagerPackageCardContent(activeSpec)
        }
    }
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
    var downloadingCloud by remember { mutableStateOf(false) }
    var cloudProgress by remember { mutableFloatStateOf(0f) }
    var cloudStage by remember { mutableStateOf("") }
    var awaitingSource by remember { mutableStateOf(false) }
    var pendingCloudInstall by remember { mutableStateOf(false) }
    var cachedBundle by remember { mutableStateOf<VerifiedManagerBundle?>(null) }

    val cloudState by ManagerUpdateRepository.observe(spec.kind).collectAsState()
    val cloudSupported = spec.updateSpec != null && spec.updateSpec.enabled

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                revision++
                if (cloudSupported) {
                    scope.launch {
                        ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = false)
                    }
                }
                if (awaitingSource) {
                    scope.launch {
                        delay(150)
                        if (awaitingSource) {
                            awaitingSource = false
                            pendingCloudInstall = false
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

    LaunchedEffect(spec.kind) {
        if (cloudSupported && cloudState.latestRelease == null && !cloudState.checking) {
            ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = false)
        }
    }

    LaunchedEffect(revision, cloudState.latestRelease?.versionCode) {
        val (ins, bundle) = withContext(Dispatchers.IO) {
            val i = inspectManager(context, spec)
            val targetCode = cloudState.latestRelease?.versionCode ?: i.installedVersionCode
            val b = if (cloudSupported && targetCode != null) {
                ManagerUpdateRepository.findVerifiedBundle(context, spec.kind, expectedVersionCode = targetCode)
            } else null
            i to b
        }
        inspection = ins
        cachedBundle = bundle
    }

    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch {
            if (cloudSupported) {
                ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = false)
            }
            revision++
            message = "已返回 DashRoot，安装状态以系统重新读取的结果为准。"
        }
    }

    fun presentBuiltinInstall() {
        if (preparing || downloadingCloud) return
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

    fun presentCloudInstall() {
        if (preparing || downloadingCloud || !cloudSupported) return
        downloadingCloud = true
        cloudProgress = 0.05f
        cloudStage = "正在连接官方发布源并校验摘要…"
        message = ""
        scope.launch {
            try {
                readPower(context).modificationPause?.let { message = it; return@launch }
                val kmi = withContext(Dispatchers.IO) { detectDeviceKmiQuick() }
                val res = ManagerUpdateRepository.downloadVerifiedBundle(
                    context = context.applicationContext,
                    kind = spec.kind,
                    targetKmi = kmi,
                ) { fraction, assetName ->
                    cloudProgress = fraction.coerceIn(0.05f, 1f)
                    val pct = (cloudProgress * 100f).toInt()
                    cloudStage = "校验下载 $assetName · $pct%"
                }
                val bundle = res.getOrThrow()
                cachedBundle = bundle
                cloudProgress = 1f
                cloudStage = "SHA-256 与官方签名校验通过，正在打开安装器…"
                val intent = withContext(Dispatchers.IO) { verifiedApkInstallerIntent(context, bundle.apkFile) }
                installer.launch(intent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = "云端新版获取失败(${error.message ?: "网络异常"})，可重试或改用内置正式版。"
            } finally {
                downloadingCloud = false
                revision++
            }
        }
    }

    val sources = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (awaitingSource) {
            awaitingSource = false
            val cloud = pendingCloudInstall
            pendingCloudInstall = false
            if (context.packageManager.canRequestPackageInstalls()) {
                if (cloud) presentCloudInstall() else presentBuiltinInstall()
            } else {
                message = "系统未允许 DashRoot 发起安装，可在此重试。"
            }
        }
    }

    fun requestInstall(cloud: Boolean) {
        if (preparing || downloadingCloud || awaitingSource || Build.VERSION.SDK_INT < 31) return
        if (context.packageManager.canRequestPackageInstalls()) {
            if (cloud) presentCloudInstall() else presentBuiltinInstall()
        } else {
            try {
                pendingCloudInstall = cloud
                awaitingSource = true
                sources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            } catch (_: RuntimeException) {
                awaitingSource = false
                pendingCloudInstall = false
                message = "系统安装授权页不可用"
            }
        }
    }

    val current = inspection
    val release = cloudState.latestRelease
    val installedCode = current?.installedVersionCode
    val builtinCode = spec.builtinVersionCode
    val cloudNewerThanBuiltin = cloudSupported && release != null &&
        cloudState.verdict != UpgradeVerdict.UNVERIFIED_ASSET &&
        cloudState.verdict != UpgradeVerdict.VERSION_CONFLICT &&
        (builtinCode == null || release.versionCode > builtinCode)
    val cloudNewerThanInstalled = cloudSupported && release != null &&
        cloudState.verdict != UpgradeVerdict.UNVERIFIED_ASSET &&
        cloudState.verdict != UpgradeVerdict.VERSION_CONFLICT &&
        installedCode != null && release.versionCode > installedCode
    val hasCloudUpdate = cloudNewerThanBuiltin || cloudNewerThanInstalled
    val cloudAutoFailed = cloudSupported && cloudState.checkFailed && release == null
    val cloudUpToDate = cloudSupported && !hasCloudUpdate && cloudState.verdict == UpgradeVerdict.UP_TO_DATE && release != null
    val cloudCachedReady = cachedBundle != null && release != null && cachedBundle?.release?.versionCode == release.versionCode
    val canInstallCloudNow = (hasCloudUpdate || (!spec.hasCompleteBuiltinApk && release != null)) &&
        current?.status in setOf(
            ManagerInstallStatus.MISSING,
            ManagerInstallStatus.VERSION_OLDER,
            ManagerInstallStatus.MATCHED,
            ManagerInstallStatus.PR_VARIANT,
            ManagerInstallStatus.QUERY_RESTRICTED,
        ) && (current?.installedVersionCode == null || release == null || release.versionCode > current.installedVersionCode)

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("当前已选 · ${spec.displayName}", color = P.sub, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                LocalSwap(
                    targetState = current?.cardSummary ?: "正在读取 ${spec.displayName} 版本…",
                    alignment = Alignment.CenterStart,
                    verticalDrift = 4.dp,
                ) { summaryText ->
                    Text(
                        summaryText,
                        color = P.ink,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (current?.canDirectInstallBuiltin == true && !canInstallCloudNow) {
                val actionLabel = when {
                    preparing -> "准备中…"
                    current.status == ManagerInstallStatus.VERSION_OLDER -> "升级内置 v${spec.builtinVersionName}"
                    else -> "安装内置 v${spec.builtinVersionName}"
                }
                TextButton(
                    enabled = !preparing && !downloadingCloud && !awaitingSource && Build.VERSION.SDK_INT >= 31,
                    onClick = { requestInstall(cloud = false) },
                ) {
                    LocalSwap(actionLabel, alignment = Alignment.Center) { label ->
                        Text(label, color = P.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 云端新版获取条（5 款管理器统一享有 SHA-256 与官方签名验真获取）
        if (cloudSupported) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = P.line)
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    val badgeLabel = when {
                        cloudState.checking -> "检查中"
                        !spec.hasCompleteBuiltinApk && release != null && current?.status == ManagerInstallStatus.MISSING -> "云端就绪"
                        cloudNewerThanBuiltin -> "有更新"
                        cloudNewerThanInstalled -> "可升级"
                        cloudUpToDate -> "已是最新"
                        cloudState.verdict == UpgradeVerdict.DOWNGRADE_BLOCKED -> "本机更新"
                        cloudAutoFailed -> "获取失败"
                        else -> "云端更新"
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(P.ink)
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        LocalSwap(badgeLabel, alignment = Alignment.Center, verticalDrift = 3.dp) { badge ->
                            Text(
                                text = badge,
                                color = P.inverse,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    val cloudSummary = when {
                        release != null -> "官方最新 v${release.versionName} (${release.versionCode})" +
                            if (cloudCachedReady) " · 已验真" else ""
                        cloudState.checking -> "正在查询官方最新正式版…"
                        cloudAutoFailed -> "暂未连上官方发布源，请点右侧重试"
                        else -> "支持 SHA-256 与官方签名验真获取"
                    }
                    LocalSwap(
                        targetState = cloudSummary,
                        alignment = Alignment.CenterStart,
                        verticalDrift = 4.dp,
                        modifier = Modifier.weight(1f),
                    ) { summary ->
                        Text(
                            text = summary,
                            color = P.sub,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (canInstallCloudNow && release != null) {
                        if (current?.canDirectInstallBuiltin == true) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(P.soft)
                                    .border(1.dp, P.line, CircleShape)
                                    .clickable(
                                        enabled = !preparing && !downloadingCloud && !awaitingSource && Build.VERSION.SDK_INT >= 31,
                                        role = Role.Button,
                                    ) { requestInstall(cloud = false) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = if (current.status == ManagerInstallStatus.VERSION_OLDER) "升级内置" else "安装内置",
                                    color = P.ink,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(P.ink)
                                .clickable(
                                    enabled = !preparing && !downloadingCloud && !awaitingSource && Build.VERSION.SDK_INT >= 31,
                                    role = Role.Button,
                                ) { requestInstall(cloud = true) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (downloadingCloud) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = P.inverse,
                                    strokeWidth = 1.7.dp,
                                )
                            }
                            Text(
                                text = when {
                                    downloadingCloud -> "拉取中…"
                                    cloudCachedReady -> "安装 v${release.versionName}"
                                    else -> "拉取云端 v${release.versionName}"
                                },
                                color = P.inverse,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(if (cloudAutoFailed) P.ink else P.soft)
                                .then(if (cloudAutoFailed) Modifier else Modifier.border(1.dp, P.line, CircleShape))
                                .clickable(
                                    enabled = !cloudState.checking && !downloadingCloud,
                                    role = Role.Button,
                                ) {
                                    message = ""
                                    scope.launch {
                                        ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = true)
                                        revision++
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (cloudState.checking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = if (cloudAutoFailed) P.inverse else P.ink,
                                    strokeWidth = 1.6.dp,
                                )
                            }
                            Text(
                                text = when {
                                    cloudState.checking -> "获取中"
                                    cloudAutoFailed -> "重新获取"
                                    else -> "检查更新"
                                },
                                color = if (cloudAutoFailed) P.inverse else P.ink,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // 流式下载与校验进度条
            LocalReveal(downloadingCloud) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val smooth by animateFloatAsState(
                        targetValue = cloudProgress.coerceIn(0f, 1f),
                        animationSpec = WizardMotion.PressSpring,
                        label = "pkg-card-cloud-progress",
                    )
                    Text(
                        text = cloudStage.ifBlank { "正在下载并校验官方正式版…" },
                        color = P.ink,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(P.line),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(smooth)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(P.ink),
                        )
                    }
                }
            }
        }

        if (current?.canDirectInstallBuiltin == true && Build.VERSION.SDK_INT < 31) {
            Spacer(Modifier.height(4.dp))
            Text("内置与云端版本安装需要 Android 12 或更高版本。", color = P.sub, fontSize = 12.sp)
        }
        if (message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(message, color = P.sub, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}
