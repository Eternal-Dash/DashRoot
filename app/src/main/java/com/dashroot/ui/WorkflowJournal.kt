package com.dashroot.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A safe UI checkpoint, not evidence of Root, an image write, or device state. */
internal data class WorkflowCheckpoint(
    val flowName: String,
    val manager: String,
    val version: String,
    val step: Int,
    val awaitingAuthorization: Boolean = false,
    val runningSlot: String? = null,
    val backupAttemptId: String? = null,
    val stepKey: String? = null,
    val rootAttemptId: String? = null,
    val resignAttemptId: String? = null,
    val writeAttemptId: String? = null,
    val patchAttemptId: String? = null,
    val finalAttemptId: String? = null,
    val writeFinalAttemptId: String? = null,
    val singleStage: Boolean = false,
    val kpmDecision: String = KpmDecision.UNDECIDED.name,
    val kpmPatchAttemptId: String? = null,
    val kpmResignAttemptId: String? = null,
    val kpmModuleAttemptId: String? = null,
)

internal data class WorkflowLogEntry(
    val timestamp: Long,
    val kind: String,
    val message: String,
    val flowName: String,
    val reasonCode: Int? = null,
    val reasonDescription: String? = null,
)

internal data class PendingRecovery(
    val checkpoint: WorkflowCheckpoint,
    val reasonCode: Int?,
    val reasonDescription: String?,
    val interrupted: Boolean = true,
    val restartedDevice: Boolean = false,
)

/**
 * Synchronous, atomic preferences commits happen only at user-visible checkpoints and events,
 * never once per animation frame. A process token distinguishes process death from rotation.
 * Android cannot write an event after SIGKILL; the next process records the uncertainty.
 */
internal class WorkflowJournal(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("workflow_journal", Context.MODE_PRIVATE)

    companion object {
        private val lock = Any()
        private val processToken = UUID.randomUUID().toString()
    }

    private fun bootCount(): Int = try {
        android.provider.Settings.Global.getInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    } catch (_: SecurityException) { -1 }

    private fun restartedSinceCheckpoint(): Boolean =
        bootCountAdvanced(preferences.getInt("checkpoint_boot_count", -1), bootCount())

    /** The entry screen can route to recovery without consuming or changing the checkpoint. */
    fun hasUnfinishedWorkflow(): Boolean = synchronized(lock) {
        preferences.contains("flow") &&
            (preferences.getBoolean("active", false) || preferences.getBoolean("recovery_pending", false))
    }

    /** For rotation pass false; for a fresh Activity pass true to find a still-running service session. */
    fun open(includeActiveInCurrentProcess: Boolean = true): PendingRecovery? = synchronized(lock) {
        when (recoveryDecision(preferences.getBoolean("active", false), preferences.getBoolean("recovery_pending", false),
            preferences.getString("process_token", null), processToken)) {
            RecoveryDecision.SHOW_PENDING -> return@synchronized pendingRecovery()
            RecoveryDecision.NONE -> {
                if (includeActiveInCurrentProcess && preferences.getBoolean("active", false) && preferences.getString("process_token", null) == processToken) {
                    return@synchronized checkpoint()?.let { PendingRecovery(it, null, null, interrupted = false) }
                }
                return@synchronized null
            }
            RecoveryDecision.REPORT_INTERRUPTED -> Unit
        }
        val checkpoint = checkpoint() ?: return@synchronized null
        val rebooted = restartedSinceCheckpoint()
        val reason = findPreviousExit()
        val entries = readJsonEntries()
        addEntry(entries, "INTERRUPTED", "上次流程未正常结束，已保留最近的检查点。", checkpoint.flowName, reason?.first, reason?.second)
        if (rebooted) addEntry(entries, "REBOOT_OBSERVED", "系统开机计数已增加，恢复时需重新核对设备状态和本应用授权。", checkpoint.flowName)
        val edit = preferences.edit().putBoolean("active", false).putBoolean("recovery_pending", true)
            .putString("entries", entries.toString())
        if (reason != null) edit.putInt("exit_reason", reason.first).putString("exit_description", reason.second)
        else edit.remove("exit_reason").remove("exit_description")
        edit.commit()
        PendingRecovery(checkpoint, reason?.first, reason?.second, restartedDevice = rebooted)
    }

    /** Save a stable page/step; on restored RUN pages the caller must wait for a user action. */
    fun saveCheckpoint(value: WorkflowCheckpoint, message: String? = null): Boolean = synchronized(lock) {
        val previous = checkpoint()
        if ((!preferences.getBoolean("active", false) && !preferences.getBoolean("recovery_pending", false)) ||
            preferences.getString("history_task_id", null) == null) {
            preferences.edit().putString("history_task_id", UUID.randomUUID().toString()).apply()
        }
        val entries = readJsonEntries()
        if (message != null && (previous != value || !preferences.getBoolean("active", false))) {
            addEntry(entries, "CHECKPOINT", message, value.flowName)
        }
        val wasCurrentProcess = preferences.getBoolean("active", false) && preferences.getString("process_token", null) == processToken
        val edit = preferences.edit().putString("flow", value.flowName).putString("manager", value.manager)
            .putString("version", value.version).putInt("step", value.step)
            .putBoolean("awaiting_authorization", value.awaitingAuthorization)
            .putString("running_slot_at_start", value.runningSlot)
            .putString("backup_attempt_id", value.backupAttemptId)
            .putString("step_key", value.stepKey)
            .putString("root_attempt_id", value.rootAttemptId)
            .putString("resign_attempt_id", value.resignAttemptId)
            .putString("write_attempt_id", value.writeAttemptId)
            .putString("patch_attempt_id", value.patchAttemptId)
            .putString("final_attempt_id", value.finalAttemptId)
            .putString("write_final_attempt_id", value.writeFinalAttemptId)
            .putBoolean("single_stage", value.singleStage)
            .putString("kpm_decision", value.kpmDecision)
            .putString("kpm_patch_attempt_id", value.kpmPatchAttemptId)
            .putString("kpm_resign_attempt_id", value.kpmResignAttemptId)
            .putString("kpm_module_attempt_id", value.kpmModuleAttemptId)
            .putInt("checkpoint_boot_count", bootCount())
            .putBoolean("active", true).putBoolean("recovery_pending", false)
            .putString("process_token", processToken).putInt("process_pid", Process.myPid())
            .putString("entries", entries.toString())
        if (!wasCurrentProcess) edit.putLong("session_started", System.currentTimeMillis())
        edit.commit()
    }

    /** Record an event while retaining the last checkpoint. */
    fun append(message: String, kind: String = "INFO"): Boolean = synchronized(lock) {
        val entries = readJsonEntries()
        addEntry(entries, kind, message, preferences.getString("flow", "") ?: "")
        preferences.edit().putString("entries", entries.toString()).commit()
    }

    /** Explicit completion or cancellation: a later process must not treat this as interruption. */
    fun finish(message: String): Boolean = synchronized(lock) {
        if (!preferences.getBoolean("active", false) && !preferences.getBoolean("recovery_pending", false)) return@synchronized true
        val entries = readJsonEntries()
        addEntry(entries, "FINISHED", message, preferences.getString("flow", "") ?: "")
        preferences.edit().putBoolean("active", false).putBoolean("recovery_pending", false)
            .putString("entries", entries.toString()).commit()
    }

    /** 只读当前检查点：不触发恢复、不改任何状态，用来跨阶段搬运任务标识。 */
    fun snapshot(): WorkflowCheckpoint? = synchronized(lock) { checkpoint() }

    fun entries(): List<WorkflowLogEntry> = synchronized(lock) {
        val entries = readJsonEntries()
        (0 until entries.length()).mapNotNull { i ->
            entries.optJSONObject(i)?.let { entry ->
                WorkflowLogEntry(entry.optLong("timestamp"), entry.optString("kind"), entry.optString("message"),
                    entry.optString("flow"), if (entry.has("reasonCode")) entry.optInt("reasonCode") else null,
                    if (entry.has("reasonDescription")) entry.optString("reasonDescription") else null)
            }
        }
    }

    private fun checkpoint(): WorkflowCheckpoint? {
        val flow = preferences.getString("flow", null) ?: return null
        return WorkflowCheckpoint(flow, supportedManager(preferences.getString("manager", "KernelSU") ?: "KernelSU"),
            preferences.getString("version", "未检测到") ?: "未检测到", preferences.getInt("step", 0),
            preferences.getBoolean("awaiting_authorization", false), preferences.getString("running_slot_at_start", null),
            preferences.getString("backup_attempt_id", null), preferences.getString("step_key", null),
            preferences.getString("root_attempt_id", null), preferences.getString("resign_attempt_id", null),
            preferences.getString("write_attempt_id", null), preferences.getString("patch_attempt_id", null),
            preferences.getString("final_attempt_id", null),
            preferences.getString("write_final_attempt_id", null),
            preferences.getBoolean("single_stage", false),
            preferences.getString("kpm_decision", KpmDecision.UNDECIDED.name) ?: KpmDecision.UNDECIDED.name,
            preferences.getString("kpm_patch_attempt_id", null),
            preferences.getString("kpm_resign_attempt_id", null),
            preferences.getString("kpm_module_attempt_id", null))
    }

    private fun pendingRecovery(): PendingRecovery? = checkpoint()?.let {
        PendingRecovery(it, if (preferences.contains("exit_reason")) preferences.getInt("exit_reason", 0) else null,
            preferences.getString("exit_description", null), restartedDevice = restartedSinceCheckpoint())
    }

    private fun readJsonEntries(): JSONArray = try { JSONArray(preferences.getString("entries", "[]")) } catch (_: Exception) { JSONArray() }

    private fun addEntry(entries: JSONArray, kind: String, message: String, flow: String, reason: Int? = null, description: String? = null) {
        val entry = JSONObject().put("timestamp", System.currentTimeMillis()).put("kind", kind).put("message", message).put("flow", flow)
        if (reason != null) entry.put("reasonCode", reason)
        if (description != null) entry.put("reasonDescription", description.take(500))
        // 同一个事件同时进 Log/steps.jsonl：所有步骤的日志都落在 TempFiles/Log 一个目录里。
        LogStore.append(preferences.getString("history_task_id", null),
            WorkflowLogEntry(entry.optLong("timestamp"), kind, message, flow, reason, description))
        try {
            TaskHistory.get(app).append(preferences.getString("history_task_id", null) ?: "legacy", entry)
        } catch (_: android.database.SQLException) {
            entries.put(JSONObject().put("timestamp", System.currentTimeMillis()).put("kind", "HISTORY_WARNING")
                .put("message", "完整任务记录未能写入，最近事件仍保存在检查点日志中。").put("flow", flow))
        }
        entries.put(entry)
        repeat(journalOverflowCount(entries.length())) { entries.remove(0) }
    }

    /** Exit information is best-effort and can be absent; its raw code is preserved if available. */
    private fun findPreviousExit(): Pair<Int, String?>? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            val manager = app.getSystemService(ActivityManager::class.java) ?: return null
            val start = preferences.getLong("session_started", 0L)
            val pid = preferences.getInt("process_pid", 0)
            manager.getHistoricalProcessExitReasons(app.packageName, pid, 5)
                .firstOrNull { it.timestamp >= start }?.let { it.reason to it.description }
        } catch (_: RuntimeException) { null }
    }
}
