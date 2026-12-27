<div align="center">

# DashRoot

**面向联想拯救者 Y700 四代 (`TB322FC`) 未解锁 Bootloader 场景的全链路可验证 Root 编排工具**  
<sub>创生构建 · 续态构建 · 置换构建 · 原厂 A15/A16/A17 及部分已收录移植 ROM · 5 款 KSU 系管理器 · 内置无线调试</sub>

[![Release](https://img.shields.io/badge/Release-v2.0.0-181918?style=flat-square)](https://github.com/Eternal-Dash/DashRoot/releases/tag/v2.0.0)
[![Package](https://img.shields.io/badge/Package-com.eternal.root-2B2D2B?style=flat-square)](#安装与构建)
[![Device](https://img.shields.io/badge/Device-TB322FC%20(Y700%20Gen%204)-181918?style=flat-square)](#适配范围与三线支持矩阵)
[![System](https://img.shields.io/badge/System-ZUXOS%20A15~A17%20%7C%20%E9%83%A8%E5%88%86%E7%A7%BB%E6%A4%8D%20ROM-2B2D2B?style=flat-square)](#适配范围与三线支持矩阵)
[![Tests](https://img.shields.io/badge/Unit%20Tests-54%20Suites%20%2F%20306%20Passed-181918?style=flat-square)](#从源码自行构建)
[![License](https://img.shields.io/badge/License-GNU%20GPL--3.0-181918?style=flat-square)](LICENSE)

[界面实拍](#界面实拍v200) · [核心特性](#核心特性) · [三大构建体系](#三大构建体系) · [适配矩阵](#适配范围与三线支持矩阵) · [安全护栏](#安全护栏与兜底机制) · [安装与构建](#安装与构建) · [常见问题](#常见问题) · [上游致谢](#致谢与上游开源项目)

</div>

<p align="center">
  <img alt="DashRoot v2.0.0 主页实拍（联想拯救者 Y700 四代 · 移植系统 Android 17）" src="docs/assets/v2-home.png" width="100%" />
</p>

---

## 界面实拍（v2.0.0）

<table>
  <tr>
    <td width="50%" align="center">
      <img alt="创生构建 · 5 款 KSU 系管理器选型页" src="docs/assets/v2-managers.png" width="100%" />
      <br />
      <sub><b>创生构建 · 多管理器选型</b>（内置 KernelSU，其余 4 款云端验真拉取）</sub>
    </td>
    <td width="50%" align="center">
      <img alt="更多中心 · 方案更新（续态构建）与方案切换（置换构建）" src="docs/assets/v2-more.png" width="100%" />
      <br />
      <sub><b>更多中心 · 方案维护</b>（续态构建升级与置换构建跨方案切换）</sub>
    </td>
  </tr>
  <tr>
    <td colspan="2" align="center">
      <img alt="设置页 · 作者与贡献者工程铭牌" src="docs/assets/v2-settings-credits.png" width="100%" />
      <br />
      <sub><b>设置页 · 作者与贡献者铭牌</b>（极简黑白工业美学，内置加锁调试模式与完整工作环境管理）</sub>
    </td>
  </tr>
</table>

---

## 核心特性

- **免解锁 Bootloader · 保留本机数据**：全程保持 Bootloader 锁定状态，无需清除用户数据，无解锁黄字警告。
- **三大构建体系闭环**：从零建立信任链的**创生构建**、已有 Root 原地增量升级的**续态构建**、以及跨管理器平滑切换的**置换构建**，三套流程严格分域隔离工作目录（`FactoryImage/`、`UpdateImage/`、`SwapFile/`）。
- **三线临时会话引擎 · 覆盖原厂 A15/A16/A17 及部分移植 ROM**：
  - 原厂 Android 15 / 16 走 **`43499`**（GhostLock）；
  - 原厂 Android 17 走 **`98260`**（TB322-Ext）；
  - 硬件为 Y700 四代的第三方已收录移植 ROM（如 ColorOS 16、澎湃 OS 4 等）走独立 **`Re98260`** 线路，启动即核验宿主机内核 Profile，未收录移植包主动拦停并说明原因。
- **5 款 KSU 系管理器全流程适配 + 瘦身云端拉取**：覆盖 **KernelSU**、**SukiSU Nova**、**KernelSU-Next**、**BakaSU**、**FinaSU**；安装包默认仅原样内置官方 KernelSU `v3.3.2`（总包瘦身至 `27.09 MiB`），其余管理器与新版均支持官方源 + 国内镜像按需拉取、SHA-256 三态核验与同源 `ksud` 动态解包。
- **内置极简无线调试与小窗防迷路**：应用内原生完成无线调试配对；针对部分第三方 ROM（如澎湃 OS 4）不支持设置分屏及通知栏限制，内置三步小窗手势图解引导、进入小窗自动切回无线调试、配对完成醒目提示切回全屏及防一键清理的常驻通知备选方案。
- **零版本号硬编码 · 兼容 `vbmeta_system` 与可选 KPM**：纯 Kotlin 复刻设备端 AVB 2.0 换钥重签、无损合并重签 `vbmeta_system` 与 1 MiB 流式链式重签（`KPatch-Next v0.13.5-2` + `Module v0.0.1`），单/双阶段路线完全由密码学探针 `AospTrustProbe`（含纯 Kotlin LZMA 解压 `abl.img` 检出 AOSP `testkey_rsa4096` 公钥）与 `HASH(init_boot)` 归属实况自动裁决。

---

## 三大构建体系

| 构建名称 | 适用场景 | 独立工作区（`/storage/emulated/0/TempFiles/`） | 核心流程 |
| --- | --- | --- | --- |
| **创生构建** | 首次为未 Root 设备建立信任链并固化 Root | `FactoryImage/`、`ReSignedImage/`、`PatchedImage/`、`FinalProduct/`、`Backup/` | 管理器选型与核验 → 三线临时会话（必要时含内置无线调试）→ 原厂 6 分区留底 → 密码学探针自动分流单/双阶段 → `ksud` 修补与可选 KPM → 重签写入与重启生效 |
| **续态构建** | 已有活跃 Root 环境下原地升级新版管理器与修补镜像 | `UpdateImage/`（`InitialImage/`、`UpdatedImage/`、`FinalImage/`） | 云端检测更新与 SHA-256 核验 → 静默 BL/Root 核验 → 提取当前槽快照 → 同源新版 `ksud` 修补 → 排查 GKI 与重建 `vbmeta`/`vbmeta_system` → 写入与重启验收 |
| **置换构建** | 已有活跃 Root 环境下跨 5 款 KSU 系管理器平滑切换 | `SwapFile/`（`Outdated/`、`Overwrite/`、`Product/`） | 选定目标管理器 → 云端拉取解包同源 `ksud` 并引导安装 → 提取当前槽核心镜像与信任链归属分析 → 目标 `ksud` 覆写修补 → 非链式重签与写入重启 |

> 详细架构文档：[docs/CONTINUITY_BUILD_DESIGN.md](docs/CONTINUITY_BUILD_DESIGN.md)（续态构建技术契约） · [docs/NATIVE_BACKEND_INTEGRATION.md](docs/NATIVE_BACKEND_INTEGRATION.md)（三线原生后端规范）。

---

## 适配范围与三线支持矩阵

> [!IMPORTANT]
> 请务必先核对设备硬件与当前运行系统。DashRoot 内置严格门禁，超出适配范围或未收录内核 Profile 的移植 ROM 会被自动拦截。

| 线路 | 适用系统环境 | 原生组件与 Profile 来源 | 说明 |
| --- | --- | --- | --- |
| **`43499`**（GhostLock） | 联想拯救者 Y700 四代 原厂 Android 15（ZUXOS 1.1.x） / 原厂 Android 16（ZUXOS 1.5.x） | `libghostlock.so` + `assets/profiles/gki_*.bin` | 逐字节沿用上游发布件，单/双阶段由原厂 `abl.img` 信任链实况自动分流 |
| **`98260`**（TB322-Ext） | 联想拯救者 Y700 四代 原厂 Android 17（精确匹配已收录原厂内核） | `libtb322root.so` + `assets/ext_profiles/98260/` | 经内置极简无线调试通道拉起，原生支持 `vbmeta_system` 与无尾部 `init_boot.img` |
| **`Re98260`** | 联想拯救者 Y700 四代 已收录第三方移植 ROM | `libtb322ext.so` + `assets/ext_profiles/Re98260/` | 首批内置 **ColorOS 16**（`6.6.89-ab13680582`）与 **澎湃 OS 4**（`6.6.118-ab14943902`）；支持放至 `/storage/emulated/0/TempFiles/ExtProfiles/Re98260/` 热加载测试新 Profile |

- **移植 ROM 启动核验门禁**：识别为 Y700 四代硬件的第三方移植 ROM 强制仅允许走 `Re98260` 线路；启动时即核验宿主机内核版本是否命中 Profile，未收录时禁止进入创生构建并在主页弹出说明窗（若设备已具备 Root，仍可正常使用「更多」页的续态构建与置换构建）。
- **支持管理器**：**KernelSU**（默认内置 `v3.3.2`）、**SukiSU Nova**、**KernelSU-Next**、**BakaSU**、**FinaSU**。

---

## 安全护栏与兜底机制

| 安全机制 | 实现方式 |
| --- | --- |
| **写前整份留底与目录隔离** | 首次写入前强制提取 6 个原厂分区至 `TempFiles/FactoryImage`；续态构建与置换构建分别使用独立目录，绝不覆写原厂备份；每次写入前再次备份当前分区至 `TempFiles/Backup/<槽>`。 |
| **槽位、指纹与设备强绑定** | 全程锁定起始 A/B 运行槽、设备确认标识与系统指纹；重启后若检测到自动切槽回退或槽位冲突，立即中止并保留现场。 |
| **写后双重校验与互斥防混刷** | 每次 `dd fsync` 后强制读回比对字节数与 SHA-256；逐分区写入前复检电量并执行分区尾部清零；`vbmeta` 与 `vbmeta_system` 产物严格互斥清理。 |
| **无 Root 门禁与加锁调试模式** | 「更多」页未获活跃 Root 或未授权时阻止误入并引导授权；设置页开发者调试模式默认加锁防误触，需输入开发口令方可解锁，关闭开关后自动重新上锁。 |
| **一键还原与只读日志导出** | 设置页内置「一键恢复原厂」，支持从 `FactoryImage` 安全写回当前运行槽；全部步骤日志落盘 `TempFiles/Log`，支持一键只读打包 ZIP 导出。 |

更多权限、持久化与安全边界说明详见：[AUTHORIZATION.md](AUTHORIZATION.md) · [PERSISTENCE.md](PERSISTENCE.md)。

---

## 安装与构建

### 获取最新正式版（v2.0.0）

> [!NOTE]
> **GitHub Releases 仅发布更新说明与校验值，不直接提供成品 APK / ZIP 下载。**  
> 请通过以下官方渠道获取签发好的正式成品包（解压后直接安装，与历史 `v1.x` 保持相同 V2 签名证书，支持直接覆盖升级，原有工作目录、原厂备份与日志完整保留）：

- **迅雷网盘**：[点击前往下载](https://pan.xunlei.com/s/VP9m2tzEMijBHhRoL0UhRbhEA1?pwd=qpdk)（提取码：`qpdk`）
- **官方交流 QQ 群**：**`861078054`**（群文件同步分发，遇到问题可直接在群内交流反馈）

下载后可对照下表校验文件完整性：

| 项目 | 参数 |
| --- | --- |
| **版本** | `v2.0.0` (`versionCode 109`) |
| **包名** | `com.eternal.root` |
| **Release 压缩包** | `v2.0.0-20261226.zip` (`27.03 MiB` / `28,338,844 B`) |
| **ZIP SHA-256** | `9d2b7e133843dbb8cd56e50f87e07d2bebe72a910e63da76b7f527059131b64d` |
| **解压后 APK** | `DashRoot-v2.0.0-20261226.apk` (`27.09 MiB` / `28,401,876 B`) |
| **APK SHA-256** | `1ee9ff0821fa945dbcd7c4e2eb154b405caa08b29cce73350d878d2ef5f035c7` |
| **签名证书 SHA-256** | `a442bbc1f231b5cf538deaca9a99ace9d5dfa3ec8d4d7e2567658b35dc81be31` |
| **系统要求** | Android 8.0+ (`minSdk 26`), `targetSdk 35`, `compileSdk 36` |

> 发布说明见 [dist/交付说明.md](dist/%E4%BA%A4%E4%BB%98%E8%AF%B4%E6%98%8E.md)，历代校验摘要见 [dist/SHA256SUMS.txt](dist/SHA256SUMS.txt)。

### 从源码自行构建

本仓库遵循 GNU GPL-3.0 协议**完整公开全部项目源代码**（不提供开箱即用的一键打包脚本）。具备 Android 开发环境的开发者可使用 **Android Studio** 或本地 **Gradle** 环境（**JDK 17+**、**Android SDK Platform 36**，并按需配置本地签名密钥）自行导入工程、运行单元测试（`54` 个测试套件 / `306` 项用例）与构建 APK：

- 单元测试任务：`:app:testDebugUnitTest`
- 调试包任务：`:app:assembleDebug`
- 发布包任务：`:app:assembleRelease`（需自行配置本机签名证书或调整 `app/build.gradle.kts`）

---

## 常见问题

<details>
<summary><b>为什么我的移植 ROM 进入主页后提示「为什么无法使用创生构建？」</b></summary>

第三方移植 ROM 只能走 `Re98260` 线路，依赖精确匹配当前内核的 `.c982` Profile 与 `kallsyms` 符号表。若当前内核尚未收录，临时 Root 阶段必然失败，因此启动即主动拦截创生构建。若设备已通过其他方式拥有活跃 Root，仍可在「更多」页面正常使用**续态构建**与**置换构建**；有提取能力的开发者也可将对应 Profile 放至 `/storage/emulated/0/TempFiles/ExtProfiles/Re98260/` 进行热加载。

</details>

<details>
<summary><b>在澎湃 OS 等第三方 ROM 上无线调试无法分屏怎么办？</b></summary>

DashRoot v2.0.0 已针对此类 ROM 内置**小窗防迷路引导**：系统拦截分屏后会自动切入三步小窗手势图解教程，按提示将 DashRoot 拖入小窗后应用会自动跳回「无线调试」页面并提供紧凑配对输入键盘；配对成功后会醒目提示切回全屏继续。同时保留了带防一键清理保护的通知栏备选入口。

</details>

<details>
<summary><b>从 v1.3.1 等旧版覆盖升级到 v2.0.0 会丢原厂备份或配置吗？</b></summary>

不会。`v2.0.0` 与全部历史正式版保持完全一致的 V2 签名证书，覆盖安装后 `/storage/emulated/0/TempFiles/FactoryImage/` 原厂快照、历史日志与相关配置均完整保留。

</details>

---

## 致谢与上游开源项目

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

## 交流与支持开发

- **项目交流群**：QQ 群 **`861078054`**（应用内「支持开发」页亦内置扫码入口）
- **问题反馈**：欢迎前往 [GitHub Issues](https://github.com/Eternal-Dash/DashRoot/issues) 提交设备环境信息与导出的日志 ZIP

<div align="center">

**DashRoot 遵循 [GNU General Public License v3.0](LICENSE) 协议永久开源免费，无广告、无任何付费功能限制；应用内提供完全自愿的赞赏与交流支持渠道。**

<sub>如果这款工具切实帮您省下了一段折腾的时间，欢迎点亮一颗 Star，或在应用内「支持开发」页按心意请作者吃顿饭。</sub>

<br />

<sub>项目发起与主线维护 **EternalDash（恒定破折号）** · 支线开发（DashRoot Relay）与主线核心开发维护 **EndlessQ** · 原始版本构想提出 **Analytical_CN**</sub>

<br />

<sub>✦ DashRoot v2.0.0 · GNU GPL-3.0 ✦</sub>

</div>
