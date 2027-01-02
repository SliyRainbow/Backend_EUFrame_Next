package com.eypasoft.euframe.common.utils;

/**
 * SplitMix64 确定性 64 位混洗工具（Stafford Variant 13 finalizer）。
 */
public final class SplitMix64 {

    /** 64 位黄金比例增量常量（{@code floor(2^64 / phi)} 的奇数近似）。 */
    public static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    private SplitMix64() {
    }

    /**
     * 对 64 位输入执行 SplitMix64 Stafford Variant 13 三步位混合。
     */
    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
