package com.dashroot.ui

import android.content.Context
import android.content.res.Resources
import android.graphics.Point
import android.os.Build
import android.system.Os
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private val immutablePropCache = ConcurrentHashMap<String, String>()

private fun readSystemProperty(name: String, cacheImmutable: Boolean = false): String? {
    if (cacheImmutable) {
        immutablePropCache[name]?.let { return it.ifEmpty { null } }
    }
    // 优先走零开销 SystemProperties 反射读取（<0.02ms，绝不 fork 子进程阻塞 UI 线程）
    val reflected = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getMethod("get", String::class.java, String::class.java)
        (method.invoke(null, name, "") as? String)?.trim()?.take(100)
    }.getOrNull()
    if (reflected != null) {
        if (cacheImmutable) immutablePropCache[name] = reflected
        return reflected.ifEmpty { null }
    }

    var process: Process? = null
    return try {
        process = ProcessBuilder("/system/bin/getprop", name).start()
        val value = if (!process.waitFor(2, TimeUnit.SECONDS)) null
        else if (process.exitValue() != 0) null
        else process.inputStream.bufferedReader().use { it.readText().trim().take(100) }.takeIf { it.isNotEmpty() }
        if (cacheImmutable) immutablePropCache[name] = value.orEmpty()
        value
    } catch (_: Exception) {
        null
    } finally {
        process?.destroy()
    }
}

/**
 * 移植 ROM 设备确认持久化标识：
 * 当用户在主页或兼容提示中明确确认「本机确为拯救者 Y700 第四代」后，
 * 绑定当前设备硬件特征指纹持久记录该标识，让欢迎引导、主页、创生构建全阶段、续态构建与恢复检查点
 * 全链路统一按「已确认 Y700 四代」放行，不再重复阻断或弹出异常「任务已暂停」。
 */
internal object PortedTargetApprovalStore {
    private const val PREFS = "dashroot_ported_target_approval"
    private const val KEY_FINGERPRINT = "approved_device_key"

    internal fun buildApprovalKey(
        model: String?,
        device: String?,
        board: String?,
        screenWidthPx: Int?,
        screenHeightPx: Int?,
    ): String {
        val shortSide = if (screenWidthPx != null && screenHeightPx != null) minOf(screenWidthPx, screenHeightPx) else 0
        val longSide = if (screenWidthPx != null && screenHeightPx != null) maxOf(screenWidthPx, screenHeightPx) else 0
        return listOf(
            model?.trim().orEmpty(),
            device?.trim().orEmpty(),
            board?.trim().orEmpty(),
            "${shortSide}x${longSide}",
        ).joinToString("|")
    }

    fun approve(context: Context) {
        val screen = readScreenSize(context)
        val key = buildApprovalKey(Build.MODEL, Build.DEVICE, Build.BOARD, screen?.x, screen?.y)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FINGERPRINT, key)
            .commit()
    }

    fun isApproved(context: Context?, fields: DeviceBuildFields): Boolean {
        if (context == null) return false
        val saved = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_FINGERPRINT, null)
        }.getOrNull() ?: return false
        if (saved.isBlank()) return false
        val current = buildApprovalKey(
            fields.model,
            fields.device,
            fields.board,
            fields.screenWidthPx,
            fields.screenHeightPx,
        )
        return saved == current
    }
}

@Suppress("DEPRECATION")
private fun readScreenSize(context: Context?): Point? {
    val size = runCatching {
        context?.getSystemService(WindowManager::class.java)?.let { manager ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = manager.maximumWindowMetrics.bounds
                Point(bounds.width(), bounds.height())
            } else {
                Point().also { manager.defaultDisplay.getRealSize(it) }
            }
        }
    }.getOrNull()
    if (size != null && size.x > 0 && size.y > 0) return size
    return runCatching {
        val metrics = Resources.getSystem().displayMetrics
        Point(metrics.widthPixels, metrics.heightPixels)
    }.getOrNull()
}

internal fun readDeviceFacts(): DetectedDevice = readDeviceFacts(null)

/** Does not query Root, call an external command, or access device partitions unless model/device need vendor fallback. */
internal fun readDeviceFacts(context: Context?): DetectedDevice {
    val screen = readScreenSize(context)
    val model = Build.MODEL
    val device = Build.DEVICE
    val board = Build.BOARD
    val fastTarget = listOfNotNull(model, device, board).any { it.contains("tb322fc", ignoreCase = true) }
    val vendorDevice = if (fastTarget) null else readSystemProperty("ro.product.vendor.device", cacheImmutable = true)
    val vendorModel = if (fastTarget) null else readSystemProperty("ro.product.vendor.model", cacheImmutable = true)
    val kernelRelease = runCatching { Os.uname()?.release }.getOrNull()
    val hasRe98260Profile = context?.let {
        SessionProfileCatalog.hasRe98260ProfileForKernel(it, kernelRelease)
    }
    val fields = DeviceBuildFields(
        manufacturer = Build.MANUFACTURER,
        model = model,
        display = Build.DISPLAY,
        incremental = Build.VERSION.INCREMENTAL,
        fingerprint = Build.FINGERPRINT,
        androidRelease = Build.VERSION.RELEASE,
        kernelRelease = kernelRelease,
        device = device,
        board = board,
        vendorDevice = vendorDevice,
        vendorModel = vendorModel,
        securityPatch = Build.VERSION.SECURITY_PATCH,
        screenWidthPx = screen?.x,
        screenHeightPx = screen?.y,
        hasRe98260Profile = hasRe98260Profile,
    )
    val detected = detectDevice(fields)
    return if (!detected.matchesPlannedRange && !detected.unmatchedPortedRom && PortedTargetApprovalStore.isApproved(context, fields)) {
        detected.copy(
            name = "拯救者 Y700 四代",
            support = DeviceSupport.IN_PLANNED_RANGE,
            suspectedPortedTarget = false,
            confirmedPortedTarget = true,
        )
    } else {
        detected
    }
}

/** No su and no boot-control mutation: read the properties describing this boot only. */
internal suspend fun readRunningSlot(): RunningSlot = withContext(Dispatchers.IO) {
    detectRunningSlot(readSystemProperty("ro.boot.slot_suffix"), readSystemProperty("ro.boot.slot"))
}
