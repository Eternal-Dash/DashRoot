package com.dashroot.ui

/**
 * 星图入场时间轴（ms，从页面提交开始计）。
 *
 * 规则：中心星先就位；四条直接边先后出发；间接边等父节点出现后再出发；
 * 节点只有在自己的那条边画到终点时才“长出来”，不允许一次性冒完。
 */
internal object CreditsTimeline {
    /** 中心星与容器：0–330，与页面展开重叠。 */
    const val CENTER_END = 330

    /** DashRoot 名称淡入。 */
    val LABEL = 210..340

    /** 每条边的绘制区间；key 为子节点。 */
    fun edge(project: CreditProject): IntRange = when (project) {
        CreditProject.PARTFLASHER -> 260..600
        CreditProject.AVBTOOL -> 350..690
        CreditProject.KPATCH_NEXT -> 420..760
        CreditProject.KERNELSU -> 440..780
        CreditProject.GHOSTLOCK -> 530..870
        CreditProject.ANDROID_BOOTIMG -> 700..1010
        CreditProject.NEBUSEC -> 800..1110
        CreditProject.DASHROOT -> 0..0
    }

    /** 节点出现时刻 = 自己的边画到终点的时刻；之后 260 ms 内做出现特效。 */
    fun nodeReveal(project: CreditProject): Int = edge(project).last

    const val BURST_MILLIS = 260

    /** 底部提示。 */
    val HINT = 1060..1220
}
