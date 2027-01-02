package com.dashroot.ui

/**
 * KPatch-Next (KPM for LKM) 内置资产与决策状态定义。
 *
 * 资产采用方案 A：
 * - 可执行 ELF (`libmagiskboot.so` / `libkptools.so`) 放进 `jniLibs/arm64-v8a/`，借 `useLegacyPackaging = true`
 *   解包至 `nativeLibraryDir`，由普通 App 进程直接执行，零 W^X / SELinux 临时目录风险；
 * - 数据资产 (`kpimg` / `KPatch-Next-Module.zip`) 放进 `assets/kpm/`。
 */
internal enum class KpmDecision {
    /** 尚未在配置页做出选择。 */
    UNDECIDED,
    /** 用户选择跳过 KPM，沿用原有 init_boot + vbmeta 流程。 */
    SKIPPED,
    /** 用户选择开启 KPM，动态插入链式重签与模块安装步骤。 */
    ENABLED;

    companion object {
        fun parse(raw: String?): KpmDecision =
            entries.firstOrNull { it.name == raw } ?: UNDECIDED
    }
}

internal object KpmAssets {
    const val KPATCH_NEXT_VERSION = "0.13.5-2"
    const val MODULE_ID = "KPatch-Next"
    const val MODULE_VERSION = "v0.0.1"

    const val LIB_MAGISKBOOT = "libmagiskboot.so"
    const val LIB_KPTOOLS = "libkptools.so"
    const val LIB_KPATCH = "libkpatch.so"
    const val KPIMG_ASSET = "kpm/kpimg"
    const val MODULE_ZIP_ASSET = "kpm/KPatch-Next-Module.zip"

    const val LIB_MAGISKBOOT_SHA256 = "4c480c9ffc51b4b9d8c3760bb188fd1eb73972a90983963ef791bca6faa65d6c"
    const val LIB_KPTOOLS_SHA256 = "aced6809a27e61604934349396de33fc98c91ad8b0b3c10959750e1956a63660"
    const val LIB_KPATCH_SHA256 = "d6a654816f11c8d297ca59aaace9c61537238f26191738c14610d2dcf39bf3b0"
    const val KPIMG_SHA256 = "943ce69cb00ed7aaff988da9a3fdda89004ba813b2c30aa4a843c642542d4cde"
    const val MODULE_ZIP_SHA256 = "ad4802ef34dd564d3935f07f5d4c8298535ffe2dd8b64dfd30e2036709995039"
}

/** 纯逻辑校验，便于单测：校验 kptools 输出的内核配置与修补状态。 */
internal object KpmPatchPolicy {

    /**
     * 校验 `kptools -i kernel -f` 输出：
     * - 必须包含 `CONFIG_KALLSYMS_ALL=y`；
     * - 不能包含 `CONFIG_KPM=y`（内置 KPM 与 KPatch-Next 冲突）。
     */
    fun verifyKernelConfig(configOutput: String): String? {
        val lines = configOutput.lineSequence().map { it.trim() }.toList()
        if (lines.any { it == "CONFIG_KPM=y" }) {
            return "当前内核已内置 KPM(CONFIG_KPM=y)，与 KPatch-Next 冲突，已停止。"
        }
        if (lines.none { it == "CONFIG_KALLSYMS_ALL=y" }) {
            return "当前内核未开启 CONFIG_KALLSYMS_ALL=y，不满足 KPatch-Next 修补条件，已停止。"
        }
        return null
    }

    internal enum class KernelPatchState {
        UNPATCHED,
        PATCHED,
        UNKNOWN,
    }

    /** 三态解析 `kptools -i kernel -l` 输出，避免空输出或异常格式被误判。 */
    fun parseKernelPatchState(listOutput: String): KernelPatchState {
        var sawFalse = false
        for (raw in listOutput.lineSequence()) {
            val line = raw.trim()
            if (line.equals("patched=true", ignoreCase = true)) return KernelPatchState.PATCHED
            if (line.equals("patched=false", ignoreCase = true)) sawFalse = true
        }
        return if (sawFalse) KernelPatchState.UNPATCHED else KernelPatchState.UNKNOWN
    }

    /** 校验 `kptools -i kernel -l` 是否确认已修补 (`patched=true`)。 */
    fun isKernelPatched(listOutput: String): Boolean =
        parseKernelPatchState(listOutput) == KernelPatchState.PATCHED

    /** 校验 `kptools -i kernel -l` 是否确认尚未修补。 */
    fun isKernelUnpatched(listOutput: String): Boolean =
        parseKernelPatchState(listOutput) == KernelPatchState.UNPATCHED

    /** 校验模块安装后的 `module.prop` 核验输出。 */
    fun verifyInstalledModuleProp(propText: String): Boolean =
        propText.lineSequence().any { it.trim() == "id=${KpmAssets.MODULE_ID}" }
}
