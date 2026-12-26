package com.dashroot.ui

import android.content.Context

internal const val CURRENT_NOTICE_REVISION = 2

internal data class OnboardingSaved(
    val completed: Boolean = false,
    val page: Int = 0,
    val accepted: Boolean = false,
    val introExpanded: Boolean = false,
    val introScroll: Int = 0,
    val noticeScroll: Int = 0,
    val welcomeSeen: Boolean = false,
    val doNotShowAgain: Boolean = true,
    val noticeRevision: Int = CURRENT_NOTICE_REVISION,
)

/**
 * 迁移旧版未完成引导的须知状态：
 * - 已完成引导且选择不再显示的老用户保留偏好，不强行打扰；
 * - 尚未完成引导、但停留在旧版须知确认态的用户重置 accepted 与滚动位置，确保阅读 v2.0.0 新须知。
 */
internal fun migrateOnboardingSaved(
    saved: OnboardingSaved,
    targetNoticeRevision: Int = CURRENT_NOTICE_REVISION,
): OnboardingSaved {
    if (saved.completed && saved.doNotShowAgain) return saved
    if (saved.noticeRevision >= targetNoticeRevision) return saved
    val resetAccepted = false
    return saved.copy(
        page = safeOnboardingPage(saved.page, resetAccepted),
        accepted = resetAccepted,
        noticeScroll = 0,
        noticeRevision = targetNoticeRevision,
    )
}

/**
 * 恢复页面时只能放行到这里：须知没勾就只能停在第 4 页。
 * 文件访问、通知、设备校验都不再回退页面——它们只在页内提示。
 */
internal fun safeOnboardingPage(page: Int, accepted: Boolean): Int =
    page.coerceIn(0, if (accepted) LAST_PAGE else LAST_PAGE - 1)

/** 引导页唯一的两个硬前置：第 3 页之后要文件访问，第 4 页要勾须知。网络与通知均非阻断。 */
internal fun onboardingNextEnabled(page: Int, accepted: Boolean, filesGranted: Boolean): Boolean =
    (page < 2 || filesGranted) && (page != 3 || accepted)

/** The unchecked option starts a new journey next launch, without losing the option itself. */
internal fun completedOnboarding(saved: OnboardingSaved): OnboardingSaved =
    if (saved.doNotShowAgain) saved.copy(completed = true, noticeRevision = CURRENT_NOTICE_REVISION)
    else saved.copy(completed = false, page = 0, accepted = false, introExpanded = false,
        introScroll = 0, noticeScroll = 0, welcomeSeen = false, noticeRevision = CURRENT_NOTICE_REVISION)

internal data class OnboardingOptions(
    val design: OnboardingDesign = OnboardingDesign.Default,
    val showFinishCheck: Boolean = true,
)

internal class OnboardingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("onboarding_v1", Context.MODE_PRIVATE)

    fun options() = OnboardingOptions(
        OnboardingDesign.fromName(prefs.getString("motion_design", null)),
        prefs.getBoolean("show_finish_check", true),
    )

    fun saveOptions(options: OnboardingOptions) {
        prefs.edit().putString("motion_design", options.design.name)
            .putBoolean("show_finish_check", options.showFinishCheck).apply()
    }

    fun read(): OnboardingSaved {
        val accepted = prefs.getBoolean("accepted", false)
        val raw = OnboardingSaved(
            completed = prefs.getBoolean("completed", false),
            page = safeOnboardingPage(prefs.getInt("page", 0), accepted),
            accepted = accepted,
            introExpanded = prefs.getBoolean("intro_expanded", false),
            introScroll = prefs.getInt("intro_scroll", 0).coerceAtLeast(0),
            noticeScroll = prefs.getInt("notice_scroll", 0).coerceAtLeast(0),
            welcomeSeen = prefs.getBoolean("welcome_seen", false),
            // Existing completed users retain their prior behavior; new users default to checked.
            doNotShowAgain = prefs.getBoolean("do_not_show_again", true),
            noticeRevision = prefs.getInt("notice_revision", 1),
        )
        return migrateOnboardingSaved(raw)
    }

    fun save(saved: OnboardingSaved) {
        prefs.edit().putBoolean("completed", saved.completed)
            .putInt("page", safeOnboardingPage(saved.page, saved.accepted))
            .putBoolean("accepted", saved.accepted)
            .putBoolean("intro_expanded", saved.introExpanded)
            .putInt("intro_scroll", saved.introScroll.coerceAtLeast(0))
            .putInt("notice_scroll", saved.noticeScroll.coerceAtLeast(0))
            .putBoolean("welcome_seen", saved.welcomeSeen)
            .putBoolean("do_not_show_again", saved.doNotShowAgain)
            .putInt("notice_revision", saved.noticeRevision).apply()
    }
}
