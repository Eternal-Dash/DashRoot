<div align="center">

# DashRoot

**面向联想拯救者 Y700 四代 (`TB322FC`) 未解锁 Bootloader 场景的全链路可验证 Root 编排工具**  
<sub>创生构建 · 续态构建 · 置换构建 · 原厂 A15/A16/A17 及部分已收录移植 ROM · 5 款 KSU 系管理器</sub>

[![Version](https://img.shields.io/badge/Version-v2.0.0-181918?style=flat-square)](dist/%E4%BA%A4%E4%BB%98%E8%AF%B4%E6%98%8E.md)
[![Package](https://img.shields.io/badge/Package-com.eternal.root-2B2D2B?style=flat-square)](#安装与构建)
[![Device](https://img.shields.io/badge/Device-TB322FC%20(Y700%20Gen%204)-181918?style=flat-square)](#适配范围与前置条件)
[![System](https://img.shields.io/badge/System-ZUXOS%20A15~A17%20%7C%20%E9%83%A8%E5%88%86%E7%A7%BB%E6%A4%8D%20ROM-2B2D2B?style=flat-square)](#适配范围与前置条件)
[![License](https://img.shields.io/badge/License-GNU%20GPL--3.0-181918?style=flat-square)](LICENSE)

[核心特性](#核心特性) · [三大构建体系](#三大构建体系) · [适配范围](#适配范围与前置条件) · [安全护栏](#安全护栏与兜底机制) · [安装与构建](#安装与构建) · [上游致谢](#致谢与上游开源项目) · [免责声明](#风险与免责声明)

</div>

<p align="center">
  <img alt="DashRoot — 不解 BL、不连电脑，本机完成持久 Root" src="docs/assets/02-poster-wide-16x9.png" width="100%" />
</p>

---

## 核心特性

- **免解锁 Bootloader · 保留本机数据**：全程保持 Bootloader 锁定状态，无需清除用户数据，无解锁黄字警告。
- **三大构建体系闭环**：从零建立信任链的**创生构建**、已有 Root 原地增量升级的**续态构建**、以及跨管理器平滑切换的**置换构建**，各自严格分域隔离工作目录（`FactoryImage/`、`UpdateImage/`、`SwapFile/`）。
- **三线临时会话引擎 · 覆盖 A15/A16/A17 及部分移植 ROM**：
  - 原厂 Android 15 / 16 走 `43499`（GhostLock）；
  - 原厂 Android 17 走 `98260`（TB322-Ext）；
  - 硬件为 Y700 四代的第三方已收录移植 ROM（如 ColorOS 16、澎湃 OS 4 等）走独立 `Re98260` 线路，并在启动阶段即核验宿主机内核 Profile，未收录移植包主动拦截并解释原因。
- **5 款 KSU 系管理器全流程适配 + 瘦身云端拉取**：覆盖 **KernelSU**、**SukiSU Nova**、**KernelSU-Next**、**BakaSU**、**FinaSU**；安装包默认仅原样内置官方 KernelSU `v3.3.2`（大幅缩减 APK 体积至 `27.09 MiB`），其余管理器与更新版均支持官方源 + 国内镜像备选按需拉取、SHA-256 核验与同源 `ksud` 动态解包。
- **内置极简无线调试与小窗防迷路**：无需安装额外无线调试软件，应用内原生完成配对；针对部分第三方 ROM（如澎湃 OS 4）设置不支持分屏与通知栏限制，内置三步小窗手势图解引导、进小窗自动切回无线调试与防误删常驻通知。
- **零版本号硬编码 · 原生兼容 `vbmeta_system` 与可选 KPM**：纯 Kotlin 复刻设备端 AVB 2.0 换钥重签、无损合并重签 `vbmeta_system` 与 1 MiB 流式链式重签（`KPatch-Next v0.13.5-2` + `Module v0.0.1`），单/双阶段路线完全由密码学探针 `AospTrustProbe`（含纯 Kotlin LZMA 解压 `abl.img` 检出 AOSP `testkey_rsa4096` 公钥）与 `HASH(init_boot)` 归属实况裁决。

---

## 三大构建体系

| 构建名称 | 适用场景 | 独立工作区（`TempFiles/`） | 核心流程 |
| --- | --- | --- | --- |
| **创生构建** | 首次为未 Root 设备建立信任链并固化 Root | `FactoryImage/`、`ReSignedImage/`、`PatchedImage/`、`FinalProduct/`、`Backup/` | 管理器选型与核验 → 三线临时会话（必要时含内置无线调试）→ 原厂 6 分区留底 → 密码学探针自动分流单/双阶段 → `ksud` 修补与可选 KPM → 重签写入与重启生效 |
| **续态构建** | 已有活跃 Root 环境下原地升级新版管理器与修补镜像 | `UpdateImage/`（`InitialImage/`、`UpdatedImage/`、`FinalImage/`） | 云端检测更新与 SHA-256 核验 → 静默 BL/Root 核验 → 提取当前槽快照 → 同源新版 `ksud` 修补 → 排查 GKI 与重建 `vbmeta`/`vbmeta_system` → 写入与重启验收 |
| **置换构建** | 已有活跃 Root 环境下跨 5 款 KSU 系管理器平滑切换 | `SwapFile/`（`Outdated/`、`Overwrite/`、`Product/`） | 选定目标管理器 → 云端拉取解包同源 `ksud` 并引导安装 → 提取当前槽核心镜像与信任链归属分析 → 目标 `ksud` 覆写修补 → 非链式重签与写入重启 |

> 续态构建完整技术契约见 [docs/CONTINUITY_BUILD_DESIGN.md](docs/CONTINUITY_BUILD_DESIGN.md)，三线原生后端架构见 [docs/NATIVE_BACKEND_INTEGRATION.md](docs/NATIVE_BACKEND_INTEGRATION.md)。

---

## 适配范围与前置条件

> [!IMPORTANT]
> 请务必先核对设备硬件与当前运行系统。DashRoot 内置严格门禁，超出适配范围或未收录内核 Profile 的移植 ROM 会被自动拦截。

| 检查项 | 当前版本支持口径（v2.0.0） |
| --- | --- |
| **目标硬件** | 联想拯救者 Y700 四代 (`TB322FC`，支持识别移植 ROM 改写机型名后的底层硬件标识) |
| **原厂系统** | 原厂 Android 15（`ZUXOS 1.1.x`）、原厂 Android 16（`ZUXOS 1.5.x`）与原厂 Android 17（精确匹配已收录内核 Profile） |
| **第三方移植 ROM** | 仅支持已收录 `Re98260` 内核 Profile 的 Y700 四代移植包（当前内置 `6.6.89-ab13680582` / ColorOS 16、`6.6.118-ab14943902` / 澎湃 OS 4 等）；未收录内核启动即拦截创生构建 |
| **执行路径分流** | 彻底废除版本号白名单，由提取后的 `abl.img` 信任链公钥探针与 `HASH(init_boot)` 归属自动决定**单阶段直通**（1 次重启）或**标准两阶段**（2 次重启），自动适配经典 `vbmeta` 与 Android 17 `vbmeta_system` |
| **Bootloader 状态** | 未解锁 (Locked Bootloader) |
| **支持管理器** | **KernelSU**（默认内置 `v3.3.2`）、**SukiSU Nova**、**KernelSU-Next**、**BakaSU**、**FinaSU**（其余 4 款及更新版均按需云端拉取并做 SHA-256 核验） |

---

## 创生构建概览

以下图示展示标准两阶段创生构建核心环节（单阶段直通自动略过换 ABL 步骤，1 次重启即可完成）：

<p align="center">
  <img alt="步骤 01：准备与环境核对" src="docs/assets/01-step-ready.png" width="100%" />
</p>

<p align="center">
  <img alt="步骤 02：第一阶段准备与六分区原厂备份" src="docs/assets/02-step-stage1-prep.png" width="100%" />
</p>

<p align="center">
  <img alt="步骤 03：第一阶段本机重签写入与首次重启" src="docs/assets/03-step-stage1-write.png" width="100%" />
</p>

<p align="center">
  <img alt="步骤 04：第二阶段重启自动衔接与常驻生效" src="docs/assets/04-step-stage2-persist.png" width="100%" />
</p>

---

## 安全护栏与兜底机制

<p align="center">
  <img alt="步骤 05：安全护栏、一键恢复原厂与日志排错" src="docs/assets/05-step-safety.png" width="100%" />
</p>

| 安全机制 | 实现方式 |
| --- | --- |
| **写前整份留底与目录隔离** | 首次写入前强制提取 6 个原厂分区至 `TempFiles/FactoryImage`；续态构建与置换构建分别使用独立目录，绝不覆写原厂备份；每次写入前再次备份当前分区至 `TempFiles/Backup/<槽>`。 |
| **槽位、指纹与设备强绑定** | 全程锁定起始 A/B 运行槽、设备确认标识与系统指纹；重启后若检测到自动切槽回退或槽位冲突，立即中止并保留现场。 |
| **写后双重校验与互斥防混刷** | 每次 `dd fsync` 后强制读回比对字节数与 SHA-256；逐分区写入前复检电量并执行分区尾部清零；`vbmeta` 与 `vbmeta_system` 产物严格互斥清理。 |
| **无 Root 门禁与加锁调试模式** | 「更多」页未获活跃 Root 时阻止误入并引导授权；设置页开发者调试开关默认加锁，需输入口令方可解锁，关闭后自动重新上锁。 |
| **一键还原与只读日志导出** | 设置页内置「一键恢复原厂」，支持从 `FactoryImage` 安全写回当前运行槽；全部步骤日志落盘 `TempFiles/Log`，支持一键只读打包 ZIP 导出。 |

更多权限、持久化与安全边界说明详见：[AUTHORIZATION.md](AUTHORIZATION.md) · [PERSISTENCE.md](PERSISTENCE.md)。

---

## 安装与构建

### 最新正式发布包信息

> Release 附件以 ZIP 压缩分发，下载后解压即可得到签名一致的正式版 APK，可直接覆盖旧版本升级（保留原有工作目录与日志）。

| 项目 | 参数 |
| --- | --- |
| **版本** | `v2.0.0` (`versionCode 109`) |
| **包名** | `com.eternal.root` |
| **Release 压缩包** | `v2.0.0-20261226.zip` (`27.03 MiB` / `28,338,844 B`) |
| **ZIP SHA-256** | `9d2b7e133843dbb8cd56e50f87e07d2bebe72a910e63da76b7f527059131b64d` |
| **包内正式 APK** | `DashRoot-v2.0.0-20261226.apk` (`27.09 MiB` / `28,401,876 B`) |
| **APK SHA-256** | `1ee9ff0821fa945dbcd7c4e2eb154b405caa08b29cce73350d878d2ef5f035c7` |
| **签名证书 SHA-256** | `a442bbc1f231b5cf538deaca9a99ace9d5dfa3ec8d4d7e2567658b35dc81be31` |
| **系统要求** | Android 8.0+ (`minSdk 26`), `targetSdk 35`, `compileSdk 36` |

> 发布说明见 [dist/交付说明.md](dist/%E4%BA%A4%E4%BB%98%E8%AF%B4%E6%98%8E.md)，历代校验摘要见 [dist/SHA256SUMS.txt](dist/SHA256SUMS.txt)。

### 从源码自行构建

环境要求：**JDK 17+**、**Android SDK Platform 36**。

```bash
# 运行全部单元测试（54 个测试套件 / 306 项用例）
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug

# 构建 Release APK（请先配置本机签名密钥或按需调整 app/build.gradle.kts）
./gradlew :app:assembleRelease
```

Windows PowerShell 下也可使用隔离构建脚本 `tools/build-isolated.ps1`（自动读取 `JAVA_HOME` 与 `ANDROID_HOME`）。

---

## 致谢与上游开源项目

<p align="center">
  <img alt="致谢与核心上游开源项目" src="docs/assets/06-credits.png" width="100%" />
</p>

DashRoot 站在诸多优秀开源项目与社区研究者的肩膀上，在此向以下全部直接或间接引用的上游项目、衍生生态与研究者致以诚挚谢意：

| 上游项目 | 作者 / 维护者 | 开源协议 | 引用方式与使用边界 |
| --- | --- | --- | --- |
| **[KernelSU](https://github.com/tiann/KernelSU)** | weishu (`tiann`，田维术) | `GPL-3.0` | 默认原样内置官方 `v3.3.2` `libksud.so` 与配套管理器 APK（未改一字节），用于临时会话 `late-load` 与 `init_boot` 修补。 |
| **[SukiSU Nova](https://github.com/SukiSU-Nova/SukiSU-Nova)** | SukiSU Nova 开源社区 | `GPL-3.0` | `v2.0.0` 起改为按需云端拉取官方发布件与 SHA-256 核验，动态解包其同源 `ksud` 用于三大构建流程。 |
| **KernelSU-Next / BakaSU / FinaSU** | 对应开源社区维护者 | `GPL-3.0` | `v2.0.0` 新增多管理器全流程适配，按需从官方发布源拉取、校验 SHA-256 并提取同源 `ksud` 参与创生、续态与置换构建。 |
| **[KPatch-Next](https://github.com/KernelSU-Next/KPatch-Next)** | KernelSU-Next / bmax121 | `GPL-3.0` | 原样内置官方 `v0.13.5-2` (`libkptools.so` + `kpimg`) 与 `KPatch-Next-Module v0.0.1`，用于可选 KPM 内核补丁注入与 LKM 模块加载。 |
| **[GhostLock](https://github.com/YuKongA/ghostlock-app)** | YuKongA | `Apache-2.0` | 原厂 A15 / A16 线路逐字节沿用上游发布件（`libghostlock.so` / `libextract.so`）及内核 profile 体系。 |
| **[Shizuku](https://github.com/RikkaApps/Shizuku)** | RikkaApps | `Apache-2.0` | 参考 Android 无线调试配对协议与本机 ADB TLS 交互范式，支撑 DashRoot 内置极简无线调试配对通道。 |
| **[PartFlasher](https://github.com/hoshino114/partflasher)** | hoshino114 | `MIT` | 参考设备端分区扫描、4 MiB 分块 `dd` 写入、`fsync` 与写后读回 SHA-256 校验规范，由 DashRoot 使用纯 Kotlin 独立重写。 |
| **[AOSP avbtool](https://android.googlesource.com/platform/external/avb/)** | The Android Open Source Project (Google) | `MIT` | 仅离线只读参考 AVB 2.0 镜像与签名链规范，设备端由纯 Kotlin 独立复刻 `AvbTool` / `AvbResign`，未分发原工具。 |
| **[android_bootimg](https://github.com/5ec1cff/android_bootimg)** | 5ec1cff | `GPL-3.0` | 间接上游（内嵌于官方 KernelSU `ksud` 中），提供 Android boot image v0–v4 解析、重压缩与 AVB 尾部搬运能力。 |
| **NebuSec** | NebuSec (Nebula Security) | 见原仓库子目录 LICENSE | 间接上游（经 GhostLock），公开了 CVE-2026-43499 原生 PoC 与 IonStack 分析资料。 |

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
> 本工具涉及底层系统分区读写操作。尽管内置了原厂备份、目录隔离、槽位锁定与写后双重校验等多重保护机制，仍无法完全排除极端硬件、供电或非原厂环境引发的异常风险。**请在使用前自行妥善备份重要数据**；本项目按「现状」提供，不附带任何明示或默示担保，超出适配范围使用所产生的后果由使用者自行承担。

---

<div align="center">

**DashRoot 遵循 [GNU General Public License v3.0](LICENSE) 协议开源免费，无广告、无任何付费功能限制；应用内提供完全自愿的赞赏与交流支持渠道。**

<sub>如果这款工具切实帮您省下了一段折腾的时间，欢迎点亮一颗 Star，或在应用内「支持开发」页按心意请作者吃顿饭。</sub>

<br />

<sub>项目发起与主线维护 **EternalDash（恒定破折号）** · 支线开发与主线核心开发维护 **EndlessQ** · 原始版本构想提出 **Analytical_CN**</sub>

<br />

<sub>✦ DashRoot v2.0.0 · GNU GPL-3.0 ✦</sub>

</div>
