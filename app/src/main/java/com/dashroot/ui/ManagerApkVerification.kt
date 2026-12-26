package com.dashroot.ui

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Sha256VerifyStatus { PENDING, VERIFIED, MISMATCH }
internal enum class ApkSource(val label: String) { CACHE("缓存 APK"), INSTALLED("已装 APK") }

internal data class ApkVerification(
    val status: Sha256VerifyStatus,
    val caption: String,
    val expected: String? = null,
    val actual: String? = null,
    val source: ApkSource? = null,
)

internal fun chooseApkSource(
    cloud: Boolean,
    cached: Boolean,
    upToDate: Boolean,
    installedCode: Long?,
    targetCode: Long?,
): ApkSource? = when {
    targetCode == null -> null
    cloud && cached -> ApkSource.CACHE
    installedCode == targetCode && (!cloud || upToDate) -> ApkSource.INSTALLED
    else -> null
}

internal fun compareManagerApk(
    expected: String?,
    actual: String?,
    source: ApkSource?,
    identityValid: Boolean,
    cloud: Boolean,
    unverifiedAsset: Boolean = false,
): ApkVerification {
    val reference = if (cloud) "上游" else "内置"
    val prefix = if (source == ApkSource.INSTALLED) "已装包" else "缓存包"
    fun result(status: Sha256VerifyStatus, caption: String) =
        ApkVerification(status, caption, expected, actual, source)
    return when {
        unverifiedAsset -> result(Sha256VerifyStatus.MISMATCH, "上游发布信息未通过核验")
        expected == null || actual == null || source == null -> result(Sha256VerifyStatus.PENDING,
            if (cloud) "官方签名与 SHA-256 待核验" else "内置基线 SHA-256 待核验")
        !expected.matches(Regex("[0-9a-fA-F]{64}")) || !expected.equals(actual, ignoreCase = true) ->
            result(Sha256VerifyStatus.MISMATCH, "${prefix}与${reference} SHA-256 不一致")
        !identityValid -> result(Sha256VerifyStatus.MISMATCH, "APK 身份或签名核验异常")
        else -> result(Sha256VerifyStatus.VERIFIED, "${prefix}与${reference} SHA-256 一致")
    }
}

/** 仅验证当前目标，不修改缓存收据，也不把诊断文件交给安装流程。 */
internal suspend fun verifyManagerApk(
    context: Context,
    spec: ManagerSpec,
    state: ManagerUpdateState,
    inspection: ManagerInspection?,
    upToDate: Boolean,
    cachedApk: File?,
): ApkVerification = withContext(Dispatchers.IO) {
    val cloud = spec.updateSpec?.enabled == true
    val release = state.latestRelease
    val target = if (cloud) release?.versionCode else spec.builtinVersionCode
    var expected = if (cloud) release?.apkAsset?.sha256Hex else spec.builtinApkSha256
    var actual: String? = null
    var source: ApkSource? = null
    try {
        if (cloud && state.checking) {
            return@withContext ApkVerification(Sha256VerifyStatus.PENDING, "正在获取发布信息…", expected)
        }
        if (cloud && state.verdict == UpgradeVerdict.UNVERIFIED_ASSET) {
            return@withContext compareManagerApk(expected, null, null, false, true, unverifiedAsset = true)
        }
        if (cloud && release == null && state.checkFailed) {
            return@withContext ApkVerification(Sha256VerifyStatus.PENDING, "暂时无法获取上游摘要")
        }
        val candidate = if (cloud && release != null) {
            cachedApk?.takeIf { it.isFile }
                ?: ManagerUpdateRepository.apkForInspection(context, spec, release).takeIf { it.isFile }
        } else null
        source = chooseApkSource(cloud, candidate != null, upToDate,
            inspection?.takeIf { it.installedPackage == spec.officialPackage }?.installedVersionCode, target)
        if (source == null || target == null || expected == null) {
            return@withContext compareManagerApk(expected, null, source, false, cloud)
        }
        val file = when (source) {
            ApkSource.CACHE -> requireNotNull(candidate)
            ApkSource.INSTALLED -> {
                val sourceDir = context.packageManager.getApplicationInfo(spec.officialPackage, 0).sourceDir
                File(requireNotNull(sourceDir))
            }
        }
        actual = sha256Of(file)
        val valid = if (cloud) {
            ApkIdentityVerifier.verify(context, file, spec, target) && file.length() == release?.apkAsset?.sizeBytes
        } else {
            expected = context.assets.open(requireNotNull(spec.builtinApkAsset)).use { sha256Of(it) }
            expected.equals(spec.builtinApkSha256, ignoreCase = true) && inspection?.signerTrusted == true
        }
        compareManagerApk(expected, actual, source, valid, cloud)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ApkVerification(Sha256VerifyStatus.MISMATCH, "APK 读取或核验异常", expected, actual, source)
    }
}
