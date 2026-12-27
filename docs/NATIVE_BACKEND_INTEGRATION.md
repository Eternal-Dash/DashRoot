# DashRoot 临时会话原生后端接入规范（v2.0.0 三线架构）

> 适用：`TempSessionBackend.kt` + `SessionBackendConfig.kt` + `TempSessionWorker.kt` + `SessionFailurePolicy.kt` + `RootAttemptEpoch.kt`。  
> 目标：通过独立原生后端构建**三线临时会话体系**，分别覆盖原厂 A15/A16（`43499`）、原厂 A17（`98260`）以及第三方移植 ROM（`Re98260`）；应用层负责硬件与内核 Profile 门禁、内置无线调试通道、遥测与验收，不在 Kotlin 层编写内核利用代码。

## 1. 三线路由架构

```text
TempSessionWorker.run()
  ├─ 判定宿主机系统形态（原厂 ZUXOS vs 第三方移植 ROM）与 uname -r
  ├─ [线 1] 原厂 Android 15 / 16 命中 assets/profiles/gki_*.bin
  │     → GHOSTLOCK（43499 · libghostlock.so，120s，maxAttempts=3）
  ├─ [线 2] 原厂 Android 17 精确匹配已登记原厂内核构建串
  │     → TB322_EXT（98260 · libtb322root.so，150s，maxAttempts=2，经内置无线调试拉起）
  ├─ [线 3] 第三方移植 ROM 命中 assets/ext_profiles/Re98260/manifest.json 对应 Profile
  │     → TB322_RE98260（Re98260 · libtb322ext.so，150s，maxAttempts=2，经内置无线调试拉起）
  └─ 未命中任意合法线路 → 启动期或执行前明确拦截，绝不执行原生组件
```

> **移植 ROM 刚性门禁**：识别为 Y700 四代硬件的第三方移植 ROM 仅允许走 `Re98260` 线路，不可降级回退至 `43499` 或原厂 `98260`。启动阶段即核验宿主机内核版本是否存在对应 `Re98260` Profile，未收录时直接禁入创生构建并在首页弹窗说明原因。

## 2. 原生组件与内置 Profile 目录

| 线路 | 组件文件（`app/src/main/jniLibs/arm64-v8a/`） | Profile 来源 | 说明 |
| --- | --- | --- | --- |
| **43499** | `libghostlock.so` + `libextract.so` | `assets/profiles/gki_*.bin` | 原厂 A15 / A16 正式版直用 GhostLock 官方发布件（逐字节保留） |
| **98260** | `libtb322root.so` | 内置 308 B profile + `assets/ext_profiles/98260/` | 原厂 Android 17 (`6.6.139-ab16023396`) 精确 allowlist + SHA-256 锁定 |
| **Re98260** | `libtb322ext.so` | `assets/ext_profiles/Re98260/` (`manifest.json` + `.c982` + `kallsyms`) | 已收录第三方移植 ROM（如 ColorOS 16 `6.6.89-ab13680582`、澎湃 OS 4 `6.6.118-ab14943902` 等） |
| **外置热加载** | 同上或自定义 `lib*.so` | `/storage/emulated/0/TempFiles/ExtProfiles/` | 供开发者在不重编 APK 时测试新内核 Profile |

- 所有原生组件均使用 `lib*.so` 命名并开启 `useLegacyPackaging = true`，确保安装时由 Android 解包至 `nativeLibraryDir` 并保留可执行权限；它们并非 JNI 库，而是由 `ProcessBuilder` / 内置无线调试通道直接执行。
- 既有核心工具组件 `libksud.so`、`libkptools.so`、`libmagiskboot.so` 保持原样保留。

## 3. 原生契约与环境变量

### 3.1 `ksud` 路径净化

Android 11+ 的 `/data/app/~~...==/` 路径含 `~` 与 `=`，会被部分原生组件入口字符校验拒绝。`TempSessionWorker` 会自动将定位或云端解包得到的同源 `ksud` 暂存为应用私有安全路径（`0755`）再传入，支持全部 5 款 KSU 系管理器（KernelSU、SukiSU Nova、KernelSU-Next、BakaSU、FinaSU）。

### 3.2 设置页独立配置子页

`设置 → 会话后端与 Profile`（`BackendConfigScreen.kt`）展示本机自动匹配结论，并允许开发者手动指定扩展 `.so` 或外置 Profile；`TempSessionPage.kt` 在步骤卡片内实时展示当前生效线路（自动匹配 / 手动指定），并以曲线插值与 stdout 遥测里程碑取大融合驱动丝滑进度条。

## 4. 遥测锚点、失败分型与重试策略

`TempSessionWorker` 流式合并 stdout/stderr 并映射关键阶段（`STARTUP_STAGE`、`RACE_STAGE_BEGIN`、`ATTEMPT_BEGIN`、`child is root`、`KernelSU ready` 等），成功验收严格以本轮 `child is root` + 模块加载成功日志为准：

| 观察 | 分类 | 动作 |
| --- | --- | --- |
| `KernelSU ready` / `[+] KernelSU module loaded` | `NONE` | 成功停止 |
| `BOOTID_WRITE_MISS` 等干净未命中 | `CLEAN_MISS` | 按线路限额热重试，超限后要求重启 |
| 看门狗超时（归一化 exit124） | `TIMEOUT` | 不在脏状态继续，直接要求重启 |
| 外部 SIGKILL (exit137) | `KILLED` | 退避重试，超限后要求重启 |
| `ksud missing` / `module not loaded` | `MODULE_BLOCKED` | 停止并提示管理器/日志排查，不误导重启 |
| 用户主动停止 (exit125) | `STOPPED` | 停止，不锁门禁 |
| 缺失 `.so` / SHA-256 不符 | 完整性拦截 | 提前中止，不执行 |

## 5. Android 17 与移植 ROM 的结构适配

1. **去版本号白名单（`DeviceDetection.kt` / `BuildRoute.kt`）**：硬件识别基于 `TB322FC` 底层属性（兼容移植 ROM 改写 `Build.MODEL` 场景）；单/双阶段路线由 `AospTrustProbe`（含零依赖纯 Kotlin `Lzma1Decoder` 解压 `abl.img` 检出 `testkey_rsa4096` 公钥）与 `HASH(init_boot)` 实况裁决。
2. **多形态 `init_boot` 与 `vbmeta_system` 拓扑（`AvbTool.kt` / `BuildRoute.kt` / `FinalProductWorker.kt` / `FinalWriteWorker.kt`）**：
   - 自动识别 `HASH(init_boot)` 归属顶层 `vbmeta` 还是 `vbmeta_system`；
   - 同时兼容无签名 `AVBf` Footer、移植 ROM 带已签名 `AVBf` Footer 及 Android 17 无尾部纯 `ANDROID!` 镜像；
   - 无损合并重签 `vbmeta_system.img`（保留全部 `HASHTREE` / `pvmfw` / `PROP` 与原始体积），互斥清理另一父分区镜像，杜绝混刷风险。

## 6. 本地回归验证

使用本地 Android Studio / Gradle 环境（JDK 17+、Android SDK Platform 36）依次执行以下标准任务进行验证：

- `:app:testDebugUnitTest`
- `:app:assembleRelease`
- `:app:verifyUpdateSigning`
