package dev.gclean.module;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 轻量性能计数：用于在真机上把"模块到底花了多少时间"量化出来，而不是靠感觉。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class PerfStats {

    /** 配置改写被调用的次数（= Gson 解析次数）。 */
    public static final AtomicLong REWRITE_CALLS = new AtomicLong();
    /** 进入深遍历的次数（命中"像配置对象"的判断）。 */
    public static final AtomicLong REWRITE_WALKS = new AtomicLong();
    /** 改写累计耗时（ns）与单次最大耗时（ns）。 */
    public static final AtomicLong REWRITE_NANOS = new AtomicLong();
    public static final AtomicLong REWRITE_MAX_NANOS = new AtomicLong();
    /** 实际改写的字段/条目数。 */
    public static final AtomicLong REWRITE_HITS = new AtomicLong();

    /** DEX 扫描耗时与读取的 dex 数量。 */
    public static final AtomicLong DEX_NANOS = new AtomicLong();
    public static final AtomicLong DEX_FILES = new AtomicLong();
    public static final AtomicLong DEX_BYTES = new AtomicLong();

    private PerfStats() {
    }

    public static void recordRewrite(long nanos, int hits, boolean walked) {
        REWRITE_CALLS.incrementAndGet();
        if (walked) {
            REWRITE_WALKS.incrementAndGet();
        }
        REWRITE_NANOS.addAndGet(nanos);
        if (hits > 0) {
            REWRITE_HITS.addAndGet(hits);
        }
        long prev = REWRITE_MAX_NANOS.get();
        if (nanos > prev && !REWRITE_MAX_NANOS.compareAndSet(prev, nanos)) {
            REWRITE_MAX_NANOS.compareAndSet(REWRITE_MAX_NANOS.get(), Math.max(nanos, REWRITE_MAX_NANOS.get()));
        }
    }

    public static String summary() {
        long calls = REWRITE_CALLS.get();
        long walks = REWRITE_WALKS.get();
        long nanos = REWRITE_NANOS.get();
        long max = REWRITE_MAX_NANOS.get();
        long dexNanos = DEX_NANOS.get();
        return "perf: gson=" + calls
                + " walks=" + walks
                + " hits=" + REWRITE_HITS.get()
                + " avg=" + (calls == 0 ? 0 : nanos / calls / 1000) + "us"
                + " max=" + (max / 1000) + "us"
                + " total=" + (nanos / 1_000_000) + "ms"
                + " | dex=" + (dexNanos / 1_000_000) + "ms/"
                + DEX_FILES.get() + "files/"
                + (DEX_BYTES.get() / 1024 / 1024) + "MB";
    }
}
