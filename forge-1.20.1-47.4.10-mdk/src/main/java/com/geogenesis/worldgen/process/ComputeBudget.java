package com.geogenesis.worldgen.process;

/**
 * 统一的后台计算预算（纯 Java 核心；不依赖 MC/Forge）。
 *
 * <p>优先级：-D 系统属性 &gt; 应用层 PerformanceSettings 注入的配置值（0=自动）&gt; 按核数保守默认。
 * 预览/水文预热最多 2 线程，进程侵蚀 tile 最多 4 线程；给渲染/交互/世界生成留出余量。</p>
 */
public final class ComputeBudget {

    private static volatile int cfgPreview = 0;
    private static volatile int cfgHydro = 0;
    private static volatile int cfgProcess = 0;
    private static volatile int cfgChunks = 128;

    private ComputeBudget() { }

    /** 由应用层配置页/加载器注入；0 表示自动。 */
    public static void setConfigured(int previewWorkers, int hydroSolveThreads,
                                     int processWorkers, int previewChunksPerScan) {
        cfgPreview = Math.max(0, Math.min(8, previewWorkers));
        cfgHydro = Math.max(0, Math.min(8, hydroSolveThreads));
        cfgProcess = Math.max(0, Math.min(64, processWorkers));
        cfgChunks = Math.max(16, Math.min(512, previewChunksPerScan));
    }

    public static int cores() {
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    public static int previewWorkers() {
        int override = Integer.getInteger("geogenesis.previewWorkers", 0);
        if (override > 0) return Math.max(1, Math.min(8, override));
        if (cfgPreview > 0) return cfgPreview;
        return Math.max(1, Math.min(2, cores() / 4));
    }

    public static int hydroSolveThreads() {
        int override = Integer.getInteger("geogenesis.modelSolveThreads", 0);
        if (override > 0) return Math.max(1, Math.min(8, override));
        if (cfgHydro > 0) return cfgHydro;
        return Math.max(1, Math.min(2, cores() / 4));
    }

    public static int processWorkers() {
        int override = Integer.getInteger("geogenesis.processWorkers", 0);
        if (override > 0) return Math.max(1, Math.min(64, override));
        if (cfgProcess > 0) return cfgProcess;
        return Math.max(2, Math.min(4, cores() / 2 - 1));
    }

    public static int previewChunksPerScan() {
        return cfgChunks;
    }
}
