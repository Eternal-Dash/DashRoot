package com.dashroot.ui

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * 两个阶段之间只有一件事需要记住：第一阶段镜像已经写完，但设备还没重启。
 *
 * 重启之后应用一打开就应该直接落在第二阶段，而不是让用户从主页再点一遍。
 * 判定用开机计数（Settings.Global.BOOT_COUNT）：只有计数确实越过了标记值，
 * 才认定"用户真的重启过"；仅凭标记存在会误判成"已完成"，所以两个条件都要。
 */
internal object StageProgress {

    private const val PREFS = "stage_progress"

    /** 纯逻辑，便于单测：标记存在 + 开机计数前进才算到期。 */
    fun stageTwoDue(marked: Boolean, markedBootCount: Int, currentBootCount: Int): Boolean =
        marked && markedBootCount >= 0 && currentBootCount >= 0 && currentBootCount > markedBootCount

    fun markStageOneBuilt(
        context: Context,
        slot: BootSlot,
        manager: String,
    ) {
        val bootCount = bootCount(context)
        val normalizedManager = supportedManager(manager)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("stage1_done", true)
            .putInt("stage1_boot_count", bootCount)
            .putLong("stage1_at", System.currentTimeMillis())
            .putString("stage1_slot", slot.label)
            .putString("stage1_manager", normalizedManager)
            .commit()
        writeReport(context, slot, bootCount, normalizedManager)
    }

    fun stageOneSlot(context: Context): BootSlot? =
        BootSlot.parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stage1_slot", null))

    fun stageOneManager(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stage1_manager", null)

    fun stageTwoDue(context: Context): Boolean {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return stageTwoDue(
            preferences.getBoolean("stage1_done", false),
            preferences.getInt("stage1_boot_count", -1),
            bootCount(context),
        )
    }

    fun markStageTwoBuilt(
        context: Context,
        singleStage: Boolean = false,
        slot: BootSlot? = null,
        manager: String,
    ): Boolean {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("stage1_done", false)
            .putBoolean("stage2_done", true)
            .putInt("stage2_boot_count", bootCount(context))
            .putLong("stage2_at", System.currentTimeMillis())
            .putBoolean("stage2_single_stage", singleStage)
            .putString("stage2_manager", supportedManager(manager))
        if (slot != null) edit.putString("stage2_slot", slot.label) else edit.remove("stage2_slot")
        return edit.commit()
    }

    fun isStageTwoSingleStage(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("stage2_single_stage", false)

    fun stageTwoSlot(context: Context): BootSlot? =
        BootSlot.parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stage2_slot", null))

    fun stageTwoManager(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stage2_manager", null)

    fun stageTwoComplete(context: Context): Boolean {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return stageTwoDue(
            preferences.getBoolean("stage2_done", false),
            preferences.getInt("stage2_boot_count", -1),
            bootCount(context),
        )
    }

    fun consumeStageTwo(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("stage2_done", false)
            .putBoolean("stage2_single_stage", false)
            .remove("stage2_slot")
            .remove("stage2_manager")
            .commit()
    }

    /** 显式重置或开启全新任务时清空残留的跨重启阶段标记，避免旧任务劫持启动路由。 */
    fun clearAll(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("stage1_done", false)
            .putBoolean("stage2_done", false)
            .putBoolean("stage2_single_stage", false)
            .remove("stage1_manager")
            .remove("stage2_slot")
            .remove("stage2_manager")
            .commit()
    }

    fun stageTwoPending(context: Context): Boolean {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return preferences.getBoolean("stage2_done", false) && !stageTwoComplete(context)
    }

    /** 第一阶段写完了、但还没重启：下次打开应用应当回到重启页，而不是主页。 */
    fun stageOnePending(context: Context): Boolean {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val marked = preferences.getBoolean("stage1_done", false)
        return marked && !stageTwoDue(context)
    }

    /** 已经把用户送进第二阶段：消耗标记，之后按正常检查点恢复。 */
    fun consumeStageOne(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("stage1_done", false)
            .apply()
    }

    /** 真正重启；没有可用的 su、命令被拒绝或超时都返回 false，由界面提示用户手动重启。 */
    fun reboot(): Boolean = try {
        val process = ProcessBuilder("su", "-c", "svc power reboot || reboot").redirectErrorStream(true).start()
        // 只看退出码：命令被系统拒掉时不能还报"已发出重启"。
        val finished = process.waitFor(8, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            false
        } else process.exitValue() == 0
    } catch (_: Exception) {
        false
    }

    private fun writeReport(context: Context, slot: BootSlot, bootCount: Int, manager: String) {
        runCatching {
            val dir = File(WorkspacePaths.root(), "报告")
            if (!dir.isDirectory && !dir.mkdirs()) return@runCatching
            val report = JSONObject()
                .put("format", "dashroot-stage1-done-v1")
                .put("created_at_ms", System.currentTimeMillis())
                .put("slot", slot.label)
                .put("boot_count", bootCount)
                .put("manager", manager)
            val target = File(dir, "stage1-done.json")
            val tmp = File(dir, ".stage1-done.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(report.toString(2).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun bootCount(context: Context): Int = try {
        android.provider.Settings.Global.getInt(
            context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
    } catch (_: RuntimeException) {
        -1
    }
}
