package com.dashroot.ui

/** Exact package names from the respective upstream manager Gradle configurations. */
internal fun managerPackages(spec: ManagerSpec = ManagerCatalog.default): List<String> = spec.candidatePackages

internal fun managerPackages(manager: String): List<String> = when (manager) {
    "SukiSU" -> listOf("com.sukisu.ultra", "com.sukisu.ultra.pr")
    else -> ManagerCatalog.findById(manager)?.let { managerPackages(it) }.orEmpty()
}

/** Explicit exported upstream activities; the PR application ID differs from its class namespace. */
internal data class ManagerComponent(val packageName: String, val activityClass: String)

internal fun managerComponents(spec: ManagerSpec = ManagerCatalog.default): List<ManagerComponent> =
    managerPackages(spec).map { ManagerComponent(it, spec.activityClass) }

internal fun managerComponents(manager: String): List<ManagerComponent> = when (manager) {
    "SukiSU" -> managerPackages(manager).map { ManagerComponent(it, "com.sukisu.ultra.ui.MainActivity") }
    else -> ManagerCatalog.findById(manager)?.let { managerComponents(it) }.orEmpty()
}

/** A successful exit alone is not sufficient; the effective UID must be zero. */
internal fun isRootIdentity(exitCode: Int, stdout: String): Boolean =
    exitCode == 0 && stdout.trim() == "0"

/** 恢复时只保留"退出确认"，其余一律回到授权页：检测不重跑，授权也不当成已完成。 */
internal fun restoredAuthorizationDialog(saved: String): String =
    if (saved == "EXIT_CONFIRM") "EXIT_CONFIRM" else "AUTHORIZE"

/** Try the known package names in order; never launch a different manager after one succeeds. */
internal inline fun <T> launchFirstCandidate(candidates: List<T>, tryLaunch: (T) -> Boolean): Boolean {
    for (candidate in candidates) if (tryLaunch(candidate)) return true
    return false
}
