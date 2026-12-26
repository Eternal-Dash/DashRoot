package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 安装引导弹窗的交互阶段：严格区分本地校验与外部系统页等待，杜绝取消/切后台后卡死。 */
internal enum class InstallGatePhase {
    IDLE,
    PREPARING_APK,
    DOWNLOADING_CLOUD,
    CHECKING,
    AWAITING_SOURCE,
    AWAITING_INSTALLER,
}

internal data class ManagerGateCopy(
    val badge: String,
    val title: String,
    val body: String,
    val primaryInstallLabel: String,
)

/** 根据检测结果生成精准的标题、状态徽章与兼容性说明（纯函数，便于单元测试）。 */
internal fun managerGateCopy(inspection: ManagerInspection): ManagerGateCopy {
    val spec = inspection.spec
    val name = spec.displayName
    if (!spec.hasCompleteBuiltinApk) {
        val title = when (inspection.status) {
            ManagerInstallStatus.MISSING -> "需要先安装 $name"
            ManagerInstallStatus.MATCHED -> "$name 已就绪"
            ManagerInstallStatus.PR_VARIANT -> "检测到 ${spec.prDisplayName} 测试版"
            ManagerInstallStatus.SIGNATURE_MISMATCH -> "请核对 $name 签名"
            ManagerInstallStatus.QUERY_RESTRICTED -> "无法确认 $name 安装状态"
            else -> "请核对 $name 版本"
        }
        val body = when (inspection.status) {
            ManagerInstallStatus.MISSING -> if (spec.updateSpec?.enabled == true) {
                "您的设备尚未安装 $name。可点击下方按钮联网拉取官方最新正式版（含 SHA-256 与签名验真），安装完成后返回即可继续。"
            } else {
                "应用未提供 $name 内置安装包。请安装配套管理器后返回重新检查。"
            }
            ManagerInstallStatus.MATCHED -> inspection.cardSummary
            ManagerInstallStatus.QUERY_RESTRICTED -> "系统限制了安装列表查询。请确认 $name 已安装后继续。"
            ManagerInstallStatus.VERSION_OLDER, ManagerInstallStatus.VERSION_NEWER ->
                if (spec.updateSpec?.enabled == true) "检测到 ${inspection.installedDisplay}，可联网获取官方最新版或直接重新检查。"
                else "检测到 ${inspection.installedDisplay}。应用未提供内置安装包。"
            else -> "${inspection.cardSummary}。可联网拉取官方正式版或手动处理后重新检查。"
        }
        return ManagerGateCopy(
            badge = if (inspection.status == ManagerInstallStatus.MATCHED) "已就绪" else "安装前核对",
            title = title,
            body = body,
            primaryInstallLabel = "重新检查",
        )
    }
    val version = spec.builtinVersionName
    val code = spec.builtinVersionCode
    return when (inspection.status) {
        ManagerInstallStatus.MISSING -> ManagerGateCopy(
            badge = "未安装",
            title = "需要先安装 $name",
            body = "您的设备尚未安装 $name 管理器。请通过系统安装界面安装内置正式版 v$version，完成后返回本应用即可继续。",
            primaryInstallLabel = "安装内置 $name v$version",
        )
        ManagerInstallStatus.VERSION_OLDER -> ManagerGateCopy(
            badge = "版本偏低",
            title = "请升级 $name 版本",
            body = "检测到已安装 ${inspection.installedDisplay}，低于本应用内置配套的 v$version ($code)。请先升级管理器，安装完成后返回重新检查。",
            primaryInstallLabel = "升级至内置 $name v$version",
        )
        ManagerInstallStatus.VERSION_NEWER -> ManagerGateCopy(
            badge = if (inspection.signerTrusted == true) "高版本可用" else "版本较新",
            title = "已安装高版本 $name",
            body = if (inspection.signerTrusted == true) {
                "检测到已安装 ${inspection.installedDisplay}，高于内置配套的 v$version ($code)，官方签名已核验。本应用将直接调用该版本自带的配套组件以保持同源匹配。\n\n提醒：该高版本尚未在本版 DashRoot 逐一实测，若后续遇到异常，可手动卸载后再回来安装内置正式版。"
            } else {
                "检测到已安装 ${inspection.installedDisplay}，高于内置配套的 v$version ($code)，且系统未返回签名信息。您可以沿用当前版本继续；提醒：高版本及未核验签名版本尚未在本版逐一实测，若遇异常请先卸载后再安装内置正式版。"
            },
            primaryInstallLabel = "沿用高版本继续",
        )
        ManagerInstallStatus.SIGNATURE_MISMATCH -> ManagerGateCopy(
            badge = if (inspection.signerTrusted == false) "签名不同" else "签名未核验",
            title = if (inspection.signerTrusted == false) "$name 签名与内置版不一致" else "未能核验 $name 签名",
            body = if (inspection.signerTrusted == false) {
                "已安装的 ${inspection.installedDisplay} 签名与内置正式版不同(可能为第三方编译或测试签)，系统会阻止直接覆盖安装。如需换用内置版，请先卸载旧版后再点下方重新检查。"
            } else {
                "检测到已安装 ${inspection.installedDisplay}，但系统未返回签名信息，无法确认是否与内置正式版一致。您可以直接继续，或卸载后再安装内置正式版。"
            },
            primaryInstallLabel = "安装内置 $name v$version",
        )
        ManagerInstallStatus.PR_VARIANT -> ManagerGateCopy(
            badge = "PR 测试版",
            title = "检测到 ${spec.prDisplayName} 测试版",
            body = "当前检测到的是 ${inspection.installedDisplay}，属于测试分支包，未做本轮配套核验。请安装 $name 正式版，完成后返回重新检查。",
            primaryInstallLabel = "安装内置 $name v$version",
        )
        ManagerInstallStatus.QUERY_RESTRICTED -> ManagerGateCopy(
            badge = "查询受限",
            title = "无法确认 $name 安装状态",
            body = "系统限制了应用安装列表查询，无法自动确认设备是否已安装 $name v$version。如果您尚未安装，可直接安装内置版本；如已确认装好，可点下方按钮继续。",
            primaryInstallLabel = "安装内置 $name v$version",
        )
        ManagerInstallStatus.MATCHED -> ManagerGateCopy(
            badge = "已就绪",
            title = "$name v$version 已就绪",
            body = "已核对正式版本与签名均与内置配套版本一致，可以直接进入下一阶段。",
            primaryInstallLabel = "继续构建",
        )
    }
}

/**
 * 开始构建前的管理器安装与兼容性引导弹窗。
 *
 * - 区分未安装、低版本、高版本、签名不一致、PR 测试版与查询受限六种状态；
 * - 所有外部跳转（系统未知来源授权页、系统安装器）都由 ActivityResult 与 ON_RESUME 双重兜底回收，
 *   用户取消安装、拒绝权限或前后台切换后立刻恢复可交互状态，绝不卡死在加载态。
 */
@Composable
internal fun ManagerInstallGate(
    dark: Boolean,
    onProceed: () -> Unit,
    onDismiss: () -> Unit,
    spec: ManagerSpec = ManagerCatalog.default,
) {
    key(spec) { ManagerInstallGateContent(dark, onProceed, onDismiss, spec) }
}

@Composable
private fun ManagerInstallGateContent(
    dark: Boolean,
    onProceed: () -> Unit,
    onDismiss: () -> Unit,
    spec: ManagerSpec,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val palette = P

    var inspection by remember { mutableStateOf<ManagerInspection?>(null) }
    var phase by remember { mutableStateOf(InstallGatePhase.CHECKING) }
    var feedback by remember { mutableStateOf("") }
    var proceeded by remember { mutableStateOf(false) }
    var pendingCloudInstall by remember { mutableStateOf(false) }
    var cloudProgress by remember { mutableFloatStateOf(0f) }
    var cloudStage by remember { mutableStateOf("") }
    var verifiedCloudForInstalled by remember { mutableStateOf(false) }
    var verifiedCloudForLatest by remember { mutableStateOf<VerifiedManagerBundle?>(null) }
    val cloudState by ManagerUpdateRepository.observe(spec.kind).collectAsState()

    fun finishProceed() {
        if (proceeded) return
        proceeded = true
        onProceed()
    }

    fun refreshStatus(fromInstallerReturn: Boolean, explicitRecheck: Boolean) {
        if (phase == InstallGatePhase.PREPARING_APK || phase == InstallGatePhase.DOWNLOADING_CLOUD || phase == InstallGatePhase.CHECKING) return
        val previous = inspection
        phase = InstallGatePhase.CHECKING
        scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { inspectManager(context, spec) }
                inspection = latest
                if (spec.updateSpec != null) {
                    ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = false)
                }
                val installedCode = latest.installedVersionCode
                verifiedCloudForInstalled = withContext(Dispatchers.IO) {
                    installedCode != null && latest.signerTrusted == true &&
                        ManagerUpdateRepository.findVerifiedBundle(context, spec.kind, expectedVersionCode = installedCode) != null
                }
                val remoteCode = ManagerUpdateRepository.observe(spec.kind).value.latestRelease?.versionCode
                verifiedCloudForLatest = withContext(Dispatchers.IO) {
                    remoteCode?.let { ManagerUpdateRepository.findVerifiedBundle(context, spec.kind, expectedVersionCode = it) }
                }
                when {
                    latest.status == ManagerInstallStatus.MATCHED -> {
                        feedback = ""
                        if (fromInstallerReturn || explicitRecheck) {
                            finishProceed()
                        }
                    }
                    fromInstallerReturn -> {
                        feedback = when {
                            latest.status == ManagerInstallStatus.MISSING ->
                                "未完成安装或已取消，目前仍未检测到 ${spec.displayName}，您可以重新发起安装。"
                            previous != null && latest == previous ->
                                "管理器版本未发生变化，可能取消了系统安装或被系统拦截；可重试或查看上方说明。"
                            latest.status == ManagerInstallStatus.VERSION_NEWER && verifiedCloudForInstalled ->
                                "已安装验真云端新版「${latest.installedDisplay}」，点击下方即可继续构建。"
                            else ->
                                "检测到当前状态已更新为「${latest.installedDisplay}」，请核对后继续。"
                        }
                    }
                    explicitRecheck -> {
                        feedback = if (!spec.hasCompleteBuiltinApk) managerGateCopy(latest).body else when (latest.status) {
                            ManagerInstallStatus.MISSING -> "仍未检测到 ${spec.displayName} 管理器，请完成安装后再检查。"
                            ManagerInstallStatus.QUERY_RESTRICTED -> "系统仍限制应用列表查询，无法自动确认是否已安装。"
                            ManagerInstallStatus.VERSION_OLDER -> "当前仍为 ${latest.installedDisplay}，建议升级至新版或内置 v${spec.builtinVersionName}。"
                            ManagerInstallStatus.VERSION_NEWER ->
                                if (verifiedCloudForInstalled) "当前检测到 ${latest.installedDisplay}(已匹配本地验真同源包)，可直接继续。"
                                else "当前检测到 ${latest.installedDisplay}(高于内置版本)，可直接沿用当前版本继续。"
                            ManagerInstallStatus.SIGNATURE_MISMATCH ->
                                if (latest.signerTrusted == false) "当前已装版本签名仍与内置版不一致；如需换用正式版，请先卸载旧版。"
                                else "系统仍未返回当前版本的签名信息；您可以直接继续，或卸载后安装正式版。"
                            ManagerInstallStatus.PR_VARIANT -> "当前仅检测到 ${latest.installedDisplay}，建议安装正式版 ${spec.displayName}。"
                            ManagerInstallStatus.MATCHED -> ""
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = "重新检查状态失败，请稍后重试。"
            } finally {
                phase = InstallGatePhase.IDLE
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            val initial = withContext(Dispatchers.IO) { inspectManager(context, spec) }
            inspection = initial
            if (spec.updateSpec != null) {
                ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = false)
            }
            val installedCode = initial.installedVersionCode
            verifiedCloudForInstalled = withContext(Dispatchers.IO) {
                installedCode != null && initial.signerTrusted == true &&
                    ManagerUpdateRepository.findVerifiedBundle(context, spec.kind, expectedVersionCode = installedCode) != null
            }
            val remoteCode = ManagerUpdateRepository.observe(spec.kind).value.latestRelease?.versionCode
            verifiedCloudForLatest = withContext(Dispatchers.IO) {
                remoteCode?.let { ManagerUpdateRepository.findVerifiedBundle(context, spec.kind, expectedVersionCode = it) }
            }
            if (initial.status == ManagerInstallStatus.MATCHED) {
                finishProceed()
            }
        } finally {
            phase = InstallGatePhase.IDLE
        }
    }

    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (phase == InstallGatePhase.AWAITING_INSTALLER || phase == InstallGatePhase.PREPARING_APK || phase == InstallGatePhase.DOWNLOADING_CLOUD) {
            phase = InstallGatePhase.IDLE
        }
        refreshStatus(fromInstallerReturn = true, explicitRecheck = false)
    }

    fun prepareAndLaunchInstaller() {
        if (phase == InstallGatePhase.PREPARING_APK || phase == InstallGatePhase.DOWNLOADING_CLOUD) return
        phase = InstallGatePhase.PREPARING_APK
        feedback = ""
        scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { inspectManager(context, spec) }
                inspection = latest
                if (latest.status == ManagerInstallStatus.MATCHED) {
                    phase = InstallGatePhase.IDLE
                    finishProceed()
                    return@launch
                }
                val intent = withContext(Dispatchers.IO) { managerInstallerIntent(context, spec) }
                phase = InstallGatePhase.AWAITING_INSTALLER
                installer.launch(intent)
            } catch (cancelled: CancellationException) {
                phase = InstallGatePhase.IDLE
                throw cancelled
            } catch (error: Exception) {
                phase = InstallGatePhase.IDLE
                feedback = error.message ?: "无法打开系统安装界面，请稍后重试。"
            }
        }
    }

    fun downloadAndLaunchCloudInstaller() {
        if (phase == InstallGatePhase.PREPARING_APK || phase == InstallGatePhase.DOWNLOADING_CLOUD) return
        phase = InstallGatePhase.DOWNLOADING_CLOUD
        cloudProgress = 0.04f
        cloudStage = "正在连接官方发布源并校验摘要…"
        feedback = ""
        scope.launch {
            try {
                val kmi = withContext(Dispatchers.IO) { detectDeviceKmiQuick() }
                val downloaded = ManagerUpdateRepository.downloadVerifiedBundle(
                    context = context.applicationContext,
                    kind = spec.kind,
                    targetKmi = kmi,
                ) { fraction, assetName ->
                    cloudProgress = fraction.coerceIn(0.04f, 1f)
                    val pct = (cloudProgress * 100f).toInt()
                    cloudStage = "正在下载并校验 $assetName ($pct%)"
                }
                val bundle = downloaded.getOrThrow()
                verifiedCloudForLatest = bundle
                cloudProgress = 1f
                cloudStage = "SHA-256 与官方签名校验通过，正在唤起系统安装器…"
                val intent = withContext(Dispatchers.IO) { verifiedApkInstallerIntent(context, bundle.apkFile) }
                phase = InstallGatePhase.AWAITING_INSTALLER
                installer.launch(intent)
            } catch (cancelled: CancellationException) {
                phase = InstallGatePhase.IDLE
                throw cancelled
            } catch (error: Exception) {
                phase = InstallGatePhase.IDLE
                feedback = "云端新版下载或校验失败(${error.message ?: "网络异常"})，您可以重试或改用内置正式版。"
            }
        }
    }

    val sources = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (phase == InstallGatePhase.AWAITING_SOURCE) {
            phase = InstallGatePhase.IDLE
            if (context.packageManager.canRequestPackageInstalls()) {
                if (pendingCloudInstall) {
                    pendingCloudInstall = false
                    downloadAndLaunchCloudInstaller()
                } else {
                    prepareAndLaunchInstaller()
                }
            } else {
                pendingCloudInstall = false
                feedback = "未开启「允许安装未知应用」权限，请开启后再点击安装。"
            }
        }
    }

    fun startInstall() {
        if (phase != InstallGatePhase.IDLE || !spec.hasCompleteBuiltinApk) return
        if (Build.VERSION.SDK_INT < 31) {
            feedback = "内置 ${spec.displayName} v${spec.builtinVersionName} 需要 Android 12 及以上系统。"
            return
        }
        pendingCloudInstall = false
        feedback = ""
        if (!context.packageManager.canRequestPackageInstalls()) {
            try {
                phase = InstallGatePhase.AWAITING_SOURCE
                sources.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: RuntimeException) {
                phase = InstallGatePhase.IDLE
                feedback = "无法打开「安装未知应用」系统设置页，请手动到系统设置开启后重试。"
            }
        } else {
            prepareAndLaunchInstaller()
        }
    }

    fun startCloudInstall() {
        if (phase != InstallGatePhase.IDLE || spec.updateSpec == null) return
        if (Build.VERSION.SDK_INT < 31) {
            feedback = "云端新版 ${spec.displayName} 需要 Android 12 及以上系统。"
            return
        }
        pendingCloudInstall = true
        feedback = ""
        if (!context.packageManager.canRequestPackageInstalls()) {
            try {
                phase = InstallGatePhase.AWAITING_SOURCE
                sources.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: RuntimeException) {
                pendingCloudInstall = false
                phase = InstallGatePhase.IDLE
                feedback = "无法打开「安装未知应用」系统设置页，请手动到系统设置开启后重试。"
            }
        } else {
            pendingCloudInstall = false
            downloadAndLaunchCloudInstaller()
        }
    }

    // 关键兜底：当用户从系统安装器或设置页通过返回键、多任务切换或桌面切回 DashRoot 时，
    // 即使系统没有触发 ActivityResult 回调，也能立刻回收等待态并重新核验真实安装状态。
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            when (phase) {
                InstallGatePhase.AWAITING_INSTALLER -> {
                    scope.launch {
                        // 给同帧内的 ActivityResult 回调留一个极短窗口，避免重复刷新。
                        delay(160)
                        if (phase == InstallGatePhase.AWAITING_INSTALLER) {
                            phase = InstallGatePhase.IDLE
                            refreshStatus(fromInstallerReturn = true, explicitRecheck = false)
                        }
                    }
                }
                InstallGatePhase.AWAITING_SOURCE -> {
                    scope.launch {
                        delay(160)
                        if (phase == InstallGatePhase.AWAITING_SOURCE) {
                            phase = InstallGatePhase.IDLE
                            pendingCloudInstall = false
                            feedback = if (context.packageManager.canRequestPackageInstalls()) {
                                "已开启安装权限，请再次点击上方安装按钮。"
                            } else {
                                "尚未开启「允许安装未知应用」权限，请开启后重试。"
                            }
                        }
                    }
                }
                InstallGatePhase.IDLE -> {
                    // 静默同步：用户若手动切出去装好了或卸载了旧版，回来时弹窗状态立即反映最新结果。
                    if (inspection != null) {
                        refreshStatus(fromInstallerReturn = false, explicitRecheck = false)
                    }
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val current = inspection ?: ManagerInspection(ManagerInstallStatus.MISSING, spec = spec)
    val canDismiss = phase != InstallGatePhase.PREPARING_APK && phase != InstallGatePhase.DOWNLOADING_CLOUD
    val cloudRelease = cloudState.latestRelease
    val builtinCode = spec.builtinVersionCode
    val cloudNewerThanBuiltin = spec.updateSpec != null &&
        cloudRelease != null &&
        cloudState.verdict != UpgradeVerdict.UNVERIFIED_ASSET &&
        cloudState.verdict != UpgradeVerdict.VERSION_CONFLICT &&
        (builtinCode == null || cloudRelease.versionCode > builtinCode)
    val cloudAutoFailed = spec.updateSpec != null && cloudState.checkFailed && cloudRelease == null

    fun retryCloudCheck() {
        if (phase != InstallGatePhase.IDLE || spec.updateSpec == null) return
        feedback = ""
        scope.launch {
            ManagerUpdateRepository.checkLatest(context.applicationContext, spec.kind, force = true)
            val remoteCode = ManagerUpdateRepository.observe(spec.kind).value.latestRelease?.versionCode
            verifiedCloudForLatest = withContext(Dispatchers.IO) {
                remoteCode?.let { ManagerUpdateRepository.findVerifiedBundle(context, spec.kind, expectedVersionCode = it) }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = canDismiss,
            usePlatformDefaultWidth = false,
        ),
    ) {
        ManagerInstallGateCard(
            dark = dark,
            inspection = inspection,
            current = current,
            phase = phase,
            feedback = feedback,
            androidSupported = Build.VERSION.SDK_INT >= 31,
            onInstall = ::startInstall,
            onRecheck = { refreshStatus(fromInstallerReturn = false, explicitRecheck = true) },
            onProceed = ::finishProceed,
            onDismiss = onDismiss,
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .dialogEnter(),
            cloudSupported = spec.updateSpec != null,
            cloudRelease = cloudRelease,
            cloudChecking = cloudState.checking,
            cloudUpdateAvailable = cloudNewerThanBuiltin,
            cloudAutoFailed = cloudAutoFailed,
            cloudVerifiedInstalled = verifiedCloudForInstalled,
            cloudCachedReady = verifiedCloudForLatest != null,
            cloudDownloadProgress = cloudProgress,
            cloudDownloadStage = cloudStage,
            onInstallCloud = ::startCloudInstall,
            onRetryCloud = ::retryCloudCheck,
        )
    }
}

@Composable
internal fun ManagerInstallGateCard(
    dark: Boolean,
    inspection: ManagerInspection?,
    current: ManagerInspection,
    phase: InstallGatePhase,
    feedback: String,
    androidSupported: Boolean,
    onInstall: () -> Unit,
    onRecheck: () -> Unit,
    onProceed: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    cloudSupported: Boolean = current.spec.updateSpec != null,
    cloudRelease: ManagerRelease? = null,
    cloudChecking: Boolean = false,
    cloudUpdateAvailable: Boolean = false,
    cloudAutoFailed: Boolean = false,
    cloudVerifiedInstalled: Boolean = false,
    cloudCachedReady: Boolean = false,
    cloudDownloadProgress: Float = 0f,
    cloudDownloadStage: String = "",
    onInstallCloud: () -> Unit = {},
    onRetryCloud: () -> Unit = {},
) {
    val palette = P
    val spec = current.spec
    val copy = remember(current) { managerGateCopy(current) }
    val preparing = phase == InstallGatePhase.PREPARING_APK
    val downloadingCloud = phase == InstallGatePhase.DOWNLOADING_CLOUD
    val checking = phase == InstallGatePhase.CHECKING
    val awaitingExternal = phase == InstallGatePhase.AWAITING_INSTALLER || phase == InstallGatePhase.AWAITING_SOURCE
    val actionsEnabled = phase == InstallGatePhase.IDLE
    val canDismiss = !preparing && !downloadingCloud
    val showPairedInstallRow = cloudSupported && current.canDirectInstallBuiltin &&
        current.status in setOf(
            ManagerInstallStatus.MISSING,
            ManagerInstallStatus.VERSION_OLDER,
            ManagerInstallStatus.PR_VARIANT,
            ManagerInstallStatus.QUERY_RESTRICTED,
        )

    Surface(
        modifier = modifier
            .widthIn(max = 432.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line),
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            // 顶部：KernelSU 品牌图标 + 标题 + 状态徽章
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                ManagerEmblemTile(
                    kind = spec.kind,
                    size = 44.dp,
                    modifier = Modifier.border(1.dp, palette.line, RoundedCornerShape(14.dp)),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = copy.title,
                        color = palette.ink,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (current.status == ManagerInstallStatus.MATCHED) palette.ink else palette.soft)
                                .padding(horizontal = 9.dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = if (checking && inspection == null) "正在检测" else copy.badge,
                                color = if (current.status == ManagerInstallStatus.MATCHED) palette.inverse else palette.ink,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "安装前核对",
                            color = palette.sub,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 紧凑规格对照卡：一眼看清“本机现状” vs “内置配套版本”
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.soft)
                    .border(1.dp, palette.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 15.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GateMetaRow("当前检测", if (inspection == null) "正在读取…" else current.installedDisplay)
                HorizontalDivider(color = palette.line)
                GateMetaRow(
                    "内置配套",
                    if (spec.hasCompleteBuiltinApk) "${spec.displayName} v${spec.builtinVersionName} (${spec.builtinVersionCode})"
                    else "仅云端联网获取",
                )
                if (cloudSupported && current.status in setOf(
                        ManagerInstallStatus.MISSING,
                        ManagerInstallStatus.VERSION_OLDER,
                        ManagerInstallStatus.PR_VARIANT,
                        ManagerInstallStatus.QUERY_RESTRICTED,
                    )
                ) {
                    HorizontalDivider(color = palette.line)
                    GateMetaRow(
                        "云端最新",
                        when {
                            cloudRelease != null && cloudUpdateAvailable -> "v${cloudRelease.versionName} (${cloudRelease.versionCode}) · 有新版"
                            cloudRelease != null -> "v${cloudRelease.versionName} · 已是最新"
                            cloudChecking -> "正在查询…"
                            cloudAutoFailed -> "自动获取失败"
                            else -> "待检查"
                        },
                    )
                }
                if (current.status == ManagerInstallStatus.VERSION_NEWER) {
                    HorizontalDivider(color = palette.line)
                    GateMetaRow(
                        "签名核验",
                        if (current.signerTrusted == true) "官方签名已核验" else "系统未提供签名",
                    )
                    HorizontalDivider(color = palette.line)
                    GateMetaRow(
                        "修补策略",
                        if (cloudVerifiedInstalled) "云端同源包已验真就绪" else "直接调用已装版本配套组件",
                    )
                }
                if (current.status == ManagerInstallStatus.SIGNATURE_MISMATCH) {
                    HorizontalDivider(color = palette.line)
                    GateMetaRow("签名校验", when {
                        current.signerTrusted != false -> "系统未提供签名"
                        spec.hasCompleteBuiltinApk -> "与内置正式版不一致"
                        else -> "与预期签名不一致"
                    })
                }
            }

            Spacer(Modifier.height(14.dp))

            // 状态专属说明文案
            Text(
                text = copy.body,
                color = palette.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )

            // 云端下载与校验进度条（纯单色高对比，零彩色）
            LocalReveal(downloadingCloud) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.soft)
                        .border(1.dp, palette.line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val smooth by animateFloatAsState(
                        targetValue = cloudDownloadProgress.coerceIn(0f, 1f),
                        animationSpec = WizardMotion.PressSpring,
                        label = "gate-cloud-progress",
                    )
                    Text(
                        text = cloudDownloadStage.ifBlank { "正在下载并验真云端正式版…" },
                        color = palette.ink,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(palette.line),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(smooth)
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(palette.ink),
                        )
                    }
                }
            }

            // 运行期反馈条（取消安装、权限未开、系统限制或校验异常）
            LocalReveal(feedback.isNotBlank()) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.soft)
                            .border(1.dp, palette.line, RoundedCornerShape(14.dp))
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        AssetIcon(
                            if (dark) R.drawable.ic_info_dark else R.drawable.ic_info_light,
                            null,
                            Modifier.padding(top = 2.dp).size(15.dp),
                        )
                        Text(
                            text = feedback,
                            modifier = Modifier.weight(1f),
                            color = palette.ink,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }

            if (current.canDirectInstallBuiltin && !androidSupported) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "当前系统低于 Android 12，不支持直接唤起内置包安装。",
                    color = palette.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            Spacer(Modifier.height(18.dp))

            // 清晰的按钮视觉层级：高对比主按钮 → 浅灰次级操作 → 轻量取消
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                when (current.status) {
                    ManagerInstallStatus.MATCHED -> {
                        GateActionPill(
                            label = "继续构建",
                            style = GatePillStyle.Primary,
                            enabled = actionsEnabled,
                            busy = false,
                            onClick = onProceed,
                        )
                    }
                    ManagerInstallStatus.MISSING -> {
                        if (showPairedInstallRow) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                GateActionPill(
                                    label = when {
                                        preparing -> "准备中…"
                                        awaitingExternal -> "等待返回…"
                                        else -> "安装内置"
                                    },
                                    style = if (cloudUpdateAvailable) GatePillStyle.Tonal else GatePillStyle.Primary,
                                    enabled = actionsEnabled && androidSupported,
                                    busy = preparing,
                                    modifier = Modifier.weight(1f),
                                    onClick = onInstall,
                                )
                                GateActionPill(
                                    label = when {
                                        downloadingCloud -> "拉取中…"
                                        cloudChecking -> "检查中…"
                                        cloudAutoFailed -> "重新获取"
                                        cloudUpdateAvailable && cloudCachedReady -> "安装云端"
                                        else -> "拉取云端"
                                    },
                                    style = if (cloudUpdateAvailable) GatePillStyle.Primary else GatePillStyle.Tonal,
                                    enabled = actionsEnabled && !cloudChecking &&
                                        ((cloudUpdateAvailable && androidSupported) || cloudAutoFailed),
                                    busy = downloadingCloud || cloudChecking,
                                    modifier = Modifier.weight(1f),
                                    onClick = if (cloudAutoFailed) onRetryCloud else onInstallCloud,
                                )
                            }
                        } else if (current.canDirectInstallBuiltin) {
                            GateActionPill(
                                label = when {
                                    preparing -> "正在校验安装包…"
                                    awaitingExternal -> "正在等待系统界面返回…"
                                    else -> "安装内置"
                                },
                                style = GatePillStyle.Primary,
                                enabled = actionsEnabled && androidSupported,
                                busy = preparing || awaitingExternal,
                                onClick = onInstall,
                            )
                        } else if (cloudSupported) {
                            GateActionPill(
                                label = when {
                                    downloadingCloud -> "正在拉取并验真…"
                                    cloudChecking -> "正在查询官方最新…"
                                    cloudAutoFailed -> "重新获取官方最新"
                                    cloudRelease != null && cloudCachedReady -> "安装官方 v${cloudRelease.versionName}"
                                    cloudRelease != null -> "拉取官方 v${cloudRelease.versionName}"
                                    else -> "拉取官方最新版"
                                },
                                style = GatePillStyle.Primary,
                                enabled = actionsEnabled && !cloudChecking &&
                                    ((cloudRelease != null && androidSupported) || cloudAutoFailed),
                                busy = downloadingCloud || cloudChecking,
                                onClick = if (cloudAutoFailed) onRetryCloud else onInstallCloud,
                            )
                        }
                        GateActionPill(
                            label = if (checking) "正在重新检查…" else "我已安装，重新检查",
                            style = GatePillStyle.Tonal,
                            enabled = actionsEnabled,
                            busy = checking,
                            onClick = onRecheck,
                        )
                    }
                    ManagerInstallStatus.VERSION_OLDER, ManagerInstallStatus.PR_VARIANT -> {
                        if (showPairedInstallRow) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                GateActionPill(
                                    label = when {
                                        preparing -> "准备中…"
                                        awaitingExternal -> "等待返回…"
                                        current.status == ManagerInstallStatus.VERSION_OLDER -> "升级内置"
                                        else -> "安装内置"
                                    },
                                    style = if (cloudUpdateAvailable) GatePillStyle.Tonal else GatePillStyle.Primary,
                                    enabled = actionsEnabled && androidSupported,
                                    busy = preparing,
                                    modifier = Modifier.weight(1f),
                                    onClick = onInstall,
                                )
                                GateActionPill(
                                    label = when {
                                        downloadingCloud -> "拉取中…"
                                        cloudChecking -> "检查中…"
                                        cloudAutoFailed -> "重新获取"
                                        cloudUpdateAvailable && cloudCachedReady -> "安装云端"
                                        else -> "拉取云端"
                                    },
                                    style = if (cloudUpdateAvailable) GatePillStyle.Primary else GatePillStyle.Tonal,
                                    enabled = actionsEnabled && !cloudChecking &&
                                        ((cloudUpdateAvailable && androidSupported) || cloudAutoFailed),
                                    busy = downloadingCloud || cloudChecking,
                                    modifier = Modifier.weight(1f),
                                    onClick = if (cloudAutoFailed) onRetryCloud else onInstallCloud,
                                )
                            }
                        } else if (current.canDirectInstallBuiltin) {
                            GateActionPill(
                                label = when {
                                    preparing -> "正在校验安装包…"
                                    awaitingExternal -> "正在等待系统界面返回…"
                                    current.status == ManagerInstallStatus.VERSION_OLDER -> "升级内置"
                                    else -> "安装内置"
                                },
                                style = GatePillStyle.Primary,
                                enabled = actionsEnabled && androidSupported,
                                busy = preparing || awaitingExternal,
                                onClick = onInstall,
                            )
                        }
                        GateActionPill(
                            label = if (checking) "正在重新检查…" else "重新检查",
                            style = GatePillStyle.Tonal,
                            enabled = actionsEnabled,
                            busy = checking,
                            onClick = onRecheck,
                        )
                    }
                    ManagerInstallStatus.VERSION_NEWER -> {
                        GateActionPill(
                            label = "沿用高版本继续",
                            style = GatePillStyle.Primary,
                            enabled = actionsEnabled,
                            busy = false,
                            onClick = onProceed,
                        )
                        GateActionPill(
                            label = if (checking) "正在重新检查…" else "重新检查状态",
                            style = GatePillStyle.Tonal,
                            enabled = actionsEnabled,
                            busy = checking,
                            onClick = onRecheck,
                        )
                    }
                    ManagerInstallStatus.SIGNATURE_MISMATCH -> {
                        GateActionPill(
                            label = when {
                                checking -> "正在重新检查…"
                                current.signerTrusted == false -> "我已卸载，重新检查"
                                else -> "重新检查状态"
                            },
                            style = GatePillStyle.Primary,
                            enabled = actionsEnabled,
                            busy = checking,
                            onClick = onRecheck,
                        )
                        GateActionPill(
                            label = "仍使用当前版本继续",
                            style = GatePillStyle.Tonal,
                            enabled = actionsEnabled,
                            busy = false,
                            onClick = onProceed,
                        )
                    }
                    ManagerInstallStatus.QUERY_RESTRICTED -> {
                        if (showPairedInstallRow) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                GateActionPill(
                                    label = when {
                                        preparing -> "准备中…"
                                        awaitingExternal -> "等待返回…"
                                        else -> "安装内置"
                                    },
                                    style = if (cloudUpdateAvailable) GatePillStyle.Tonal else GatePillStyle.Primary,
                                    enabled = actionsEnabled && androidSupported,
                                    busy = preparing,
                                    modifier = Modifier.weight(1f),
                                    onClick = onInstall,
                                )
                                GateActionPill(
                                    label = when {
                                        downloadingCloud -> "拉取中…"
                                        cloudChecking -> "检查中…"
                                        cloudAutoFailed -> "重新获取"
                                        cloudUpdateAvailable && cloudCachedReady -> "安装云端"
                                        else -> "拉取云端"
                                    },
                                    style = if (cloudUpdateAvailable) GatePillStyle.Primary else GatePillStyle.Tonal,
                                    enabled = actionsEnabled && !cloudChecking &&
                                        ((cloudUpdateAvailable && androidSupported) || cloudAutoFailed),
                                    busy = downloadingCloud || cloudChecking,
                                    modifier = Modifier.weight(1f),
                                    onClick = if (cloudAutoFailed) onRetryCloud else onInstallCloud,
                                )
                            }
                        } else if (current.canDirectInstallBuiltin) {
                            GateActionPill(
                                label = when {
                                    preparing -> "正在校验安装包…"
                                    awaitingExternal -> "正在等待系统界面返回…"
                                    else -> "安装内置"
                                },
                                style = GatePillStyle.Primary,
                                enabled = actionsEnabled && androidSupported,
                                busy = preparing || awaitingExternal,
                                onClick = onInstall,
                            )
                        }
                        GateActionPill(
                            label = "确认已安装，直接继续",
                            style = GatePillStyle.Tonal,
                            enabled = actionsEnabled,
                            busy = false,
                            onClick = onProceed,
                        )
                    }
                }
                GateActionPill(
                    label = "取消",
                    style = GatePillStyle.Quiet,
                    enabled = canDismiss,
                    busy = false,
                    onClick = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun ManagerGatePreviewHost(dark: Boolean, content: @Composable () -> Unit) {
    val palette = if (dark) Dark else Light
    CompositionLocalProvider(LocalPalette provides palette) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(palette.bg)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "KernelSU 弹窗 · 未安装(浅色)", widthDp = 500, heightDp = 620, showBackground = true)
@Composable
internal fun ManagerGateMissingLightPreview() {
    val state = ManagerInspection(ManagerInstallStatus.MISSING)
    ManagerGatePreviewHost(dark = false) {
        ManagerInstallGateCard(
            dark = false,
            inspection = state,
            current = state,
            phase = InstallGatePhase.IDLE,
            feedback = "未完成安装或已取消，目前仍未检测到 KernelSU，您可以重新发起安装。",
            androidSupported = true,
            onInstall = {}, onRecheck = {}, onProceed = {}, onDismiss = {},
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "KernelSU 弹窗 · 版本偏低(深色)", widthDp = 500, heightDp = 600, showBackground = true)
@Composable
internal fun ManagerGateOlderDarkPreview() {
    val state = ManagerInspection(ManagerInstallStatus.VERSION_OLDER, BUILTIN_MANAGER_PACKAGE, "v1.0.5", 12080L, true)
    ManagerGatePreviewHost(dark = true) {
        ManagerInstallGateCard(
            dark = true,
            inspection = state,
            current = state,
            phase = InstallGatePhase.IDLE,
            feedback = "",
            androidSupported = true,
            onInstall = {}, onRecheck = {}, onProceed = {}, onDismiss = {},
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "KernelSU 弹窗 · 签名不一致(浅色)", widthDp = 500, heightDp = 600, showBackground = true)
@Composable
internal fun ManagerGateSignatureMismatchLightPreview() {
    val state = ManagerInspection(ManagerInstallStatus.SIGNATURE_MISMATCH, BUILTIN_MANAGER_PACKAGE, "v3.3.2", 32767L, false)
    ManagerGatePreviewHost(dark = false) {
        ManagerInstallGateCard(
            dark = false,
            inspection = state,
            current = state,
            phase = InstallGatePhase.IDLE,
            feedback = "",
            androidSupported = true,
            onInstall = {}, onRecheck = {}, onProceed = {}, onDismiss = {},
        )
    }
}

@Composable
private fun GateMetaRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = P.ink,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

private enum class GatePillStyle { Primary, Tonal, Quiet }

@Composable
private fun GateActionPill(
    label: String,
    style: GatePillStyle,
    enabled: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = P
    val haptics = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.97f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "gate-pill-scale",
    )
    val background = when (style) {
        GatePillStyle.Primary -> if (enabled || busy) palette.ink else palette.soft
        GatePillStyle.Tonal -> palette.soft
        GatePillStyle.Quiet -> palette.card
    }
    val textColor = when (style) {
        GatePillStyle.Primary -> if (enabled || busy) palette.inverse else palette.sub
        GatePillStyle.Tonal -> if (enabled) palette.ink else palette.sub
        GatePillStyle.Quiet -> palette.sub
    }
    val minHeight = when (style) {
        GatePillStyle.Primary -> 48.dp
        GatePillStyle.Tonal -> 46.dp
        GatePillStyle.Quiet -> 44.dp
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = when {
                    !enabled && !busy -> 0.55f
                    pressed && enabled -> 0.84f
                    else -> 1f
                }
            }
            .clip(CircleShape)
            .background(background)
            .then(if (style == GatePillStyle.Quiet) Modifier.border(1.dp, palette.line, CircleShape) else Modifier)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = textColor,
                strokeWidth = 1.8.dp,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = label,
            color = textColor,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = if (style == GatePillStyle.Quiet) FontWeight.Medium else FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
