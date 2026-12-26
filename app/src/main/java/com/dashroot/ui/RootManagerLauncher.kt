package com.dashroot.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class InstalledRootManager(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
    val launchIntent: Intent,
)

/**
 * 已知 Root 管理器精确包名目录（仅用于识别与拉起已安装应用，不与可构建 ManagerCatalog 混用）。
 * 所有包名均在 AndroidManifest.xml <queries> 中显式声明，无需申请 QUERY_ALL_PACKAGES。
 */
internal object RootManagerLauncherCatalog {
    val knownPackages: List<String> = listOf(
        "me.weishu.kernelsu",
        "me.weishu.kernelsu.pr",
        "com.sukisu.nova",
        "com.sukisu.nova.pr",
        "com.sukisu.ultra",
        "com.sukisu.ultra.pr",
        "com.resukisu.resukisu",
        "org.bakasu.bakasu",
        "me.yuki.fina",
        "com.kowx712.supermanager",
        "com.rifsxd.ksunext",
        "me.bmax.apatch",
        "com.topjohnwu.magisk",
    )

    internal enum class LaunchOutcome {
        NONE_FOUND,
        LAUNCHED_SINGLE,
        SHOW_PICKER,
    }

    /** 纯路由决策，便于 JVM 单测覆盖 0 / 1 / N 去重与可启动筛选。 */
    fun resolveAction(installedPackages: List<String>): Pair<LaunchOutcome, List<String>> {
        val unique = installedPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return when (unique.size) {
            0 -> LaunchOutcome.NONE_FOUND to emptyList()
            1 -> LaunchOutcome.LAUNCHED_SINGLE to unique
            else -> LaunchOutcome.SHOW_PICKER to unique
        }
    }

    /** 扫描设备上真实已安装且可启动的 Root 管理器，按真实包名解码图标（绝不以内置 APK 图标冒充）。 */
    suspend fun scanInstalled(context: Context): List<InstalledRootManager> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val found = LinkedHashMap<String, InstalledRootManager>()
        for (pkg in knownPackages) {
            if (found.containsKey(pkg)) continue
            val intent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
            val label = runCatching { pm.getApplicationLabel(appInfo).toString().trim() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: fallbackLabel(pkg)
            val icon = runCatching { renderManagerIcon(pm.getApplicationIcon(appInfo)) }.getOrNull()
            found[pkg] = InstalledRootManager(
                packageName = pkg,
                label = label,
                icon = icon,
                launchIntent = intent,
            )
        }
        found.values.toList()
    }

    fun launch(context: Context, manager: InstalledRootManager): Boolean = runCatching {
        context.startActivity(manager.launchIntent)
        true
    }.getOrDefault(false)

    private fun fallbackLabel(pkg: String): String = when (pkg) {
        "me.weishu.kernelsu" -> "KernelSU"
        "me.weishu.kernelsu.pr" -> "KernelSU PR"
        "com.sukisu.nova" -> "SukiSU Nova"
        "com.sukisu.nova.pr" -> "SukiSU Nova PR"
        "com.sukisu.ultra" -> "SukiSU Ultra"
        "com.sukisu.ultra.pr" -> "SukiSU Ultra PR"
        "com.resukisu.resukisu" -> "BakaSU"
        "org.bakasu.bakasu" -> "BakaSU"
        "me.yuki.fina" -> "FinaSU"
        "com.kowx712.supermanager" -> "SuperManager"
        "com.rifsxd.ksunext" -> "KernelSU Next"
        "me.bmax.apatch" -> "APatch"
        "com.topjohnwu.magisk" -> "Magisk"
        else -> pkg
    }
}
