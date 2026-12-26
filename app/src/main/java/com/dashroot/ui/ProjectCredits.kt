package com.dashroot.ui

/**
 * 全应用统一署名与致谢常量中心，避免多处页面维护口径不一致。
 */
internal object ProjectCredits {
    const val PRIMARY_AUTHOR = "EternalDash(恒定破折号)"
    const val BRANCH_AND_MAIN_MAINTAINER = "EndlessQ"
    const val BRANCH_ROLE_SHORT = "支线开发 · 主线核心开发与维护"
    const val CONCEPT_ORIGINATOR = "Analytical_CN"

    /** 关于页底部署名尾注（减少原始版本构想提出者的重复出现） */
    const val ABOUT_FOOTER_LINE =
        "DashRoot · $PRIMARY_AUTHOR · $BRANCH_AND_MAIN_MAINTAINER（$BRANCH_ROLE_SHORT）· GNU GPL-3.0"

    /** 致谢项目列表中的 DashRoot 作者行 */
    const val CREDIT_DASHROOT_AUTHOR =
        "$PRIMARY_AUTHOR · $BRANCH_AND_MAIN_MAINTAINER（$BRANCH_ROLE_SHORT）"

    /** 欢迎页致谢弹窗正文 */
    const val ONBOARDING_CREDITS_DESCRIPTION =
        "DashRoot 由 $PRIMARY_AUTHOR 发起并主导主线开发与维护，$BRANCH_AND_MAIN_MAINTAINER 负责支线（DashRoot Relay）主要开发及主线核心功能维护。感谢原始版本构想提出者 $CONCEPT_ORIGINATOR。\n\n" +
            "同时感谢 GhostLock、KernelSU、SukiSU、KernelSU-Next、BakaSU、FinaSU、KPatch-Next 和 AndroidX Compose 的开源贡献者，以及参与设备测试与反馈的用户。"

    /** 支持开发者页底部署名 */
    const val SUPPORT_FOOTER_LINE =
        "DashRoot · $PRIMARY_AUTHOR · $BRANCH_AND_MAIN_MAINTAINER（$BRANCH_ROLE_SHORT）"
}
