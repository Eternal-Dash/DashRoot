package com.dashroot.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

internal enum class OnboardingNetworkStatus(
    val statusBadge: String,
    val offlineHint: String?,
) {
    ONLINE("已连接", null),
    UNVALIDATED("已连接", "网络已连接但系统暂未验证连通性；如云端功能异常可检查 Wi-Fi。"),
    CAPTIVE_PORTAL("需要登录", "当前 Wi-Fi 需要门户认证，完成登录后方可使用方案更新与云端校验。"),
    OFFLINE("未连接", "未检测到可用网络：可继续进入，但方案更新、云端校验等联网功能将无法使用。"),
    UNKNOWN("待确认", "暂时无法确认网络状态，离线仍可继续进入。");

    val isConnected: Boolean
        get() = this == ONLINE || this == UNVALIDATED
}

internal data class NetworkCapabilitiesSnapshot(
    val hasActiveNetwork: Boolean,
    val hasInternet: Boolean = false,
    val isValidated: Boolean = false,
    val isCaptivePortal: Boolean = false,
    val queryFailed: Boolean = false,
)

internal object OnboardingNetworkChecker {

    /** 纯裁决逻辑，便于 JVM 单测覆盖全部 5 种状态。 */
    fun classify(snapshot: NetworkCapabilitiesSnapshot): OnboardingNetworkStatus = when {
        snapshot.queryFailed -> OnboardingNetworkStatus.UNKNOWN
        !snapshot.hasActiveNetwork || !snapshot.hasInternet -> OnboardingNetworkStatus.OFFLINE
        snapshot.isCaptivePortal -> OnboardingNetworkStatus.CAPTIVE_PORTAL
        snapshot.isValidated -> OnboardingNetworkStatus.ONLINE
        else -> OnboardingNetworkStatus.UNVALIDATED
    }

    fun readStatus(context: Context): OnboardingNetworkStatus {
        val cm = runCatching {
            context.applicationContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return OnboardingNetworkStatus.UNKNOWN
        return runCatching {
            val active = cm.activeNetwork
            val caps = if (active != null) cm.getNetworkCapabilities(active) else null
            classify(
                NetworkCapabilitiesSnapshot(
                    hasActiveNetwork = active != null && caps != null,
                    hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
                    isValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
                    isCaptivePortal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
                ),
            )
        }.getOrDefault(OnboardingNetworkStatus.UNKNOWN)
    }

    /** 优先打开系统网络面板（Android 10+），不支持时回退 Wi-Fi 设置。 */
    fun openWifiSettings(context: Context): Boolean {
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            }
            add(Intent(Settings.ACTION_WIFI_SETTINGS))
            add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }
}

/** 仅在引导第 3 页激活时监听系统默认网络变化，离开页面立即注销避免常驻回调。 */
@Composable
internal fun rememberOnboardingNetworkStatus(
    active: Boolean,
    refreshKey: Int = 0,
): OnboardingNetworkStatus {
    val context = LocalContext.current.applicationContext
    var status by remember(context, refreshKey) {
        mutableStateOf(OnboardingNetworkChecker.readStatus(context))
    }

    DisposableEffect(context, active, refreshKey) {
        if (!active) {
            onDispose { }
        } else {
            status = OnboardingNetworkChecker.readStatus(context)
            val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            if (cm == null) {
                onDispose { }
            } else {
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        status = OnboardingNetworkChecker.readStatus(context)
                    }
                    override fun onLost(network: Network) {
                        status = OnboardingNetworkChecker.readStatus(context)
                    }
                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        status = OnboardingNetworkChecker.readStatus(context)
                    }
                }
                val registered = runCatching {
                    cm.registerDefaultNetworkCallback(callback)
                    true
                }.getOrDefault(false)
                onDispose {
                    if (registered) {
                        runCatching { cm.unregisterNetworkCallback(callback) }
                    }
                }
            }
        }
    }

    return status
}
