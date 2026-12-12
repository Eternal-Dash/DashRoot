<div align="center">

# DashRoot

**面向联想拯救者 Y700 四代 (`TB322FC`) 未解锁 Bootloader 场景的可验证 Root 编排工具(支持 KernelSU / SukiSU Nova 与可选 KPM)**

[![Version](https://img.shields.io/badge/Version-v1.3.1-181918?style=flat-square)](dist/%E4%BA%A4%E4%BB%98%E8%AF%B4%E6%98%8E.md)
[![Package](https://img.shields.io/badge/Package-com.eternal.root-2B2D2B?style=flat-square)](#安装与构建)
[![Device](https://img.shields.io/badge/Device-TB322FC%20(Y700%20Gen%204)-181918?style=flat-square)](#适配范围与前置条件)
[![ZUXOS](https://img.shields.io/badge/ZUXOS-A15%201.1.10.043~1.1.11.263%20%7C%20A16%201.5.10.004~1.5.10.358-2B2D2B?style=flat-square)](#适配范围与前置条件)
[![License](https://img.shields.io/badge/License-GNU%20GPL--3.0-181918?style=flat-square)](LICENSE)

[核心特性](#核心特性) · [适配范围](#适配范围与前置条件) · [构建流程](#构建流程) · [安全护栏](#安全护栏与兜底机制) · [安装与构建](#安装与构建) · [上游致谢](#致谢与上游开源项目) · [免责声明](#风险与免责声明)

</div>

<p align="center">
  <img alt="DashRoot — 不解 BL、不连电脑，本机完成持久 Root" src="docs/assets/02-poster-wide-16x9.png" width="100%" />
</p>

---

## 核心特性

- **免解锁 Bootloader · 保留本机数据**：全程保持 Bootloader 锁定状态，无需清除用户数据，无解锁黄字警告。
- **零外部设备 · 本机闭环编排**：无需电脑、无需数据线与 9008 工具，装上 APK 即可在平板端完成原厂备份、AVB 重签、管理器修补与分区固化。
- **透明可控 · 四重安全护栏**：所有写入均强制执行「写前整份备份 → 槽位与指纹锁定 → `dd fsync` → 写后字节数与 SHA-256 读回比对」，异常即时中止。
- **双管理器全内置 · 高版本兼容**：纯 Kotlin 复刻设备端 AVB 2.0 换钥重签、非链式重拼与流式链式重签；同时内置官方 **KernelSU `v3.3.2`** 与 **SukiSU Nova `v3.0.0`** 正式版 APK，并支持沿用设备端已安装的更高版本管理器(自动定位配套组件并给出温和兼容性提示)。
- **可选 KPM (`KPatch-Next` for LKM) 适配**：支持在修补管理器镜像后按需开启 KPM，原样内置 `KPatch-Next v0.13.5-2` 工具链与 `KPatch-Next-Module v0.0.1` 模块，本机完成原厂 `boot.img` 修补、纯 Kotlin 1 MiB 流式 AVB 链式重签(`CHAIN(boot)` 全字节公钥验收)与模块安装，跳过时零触碰 `boot` 分区。

---

## 适配范围与前置条件

> [!IMPORTANT]
> 请务必先核对设备型号、系统版本与分区状态。DashRoot 内置严格门禁，超出适配范围或未收录的内核版本会被自动拦截。

| 检查项 | 当前版本支持口径 |
| --- | --- |
| **目标机型** | 联想拯救者 Y700 四代 (`TB322FC`) |
| **系统版本** | Android 15 全系正式版(`ZUXOS 1.1.10.043 ~ 1.1.11.263`)<br />Android 16 全系正式版(`ZUXOS 1.5.10.004 ~ 1.5.10.358`) |
| **执行路径分流** | Android 15(`ZUXOS 1.1.10.043 ~ 1.1.11.263`)与早期 Android 16(`ZUXOS 1.5.10.004 ~ 1.5.10.182`)点击「开始构建」即按版本锁定**单阶段直通**(1 次重启，不改动 ABL，提取时复核原厂 AOSP 信任链兜底)；`1.5.10.183 ~ 1.5.10.358` 及未通过信任链校验的设备走**标准两阶段**(2 次重启)。两条路径均原生支持可选 KPM |
| **Bootloader 状态** | 未解锁 (Locked Bootloader) |
| **系统完整性** | 原厂分区完整、未自行改动，且设备当前未 Root |
| **内置配套管理器** | KernelSU `v3.3.2` (`me.weishu.kernelsu`, `versionCode 32767`) · SukiSU Nova `v3.0.0` (`com.sukisu.nova`, `versionCode 35000`)；应用核验已安装管理器的版本与签名，支持按提示沿用更高版本 |
| **适配边界** | 其他机型、超出对应适配版本区间、内核构建串未收录或原厂分区已改动的设备，均不满足构建前置条件 |

<sub>注：支持 Android 15 全系正式版及 Android 16 全系正式版。部分非正式版可能兼容，但尚未经过充分验证，实际兼容性以设备环境检测结果为参考，检测通过不代表运行结果得到保证。</sub>

---

## 构建流程

DashRoot 根据系统版本与原厂信任链校验结果自动选择**单阶段直通**或**标准两阶段**向导，每一步均有实时进度、槽位核对与检查点存档。以下图示以标准两阶段流程为例：

### 01 · 准备与环境核对

<p align="center">
  <img alt="步骤 01：准备与环境核对" src="docs/assets/01-step-ready.png" width="100%" />
</p>

安装 APK 后在首页自动核验设备型号、`ZUXOS` 版本、内核构建串与当前 A/B 运行槽；授予「所有文件访问权限」后自动初始化共享工作目录 `TempFiles`，并在进入构建前选择管理器(KernelSU 或 SukiSU Nova)及核验其安装状态、版本号与签名一致性。

---

### 02 · 第一阶段(上)：临时会话与 6 分区原厂留底

<p align="center">
  <img alt="步骤 02：第一阶段准备与六分区原厂备份" src="docs/assets/02-step-stage1-prep.png" width="100%" />
</p>

通过内置临时会话组件在本机端建立临时 Root 环境并在所选管理器中放行授权，随后从当前运行槽完整提取 6 个核心原厂分区(`abl`、`boot`、`init_boot`、`recovery`、`vbmeta`、`vbmeta_system`)至 `TempFiles/FactoryImage`，并逐一核对文件体积与 SHA-256 摘要。

---

### 03 · 第一阶段(下)：本机 AVB 重签与首次重启

<p align="center">
  <img alt="步骤 03：第一阶段本机重签写入与首次重启" src="docs/assets/03-step-stage1-write.png" width="100%" />
</p>

纯 Kotlin AVB 引擎在设备端完成整组镜像的 AOSP `testkey_rsa4096` 换钥重签与通用 ABL 改件准备，先备份当前运行槽再严格按「A 写 A、B 写 B」写入并做写后读回校验，落盘阶段一检查点后引导首次重启。

---

### 04 · 第二阶段：重启无感衔接与 Root 持久化

<p align="center">
  <img alt="步骤 04：第二阶段重启自动衔接与 KernelSU 常驻生效" src="docs/assets/04-step-stage2-persist.png" width="100%" />
</p>

首次重启后重新打开 DashRoot，应用自动校验开机计数增长与当前运行槽未发生切槽回退，无缝衔接进入第二阶段：重新建立临时会话(不再重复弹窗索要授权)→ 调用所选管理器配套 `ksud` 按本机 KMI 修补 `init_boot` → 可选配置 **KPM (`KPatch-Next`)** 支持(开启时修补 `boot.img`、链式重签并通过所选管理器安装内置模块；跳过时零触碰 `boot`)→ 非链式重拼 `vbmeta` 并做哈希成对与链式自检 → 写入最终镜像并执行最终重启，所选管理器与 KPM 能力即常驻生效。

<details>
<summary>展开查看两阶段完整步骤与产物映射表</summary>

| 阶段 | 步骤 | 输入目录 / 来源 | 输出目录 / 产物 |
| --- | --- | --- | --- |
| 阶段 1 | 检查设备环境 → 临时会话 → 授权给 DashRoot | 设备系统属性与运行槽 | 检查点与任务槽位标签 |
| 阶段 1 | 提取当前槽分区镜像 | 当前运行槽 6 分区 | `TempFiles/FactoryImage/` + `报告/factory-backup.json` |
| 阶段 1 | 重签镜像 | `TempFiles/FactoryImage/` + 内置通用 ABL | `TempFiles/ReSignedImage/` |
| 阶段 1 | 写入第一阶段镜像 → 重启 | `TempFiles/ReSignedImage/` | 写前备份至 `TempFiles/Backup/<槽>/`，写后双验 |
| 阶段 2 | 临时会话(静默验权) → 准备管理器镜像 | `FactoryImage/init_boot.img` + 对应 `ksud` | `TempFiles/PatchedImage/init_boot.img` |
| 阶段 2 | 配置 KPM 支持(可选) | `FactoryImage/boot.img` + `KPatch-Next 0.13.5-2` | 跳过直达下一步；开启则输出 `TempFiles/PatchedImage/boot.img` |
| 阶段 2 | 链式重签启动镜像 → 安装 KPatch-Next 模块(仅开启 KPM 时插入) | `PatchedImage/boot.img` + `KPatch-Next-Module.zip` | `TempFiles/FinalProduct/boot.img` + 管理器待生效模块队列 |
| 阶段 2 | 处理管理器镜像(非链式重签) | `PatchedImage/init_boot.img` + `vbmeta.img` | `TempFiles/FinalProduct/`(`init_boot.img` + `vbmeta.img`，开启 KPM 时同步复核 `boot.img`) |
| 阶段 2 | 写入最终镜像 → 最终重启 | `TempFiles/FinalProduct/` | 写前备份 + 写后读回 SHA-256 校验(开启 KPM 时按 `boot → init_boot → vbmeta` 整组写入) |

</details>

---

## 安全护栏与兜底机制

<p align="center">
  <img alt="步骤 05：安全护栏、一键恢复原厂与日志排错" src="docs/assets/05-step-safety.png" width="100%" />
</p>

| 安全机制 | 实现方式 |
| --- | --- |
| **写前整份原厂留底** | 首次写入前强制完整提取 6 个原厂分区至 `TempFiles/FactoryImage`，任何写入动作前再次备份当前分区至 `TempFiles/Backup/<槽>`。 |
| **槽位与指纹强绑定** | 全程锁定起始 A/B 运行槽与系统指纹(`Build.FINGERPRINT`)，重启后若检测到自动切槽回退或槽位冲突，立即中止并保留现场。 |
| **写后双重校验与防呆** | 每次 `dd fsync` 后强制读回比对字节长度与 SHA-256；逐分区写入前复检电量(15% 护栏)并执行分区尾部清零，杜绝残留数据引发验签异常。 |
| **一键恢复原厂与日志导出** | 设置页内置「一键恢复原厂」，可将 `FactoryImage` 的六份镜像安全写回当前运行槽；全部运行日志落盘 `TempFiles/Log`，支持只读打包 ZIP 导出。 |

更多技术边界与持久化设计详见：[AUTHORIZATION.md](AUTHORIZATION.md) · [PERSISTENCE.md](PERSISTENCE.md)。

### 临时会话重启门禁(v1.0.1)

临时会话建立过程依赖每次开机重新随机化的内核运行环境，部分开机周期下原地重复尝试无法命中，反而会持续消耗内存与进程配额。自 `v1.0.1` 起，临时会话策略调整为**单次开机仅执行一次**：

- **按证据分型处理**：将异常明确区分为环境布局不利(`Write failed`)、被系统终止(内存或进程配额)、本机执行超时与管理器侧异常四类，并给出对应的处理建议；
- **精准触发重启要求**：仅在环境布局不利或被系统终止时要求重启设备，管理器配置与授权类异常不会误导用户重启；
- **开机计数强校验**：点击「我已重启，继续」时核验系统开机计数(`Settings.Global.BOOT_COUNT`)，确认计数递增后才放行下一轮尝试；
- **实时进度反馈**：执行阶段按实际轮次推进进度并展示当前轮次，避免界面长时间停滞造成卡死误判。

未获得 Root 权限前应用无法自行触发设备重启，DashRoot 仅负责状态核验，重启动作始终由用户主动完成。

---

## 安装与构建

### 最新正式发布包信息

| 项目 | 参数 |
| --- | --- |
| **版本** | `v1.3.1` (`versionCode 108`) |
| **包名** | `com.eternal.root` |
| **文件名** | `DashRoot-1.3.1-release.apk` |
| **文件体积** | `34,023,177 B` (`32.45 MiB`) |
| **APK SHA-256** | `2bb88e88257e27ca7f4f4f3393c61623411ca324a8e3447ca4a03b5b4fb17f3c` |
| **签名证书 SHA-256** | `a442bbc1f231b5cf538deaca9a99ace9d5dfa3ec8d4d7e2567658b35dc81be31` |
| **系统要求** | Android 8.0+ (`minSdk 26`), `targetSdk 35`, `compileSdk 36` |

> 发布说明见 [dist/交付说明.md](dist/%E4%BA%A4%E4%BB%98%E8%AF%B4%E6%98%8E.md)，校验摘要见 [dist/SHA256SUMS.txt](dist/SHA256SUMS.txt)。

### 从源码自行构建

环境要求：**JDK 17+**、**Android SDK Platform 36**。

```bash
# 运行全部单元测试(34 个测试套件 / 183 项用例)
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug

# 构建 Release APK(请先配置本机签名密钥或按需调整 app/build.gradle.kts)
./gradlew :app:assembleRelease
```

Windows PowerShell 下也可使用隔离构建脚本 `tools/build-isolated.ps1`(自动读取 `JAVA_HOME` 与 `ANDROID_HOME`)。

---

## 致谢与上游开源项目

<p align="center">
  <img alt="致谢与全部 6 个上游开源项目" src="docs/assets/06-credits.png" width="100%" />
</p>

DashRoot 站在诸多优秀开源项目与社区研究者的肩膀上，在此向以下全部直接或间接引用的上游项目与作者致以诚挚谢意：

| 上游项目 | 作者 / 维护者 | 开源协议 | 引用方式与使用边界 |
| --- | --- | --- | --- |
| **[KernelSU](https://github.com/tiann/KernelSU)** | weishu (`tiann`，田维术) | `GPL-3.0` | 直接原样分发官方 `v3.3.2` `libksud.so` 与配套管理器 APK(未改一字节)，用于临时会话 `late-load` 与 `init_boot` 修补。 |
| **[SukiSU Nova](https://github.com/SukiSU-Nova/SukiSU-Nova)** | SukiSU Nova 开源社区 | `GPL-3.0` | 直接原样内置官方 `v3.0.0` 正式版管理器 APK(未改一字节)，并按设备端已安装实例精准调用其配套 `ksud` 完成临时会话与 `init_boot` 修补。 |
| **[KPatch-Next](https://github.com/KernelSU-Next/KPatch-Next)** | KernelSU-Next / bmax121 | `GPL-3.0` | 原样内置官方 `v0.13.5-2` (`libkptools.so` + `kpimg`) 与 `KPatch-Next-Module v0.0.1`，用于可选 KPM 流程的内核补丁注入与 LKM 模块加载。 |
| **[GhostLock](https://github.com/YuKongA/ghostlock-app)** | YuKongA | `Apache-2.0` | 直接原样使用上游发布件(`libghostlock.so` / `libextract.so`)及二进制内核 profile 体系；DashRoot 在外层补充门禁校验与流程编排。 |
| **[PartFlasher](https://github.com/hoshino114/partflasher)** | hoshino114 | `MIT` | 参考设备端分区扫描、4 MiB 分块 `dd` 写入、`fsync` 与写后读回 SHA-256 校验规范，由 DashRoot 使用纯 Kotlin 独立重写，未引入原代码。 |
| **[AOSP avbtool](https://android.googlesource.com/platform/external/avb/)** | The Android Open Source Project (Google) | `MIT` | 仅离线只读参考 AVB 2.0 镜像与签名链规范，设备端由纯 Kotlin 独立复刻 `AvbTool` / `AvbResign`，未分发原工具。 |
| **[android_bootimg](https://github.com/5ec1cff/android_bootimg)** | 5ec1cff | `GPL-3.0` | 间接上游(内嵌于官方 KernelSU `ksud` 中)，提供 Android boot image v0–v4 解析、重压缩与 AVB 尾部搬运能力。 |
| **NebuSec** | NebuSec (Nebula Security) | 见原仓库子目录 LICENSE | 间接上游(经 GhostLock)，公开了 CVE-2026-43499 原生 PoC 与 IonStack 分析资料。 |

<details>
<summary>应用构建与框架依赖清单</summary>

| 依赖 | 版本 | 许可协议 |
| --- | --- | --- |
| Android Gradle Plugin | `8.7.3` | Apache-2.0 |
| Kotlin Android / Compose Compiler | `2.0.21` | Apache-2.0 |
| AndroidX Compose BOM (`ui`, `foundation`, `material3`) | `2024.12.01` | Apache-2.0 |
| AndroidX Activity Compose | `1.10.0` | Apache-2.0 |
| JUnit 4 (仅单元测试) | `4.13.2` | EPL-1.0 |

</details>

---

## 风险与免责声明

> [!WARNING]
> 本工具涉及底层系统分区读写操作。尽管内置了原厂备份、槽位锁定与写后双重校验等多重保护机制，仍无法完全排除极端硬件、供电或非原厂环境引发的异常风险。**请在使用前自行妥善备份重要数据**；本项目按「现状」提供，不附带任何明示或默示担保，超出适配范围使用所产生的后果由使用者自行承担。

---

<div align="center">

<img alt="心意已收下，不必破费 — DashRoot 开源承诺与署名" src="docs/assets/07-outro.png" width="100%" />

<br />

**DashRoot 遵循 [GNU General Public License v3.0](LICENSE) 协议永久免费开源，零广告、零付费墙、不设任何打赏通道。**

<sub>如果这款工具切实帮您省下了一段折腾的时间，欢迎在评论区留下真实反馈，或点亮一颗 Star。</sub>

<br />

<sub>开发与维护 **EternalDash(恒定破折号)** · 构想发起 **Analytical_CN**</sub>

<sub>辅助开发 **Gemini 4 Neon** & **GPT 6.2 Astra**</sub>

<br />

<sub>✦ DashRoot v1.3.1 · GNU GPL-3.0 ✦</sub>

</div>
