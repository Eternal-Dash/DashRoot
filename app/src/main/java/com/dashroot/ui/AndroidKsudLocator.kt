package com.dashroot.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

internal object AndroidKsudLocator {
    fun locate(
        context: Context,
        spec: ManagerSpec = ManagerCatalog.default,
        policy: KsudPolicy = KsudPolicy.BUNDLED_ONLY,
        probe: KsudProbe? = null,
        allowPrAndCustomSigner: Boolean = false,
    ): KsudResolution {
        val bundledDir = File(context.applicationInfo.nativeLibraryDir)
        val diagnostics = mutableListOf<String>()
        if (policy == KsudPolicy.INSTALLED_THEN_BUNDLED || policy == KsudPolicy.INSTALLED_ONLY) {
            val packages = if (allowPrAndCustomSigner) spec.candidatePackages else listOf(spec.officialPackage)
            for (pkg in packages) {
                val snapshot = try {
                    installedSnapshot(context, pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                    diagnostics += "Package $pkg is missing or hidden by package visibility"
                    null
                } catch (failure: Exception) {
                    diagnostics += "Could not query package $pkg (${failure.javaClass.simpleName})"
                    null
                } ?: continue
                val res = KsudLocator.locate(
                    KsudRequest(
                        spec = spec,
                        policy = KsudPolicy.INSTALLED_ONLY,
                        bundledDir = bundledDir,
                        installedSnapshot = snapshot,
                        allowPrAndCustomSigner = allowPrAndCustomSigner,
                    ),
                    probe,
                )
                when (res) {
                    is KsudResolution.Found -> {
                        return if (diagnostics.isEmpty()) res else res.copy(diagnostics = diagnostics + res.diagnostics)
                    }
                    is KsudResolution.NotFound -> diagnostics += res.reasons
                }
            }
            if (policy == KsudPolicy.INSTALLED_ONLY) {
                return KsudResolution.NotFound(diagnostics.ifEmpty { listOf("No installed package found for ${spec.officialPackage}") })
            }
        }
        val resolution = KsudLocator.locate(
            KsudRequest(
                spec = spec,
                policy = KsudPolicy.BUNDLED_ONLY,
                bundledDir = bundledDir,
                allowPrAndCustomSigner = allowPrAndCustomSigner,
            ),
            probe,
        )
        if (diagnostics.isEmpty()) return resolution
        return when (resolution) {
            is KsudResolution.Found -> resolution.copy(diagnostics = diagnostics + resolution.diagnostics)
            is KsudResolution.NotFound -> resolution.copy(reasons = diagnostics + resolution.reasons)
        }
    }

    @Suppress("DEPRECATION")
    private fun installedSnapshot(context: Context, packageName: String): InstalledNativeDirSnapshot {
        val modern = Build.VERSION.SDK_INT >= 28
        val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageInfo(packageName, flags)
        val signers = if (modern) info.signingInfo?.apkContentsSigners else info.signatures
        val hashes = signers?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hexDigest() }
        val versionCode = if (modern) info.longVersionCode else info.versionCode.toLong()
        return InstalledNativeDirSnapshot(
            info.packageName,
            versionCode,
            hashes,
            info.applicationInfo?.nativeLibraryDir?.takeIf { it.isNotBlank() }?.let(::File),
        )
    }
}
