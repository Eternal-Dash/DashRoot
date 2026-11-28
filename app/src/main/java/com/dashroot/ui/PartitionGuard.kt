package com.dashroot.ui

import android.content.Context

/**
 * 写分区前后的两条硬约束。两个写入 worker（第一阶段 / 第二阶段）共用，避免各写一份。
 */
internal object PartitionGuard {

    /** dd 的块大小；同时用作"最后一个可能含镜像数据的整块"的对齐单位。 */
    private const val BLOCK = 4096L

    /**
     * 把镜像尾部之后的分区空间清零。
     *
     * 为什么需要：写入是 `dd if=<img> of=<node>`，只覆盖镜像本身那么多字节；
     * 当镜像比分区小时（`check(size <= capacity)` 允许这种情况），分区尾部会留下上一次的内容，
     * 有些分区（boot/recovery 这类带 padding 或副数据的）会因此读到旧尾巴。
     *
     * 做法：从 size 所在的最后一个整块开始清零，**在写镜像之前**调用，
     * 镜像随后会覆盖这一块里属于自己的字节，因此不会破坏镜像数据。
     *
     * @return 清零的字节数；镜像本来就占满分区时返回 0。
     */
    fun zeroTail(node: String, size: Long, capacity: Long): Long {
        if (size >= capacity) return 0
        val startBlock = size / BLOCK
        val totalBlocks = (capacity + BLOCK - 1) / BLOCK
        val count = totalBlocks - startBlock
        if (count <= 0) return 0
        SuShell.orThrow("dd if=/dev/zero of=$node bs=$BLOCK seek=$startBlock count=$count conv=fsync")
        return capacity - startBlock * BLOCK
    }

    /**
     * 每个分区动手前重新核一次电量与接电状态。
     *
     * 步骤开始时已经查过一次，但写分区是整条流程里最坏的失败模式（断电即半写），
     * 所以要把检查挪到"每次真正写之前"，而不是只在页面入口查一次。
     */
    fun requirePower(context: Context, part: String) {
        val pause = readPower(context).modificationPause
        check(pause == null) { "写入 $part 之前检查未通过：" + pause }
    }
}
